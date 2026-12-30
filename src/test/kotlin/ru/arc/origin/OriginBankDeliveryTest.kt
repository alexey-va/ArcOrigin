package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.util.Transformation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class OriginBankDeliveryTest {
    @Test
    fun `every active teller and visitor gets each tick without accelerating other desks or rescanning viewers`() {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val scheduler = TestTaskScheduler()
            val active = OriginScribeCast.active
            val bank = listOf(Artisan.NINA.id, Artisan.TAISIYA.id, Artisan.ZINAIDA.id)
            val other = Artisan.DORAN.id
            val calls = (bank + other).associateWith { mutableListOf<Int>() }
            var tick = 0
            val scans = mutableListOf<Int>()
            check(active.isEmpty())
            try {
                for ((id, history) in calls) {
                    active[id] = mockk<OriginScribeBody>(relaxed = true) {
                        every { resident } returns true
                        every { update(world, matchNullable { true }, any()) } answers {
                            history.add(tick)
                            if (id == Artisan.NINA.id && args[1] != null) scans.add(tick)
                            true
                        }
                    }
                }
                OriginScribeCast(mockk(), LifecycleTaskScope(scheduler)).use { cast ->
                    cast.open()
                    repeat(19) { tick++; scheduler.tick() }
                }
                scheduler.tick(2)
                for (id in bank) assertEquals((2..19).toList(), calls[id])
                assertEquals((2..18 step 2).toList(), calls[other])
                assertEquals(listOf(2, 10, 18), scans)
            } finally {
                for (id in calls.keys) active.remove(id)
            }
        }
    }

    @Test
    fun `the camera sees nearby seats first and receives the last row within four ticks`() {
        assertEquals(0, bankSeatDelay(64.0))
        assertEquals(2, bankSeatDelay(65.0))
        assertEquals(2, bankSeatDelay(256.0))
        assertEquals(4, bankSeatDelay(257.0))
    }

    @Test
    fun `walking across the hall advances the head and boot in world space with no rebases or rest packets`() {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("bank")
                val renderer = mockk<PaperPacketDisplays>()
                val item = mockk<PacketItemDisplay>(relaxed = true)
                val block = mockk<PacketBlockDisplay>(relaxed = true)
                val feet = JobPoint(-63.5, 78.0625, 13.5)
                val head = JobPart("head", feet.offset(dy = 1.55), Material.PAPER, 1.0, fixed = true)
                val shoe = JobPart("shoe", feet.offset(dy = .11), Material.BROWN_WOOL, .2, .22, .25)
                val positions = mutableListOf<Location>()
                val transforms = mutableListOf<Transformation>()
                every { item.transformation = capture(transforms) } returns Unit
                every { item.teleport(capture(positions)) } returns Unit
                every { renderer.spawnItem(any(), any()) } returns item
                every { renderer.spawnBlock(any(), any()) } returns block
                OriginJobScene(renderer, world, OriginArtisan.FRAME).use { rig ->
                    val route = (0..128).map { tick ->
                        listOf(head, shoe).map { it.copy(at = it.at.offset(dz = -.125 * tick)) }
                    }
                    route.forEach(rig::show)
                    repeat(3) { rig.show(route.last()) }
                    assertEquals(route.drop(1).map { it.first().at }, positions.map { it.jobPoint() })
                    assertEquals(1, transforms.size)
                    assertEquals(.0f, transforms.single().translation.length())
                    verify(exactly = 128) { block.teleport(any()) }
                    verify(exactly = 1) { block.transformation = any() }
                    for (display in listOf(item, block)) {
                        verify(exactly = 1) { display.pauseWhenNotObserved = false }
                        verify(exactly = 1) { display.interpolationDuration = 2 }
                        verify(exactly = 1) { display.teleportDuration = 2 }
                    }
                    verify(exactly = 1) { renderer.spawnItem(any(), any()) }
                    verify(exactly = 1) { renderer.spawnBlock(any(), any()) }
                }
                verify(exactly = 1) { item.remove() }
                verify(exactly = 1) { block.remove() }
            }
        }
    }
}
