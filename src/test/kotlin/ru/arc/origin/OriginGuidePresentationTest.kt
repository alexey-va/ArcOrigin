package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime

class OriginGuidePresentationTest {
    private val feet = JobPoint(9.3, 70.0, -4.2)

    @Test
    fun `every wave frame enlarges about the boots and other actors retain their proportions`() {
        val idle = ScribePose(feet, 62.0, feet.offset(-3.0, 1.62, 1.0))
        val scale = scribeScale(447)
        assertEquals(1.5, scale)
        for (tick in 0..GREETING_TICKS) {
            val pose = deskGreeting(idle, feet.offset(-3.0, 1.62, 1.0), true, tick, 62.0)
            val normal = scribeActorFrame(447, pose)
            val large = normal.scaledFigure(feet, scale)
            assertEquals(normal.map { it.key }, large.map { it.key })
            assertSame(normal, normal.scaledFigure(feet, scribeScale(Artisan.MILA.id)))
            for ((before, after) in normal.zip(large)) {
                assertTrue(after.at.scaledAbout(feet, 1.0 / scale).near(before.at, .000001))
                assertEquals(before.rotation(), after.rotation())
                assertEquals(before.block, after.block)
                assertEquals(before.width * scale, after.width)
                assertEquals(before.height * scale, after.height)
                assertEquals(before.depth * scale, after.depth)
                assertEquals(null, after.glow)
            }
            val head = large.single { it.key == "head" }
            assertFalse(head.block)
            assertEquals(1.5, head.itemDepth)
            assertTrue(head.at.y - feet.y in 2.30..2.56)
        }
        assertTrue(Artisan.entries.filterNot { it == Artisan.GUIDE }.all { scribeScale(it.id) == 1.0 })
    }

    @Test
    fun `only tracked newcomers share the moving outline and it retires on promotion or exit`() {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("square")
            val renderer = mockk<PaperPacketDisplays>()
            val groups = mutableListOf<PacketDisplayAudienceGroup>()
            val display = mockk<PacketItemDisplay>(relaxed = true)
            lateinit var eligible: (Player) -> Boolean
            every { renderer.createAudienceGroup(any()) } answers {
                eligible = firstArg()
                mockk<PacketDisplayAudienceGroup>(relaxed = true).also { groups.add(it) }
            }
            every { renderer.spawnItem(any(), any()) } returns display
            fun player(newbie: Boolean, admin: Boolean = false) = mockk<Player> {
                every { hasPermission("group.newbie") } returns newbie
                every { hasPermission("group.admin") } returns admin
            }
            val first = player(true)
            val second = player(true)
            val veteran = player(false)
            val admin = player(true, true)
            val viewers = mutableSetOf(first, second, veteran, admin)
            val head = JobPart("head", feet.offset(dy = 1.65), Material.PLAYER_HEAD, 1.0, fixed = true)
            val frame = listOf(head).scaledFigure(feet, scribeScale(447))
            OriginGuideOutline(renderer, world, 2) { it in viewers }.use { outline ->
                outline.update(veteran, frame)
                outline.update(admin, frame)
                outline.show(frame)
                verify(exactly = 0) { renderer.spawnItem(any(), any()) }
                outline.update(first, frame)
                outline.update(second, frame)
                // Changing membership must invalidate an in-flight capture even if the
                // other newcomer keeps the outline alive. Steady scans reuse the gate.
                outline.update(second, frame)
                assertEquals(2, groups.size)
                verify(exactly = 1) { groups[0].close() }
                verify(exactly = 0) { groups[1].close() }
                assertTrue(eligible(first) && eligible(second))
                assertFalse(eligible(veteran) || eligible(admin))
                viewers.remove(second)
                assertFalse(eligible(second))
                viewers.add(second)
                val next = frame.map { it.copy(at = it.at.offset(dx = .1)) }
                outline.show(next)
                val transforms = mutableListOf<Transformation>()
                verify(exactly = 1) {
                    renderer.spawnItem(any(), any())
                    display.glowColorOverride = Color.fromRGB(0x62F2D1)
                    display.isGlowing = true
                    display.transformation = capture(transforms)
                    display.teleport(any())
                }
                assertEquals(Vector3f(1.5f, 1.5f, 1.5f), transforms.single().scale)
                every { first.hasPermission("group.newbie") } returns false
                outline.update(first, next)
                assertEquals(3, groups.size)
                verify(exactly = 1) { groups[1].close() }
                verify(exactly = 0) { groups[2].close() }
                assertFalse(eligible(first))
                assertTrue(eligible(second))
                outline.remove(second)
                assertFalse(eligible(second))
                assertEquals(0, outline.displayCount)
            }
            verify(exactly = 1) { display.remove() }
            assertEquals(3, groups.size)
            for (group in groups) verify(exactly = 1) { display.audienceGroup = group; group.close() }
        }
    }
}
