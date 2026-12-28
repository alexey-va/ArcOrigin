package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.config.ConfigManager
import ru.arc.origin.OriginWinterAtmosphere.Settings
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.util.UUID
import kotlin.math.hypot
import kotlin.random.Random

class OriginWinterAtmosphereTest : FreeSpec({
    "both switches are required and malformed overrides cannot create an unbounded effect" {
        val directory = Files.createTempDirectory("origin-winter")
        try {
            val file = Files.createDirectories(directory.resolve("modules")).resolve("origin-spawn.yml")
            Files.writeString(file, "plaza-decor: {new-year: {enabled: true}}")
            val source = ConfigManager.ofModule(directory, "origin-spawn.yml")
            val path = "plaza-decor.new-year.atmosphere"
            Settings.read(source) shouldBe null
            source.setBoolean("$path.enabled", true)
            Settings.read(source) shouldBe Settings(13_000, 3)
            source.setBoolean("$path.enabled", false)
            Settings.read(source) shouldBe null
            source.setBoolean("$path.enabled", true)
            source.setBoolean("plaza-decor.new-year.enabled", false)
            Settings.read(source) shouldBe null
            source.setBoolean("plaza-decor.new-year.enabled", true)
            source.setInt("$path.time", 23_999)
            source.setInt("$path.flakes", 6)
            Settings.read(source) shouldBe Settings(23_999, 6)
            source.setInt("$path.flakes", 7)
            Settings.read(source) shouldBe null
            source.setInt("$path.flakes", 0)
            source.setInt("$path.time", 24_000)
            Settings.read(source) shouldBe null
            source.setInt("$path.time", 0)
            Settings.read(source) shouldBe Settings(0, 0)
            source.setString("$path.flakes", "1.5")
            Settings.read(source) shouldBe null
        } finally {
            ConfigManager.clear()
            directory.toFile().deleteRecursively()
        }
    }

    "fixed twilight follows the spawn visit and only resets a clock still owned by this scene" {
        MockBukkitTestRuntime.open().use { paper ->
            // MockBukkit 4.134.1 includes world time in getPlayerTimeOffset, unlike CraftPlayer.
            val world = paper.addSimpleWorld(GUILD_WORLD).apply { fullTime = 0L }
            val other = paper.addSimpleWorld("other").apply { fullTime = 0L }
            val at = Location(world, .5, 72.0, .5)
            val player = paper.addPlayer("Visitor").apply { teleport(at); resetPlayerTime() }
            val personal = paper.addPlayer("Personal").apply { teleport(at); setPlayerTime(13_000L, false) }
            val shifted = paper.addPlayer("Shifted").apply { teleport(at); setPlayerTime(100L, true) }
            var opens = 0
            val winter = OriginWinterAtmosphere {
                opens++
                error("Particle provider unavailable")
            }
            val settings = Settings(13_000, 0)
            winter.start(settings, other)
            winter.update(player)
            player.isPlayerTimeRelative shouldBe true
            winter.start(settings, world)
            player.isPlayerTimeRelative shouldBe false
            player.playerTimeOffset shouldBe 13_000L
            shifted.isPlayerTimeRelative shouldBe true
            shifted.playerTimeOffset shouldBe 100L
            player.teleport(Location(other, .5, 72.0, .5))
            winter.update(player)
            player.isPlayerTimeRelative shouldBe true
            player.playerTimeOffset shouldBe 0L
            player.teleport(at)
            winter.update(player)
            winter.start(Settings(12_800, 0), world)
            player.playerTimeOffset shouldBe 12_800L
            personal.playerTimeOffset shouldBe 13_000L
            player.setPlayerTime(6_000L, false)
            winter.update(player)
            winter.clear()
            player.playerTimeOffset shouldBe 6_000L
            personal.isPlayerTimeRelative shouldBe false
            personal.playerTimeOffset shouldBe 13_000L
            shifted.playerTimeOffset shouldBe 100L
            world.fullTime shouldBe 0L
            player.resetPlayerTime()
            winter.start(settings, world)
            winter.leave(player)
            player.isPlayerTimeRelative shouldBe true
            winter.clear()
            opens shouldBe 0
            winter.start(Settings(12_900, 3), world)
            repeat(20, winter::tick)
            opens shouldBe 1
            player.playerTimeOffset shouldBe 12_900L
            winter.clear()
            player.isPlayerTimeRelative shouldBe true
        }
    }

    "only open loaded columns receive drifting snow at a bounded distance from each viewer" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>()
            val viewer = mockk<Player>()
            val eye = Location(world, -.5, 73.62, -.5)
            val particles = mockk<PaperViewerParticles>(relaxUnitFun = true)
            val samples = mutableListOf<Location>()
            every { world.name } returns GUILD_WORLD
            every { world.players } returns listOf(viewer)
            every { world.minHeight } returns -64
            every { world.maxHeight } returns 320
            every { viewer.world } returns world
            every { viewer.uniqueId } returns UUID.randomUUID()
            every { viewer.entityId } returns -4
            every { viewer.isOnline } returns true
            every { viewer.isDead } returns false
            every { viewer.hasMetadata("NPC") } returns false
            every { viewer.isPlayerTimeRelative } returns false
            every { viewer.eyeLocation } returns eye
            every { particles.emit(viewer, capture(samples), Particle.SNOWFLAKE, 0, .012, -.035, .004, 1.0) } returns Unit
            val winter = OriginWinterAtmosphere(Random(421)) { particles }
            winter.start(Settings(13_000, 3), world)
            fun pass() = repeat(5, winter::tick)

            every { world.isChunkLoaded(any(), any()) } returns false
            pass()
            verify(exactly = 1) { world.isChunkLoaded(-1, -1) }
            verify(exactly = 0) { world.getHighestBlockYAt(any(), any(), HeightMap.MOTION_BLOCKING) }
            every { world.isChunkLoaded(any(), any()) } returns true
            every { world.getHighestBlockYAt(any(), any(), HeightMap.MOTION_BLOCKING) } returns 82
            pass()
            verify(exactly = 1) { world.getHighestBlockYAt(any(), any(), HeightMap.MOTION_BLOCKING) }
            every { world.getHighestBlockYAt(any(), any(), HeightMap.MOTION_BLOCKING) } answers {
                if (firstArg<Int>() == -1 && secondArg<Int>() == -1) 71 else 82
            }
            pass()
            samples.size shouldBe 0
            every { world.getHighestBlockYAt(any(), any(), HeightMap.MOTION_BLOCKING) } returns 71
            repeat(4) { pass() }
            samples.size shouldBe 12
            samples.all { hypot(it.x - eye.x, it.z - eye.z) in 3.75..12.0 && it.y - eye.y in .35..4.5 } shouldBe true
            samples.map { (it.x > eye.x) to (it.z > eye.z) }.toSet().size shouldBe 4
            winter.leave(viewer)
            pass()
            samples.size shouldBe 12
            winter.clear()
            winter.clear()
            verify(exactly = 1) { particles.close() }
            verify(exactly = 0) { viewer.resetPlayerTime() }
        }
    }
})
