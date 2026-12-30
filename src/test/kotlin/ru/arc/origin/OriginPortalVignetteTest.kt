package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Player
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.arc.config.Config
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.function.Predicate
import kotlin.math.PI

class OriginPortalVignetteTest {
    private val home = JobPoint(32.7748, 67.0, 20.5118)
    private val guild = PortalStage(JobPoint(31.25, 66.0, 23.0), PI - Math.toRadians(-53.8450934))
    private val casino = PortalStage(JobPoint(-33.15, 67.0, 31.75), PI - Math.toRadians(47.26804182))

    private fun JobPart.local(x: Double, y: Double, z: Double): JobPoint {
        val p = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(p.x.toDouble(), p.y.toDouble(), p.z.toDouble())
    }

    private fun checkParts(parts: List<JobPart>) {
        assertEquals(parts.size, parts.map { it.key }.distinct().size)
        assertTrue(parts.all { it.worldLight && it.glow == null && it.target == null && it.label == null })
        assertTrue(parts.all { it.width > 0 && it.height > 0 && it.rotation().isFinite })
    }

    @Test
    fun `both sword strikes meet the snout and the same hunter returns to his post`() {
        val fight = OriginGarrettDefense(guild, home, 3.15)
        assertEquals(fight.frame(0), fight.frame(OriginGarrettDefense.DURATION))
        for (tick in 0..OriginGarrettDefense.DURATION step OriginArtisan.FRAME) {
            val (pose, parts) = fight.frame(tick)
            assertTrue(pose.feet.near(home, .18))
            assertTrue(parts.size <= 26)
            checkParts(parts)
            if (tick <= 4 || tick >= 110) {
                assertTrue(parts.isEmpty())
                continue
            }
            val sword = parts.single { it.material == Material.IRON_SWORD }
            val grip = sword.width * 3.5 / 16
            assertTrue(sword.local(-grip, -grip, .0).near(checkNotNull(pose.right), .00001))
            if (tick != OriginGarrettDefense.PARRY && tick != OriginGarrettDefense.FINISH) continue
            val nose = parts.single { it.key == "nose" }
            val tip = sword.width * 7.5 / 16
            assertTrue(sword.local(tip, tip, .0).near(nose.local(.0, .012, nose.depth / 2), .00001))
            assertEquals(5, parts.count { it.key.startsWith("spark") })
            val after = fight.frame(tick + 8).parts.single { it.key == "nose" }
            assertTrue(after.at.y > nose.at.y + .5)
            assertFalse(after.at.near(nose.at, .9))
        }
    }

    @Test
    fun `the whole deck stays above the path and the heart lifts from and returns to the centre card`() {
        for (stage in listOf(casino, PortalStage(JobPoint(8.0, 67.0, -2.0), .0))) {
            val cards = OriginCasinoCards(stage, 3.33, .82)
            assertTrue(cards.frame(0).isEmpty() && cards.frame(OriginCasinoCards.DURATION).isEmpty())
            val keys = cards.frame(44).map { it.key }
            assertEquals(28, keys.size)
            for (tick in 2 until OriginCasinoCards.DURATION step OriginArtisan.FRAME) {
                val parts = cards.frame(tick)
                assertEquals(keys, parts.map { it.key })
                checkParts(parts)
                for (p in parts) {
                    for (n in 0..7) {
                        val corner = p.local(if (n and 1 == 0) p.width / 2 else -p.width / 2,
                            if (n and 2 == 0) p.height / 2 else -p.height / 2,
                            if (n and 4 == 0) p.depth / 2 else -p.depth / 2)
                        assertTrue(corner.y - stage.feet.y in 2.64..4.58, "card clearance at $tick for ${p.key}")
                    }
                }
            }
            val fan = cards.frame(44)
            assertEquals(fan, cards.frame(84))
            val pip = fan.single { it.key == "heart-wide" }
            val lifted = cards.frame(62).single { it.key == pip.key }
            assertTrue(lifted.at.y > pip.at.y + .29 && lifted.width > 1.8 * pip.width)
            assertTrue(fan.single { it.key == "-1-rim" }.at.near(stage.point(-1.04, 3.43, .665), .0001))
        }
    }

    @Test
    fun `a wrong actor or malformed home disables only the guild`(@TempDir dir: Path) {
        for ((id, point) in listOf(425 to "32,67,20", 426 to "NaN,67,20", 426 to "32,67")) {
            Files.writeString(dir.resolve("settings.yml"), """
                origin-portals:
                  anchors:
                    adventure_guild:
                      vignette: {enabled: true, actor: $id, home: '$point'}
                    casino:
                      vignette: {enabled: true}
            """.trimIndent())
            val settings = PortalVignetteSettings.read(Config(dir, "settings.yml"))
            assertNull(settings.guild)
            assertNotNull(settings.casino)
        }
    }

    @Test
    fun `inactive gate and empty audience release all cards without closing the shared display owner`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(PacketCleanupArcOriginPlugin::class.java)
            val world = mockk<World>(relaxed = true)
            val viewer = mockk<Player>()
            val anchor = mockk<OriginPortalAnchor>()
            every { anchor.id } returns OriginPortalId.CASINO
            every { anchor.enabled } returns true
            every { anchor.worldName } returns GUILD_WORLD
            every { anchor.x } returns casino.feet.x
            every { anchor.y } returns casino.feet.y
            every { anchor.z } returns casino.feet.z
            every { anchor.yaw } returns 47.26804f
            every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
            var watching = false
            every { world.getNearbyPlayers(any<Location>(), any<Double>(), any<Predicate<in Player>>()) } answers {
                if (watching) listOf(viewer) else emptyList()
            }
            val group = mockk<PacketDisplayAudienceGroup>(relaxed = true)
            val part = mockk<PacketBlockDisplay>(relaxed = true)
            every { plugin.renderer.createDetailGroup(any(), any(), any(), any(), any()) } returns group
            every { plugin.renderer.spawnBlock(any(), any()) } returns part
            val settings = PortalVignetteSettings(null, PortalVignetteSettings.Act(18.0, 52, 3.33, .82))
            val scene = checkNotNull(OriginPortalVignette.create(anchor, settings))
            scene.tick(world, 0, true)
            assertEquals(0, plugin.created)
            watching = true
            for (t in 1..14) scene.tick(world, t, true)
            assertEquals(28, scene.displayCount)
            scene.tick(world, 15, false)
            assertEquals(0, scene.displayCount)
            for (t in 16..24) scene.tick(world, t, true)
            assertEquals(28, scene.displayCount)
            watching = false
            scene.tick(world, 26, true)
            scene.close()
            scene.close()
            assertEquals(0, scene.displayCount)
            verify(exactly = 56) { part.remove() }
            verify(exactly = 2) { group.close() }
            verify(exactly = 0) { plugin.renderer.closeAsync() }
            plugin.retirement.complete(null)
        }
    }
}
