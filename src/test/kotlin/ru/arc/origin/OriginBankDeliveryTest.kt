package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.util.Transformation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class OriginBankDeliveryTest {
    private val feet = JobPoint(-63.5, 78.0625, 13.5)
    private val head = JobPart("head", feet.offset(dy = 1.55), Material.PAPER, 1.0, fixed = true)

    @Test
    fun `far poses interpolate across four ticks and never lose the last pose or a handoff`() {
        val delivery = OriginBankDelivery(2)
        val start = listOf(head)
        val bow = listOf(head.copy(pitch = .32))
        val paper = bow + head.copy(key = "slip")
        assertTrue(delivery.submit(0, feet, start, false))
        assertEquals(4, delivery.pose.duration)
        assertFalse(delivery.submit(2, feet, bow, false))
        assertTrue(delivery.submit(4, feet, start, false))
        assertFalse(delivery.submit(6, feet, bow, false))
        assertSame(bow, delivery.settle(8))
        assertNull(delivery.settle(10))
        assertTrue(delivery.submit(10, feet, paper, false))
        assertTrue(delivery.submit(12, feet, start, false))
        assertTrue(delivery.submit(14, feet, bow, true))
        assertEquals(2, delivery.pose.duration)
        assertTrue(delivery.submit(16, feet, start, true))
        assertFalse(delivery.submit(18, feet, bow, false))
        delivery.clear()
        assertNull(delivery.settle(20))
        assertTrue(delivery.submit(20, feet, start, false))
    }

    @Test
    fun `the camera sees nearby seats first and receives the last row within four ticks`() {
        assertEquals(0, bankSeatDelay(64.0))
        assertEquals(2, bankSeatDelay(65.0))
        assertEquals(2, bankSeatDelay(256.0))
        assertEquals(4, bankSeatDelay(257.0))
    }

    @Test
    fun `one local transform moves a fixed item and a block without teleporting or respawning them`() {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("bank")
                val renderer = mockk<PaperPacketDisplays>()
                val item = mockk<PacketItemDisplay>(relaxed = true)
                val block = mockk<PacketBlockDisplay>(relaxed = true)
                val moves = mutableListOf<Transformation>()
                every { item.transformation = capture(moves) } returns Unit
                every { renderer.spawnItem(any(), any()) } returns item
                every { renderer.spawnBlock(any(), any()) } returns block
                val local = JobLocalPose(2)
                val frame = listOf(head, JobPart("shoe", feet.offset(dy = .11), Material.BROWN_WOOL, .2, .22, .25))
                local.update(feet, 2)
                OriginJobScene(renderer, world, 2, localPose = local).use { rig ->
                    rig.show(frame)
                    val turn = frame.map { it.copy(at = it.at.offset(dx = .15), yaw = .9) }
                    rig.show(turn)
                    rig.show(turn)
                    verify(exactly = 0) { item.teleport(any()) }
                    verify(exactly = 0) { block.teleport(any()) }
                    verify(exactly = 2) { block.transformation = any() }
                    verify(exactly = 1) { item.pauseWhenNotObserved = true }
                    assertEquals(2, moves.size)
                    assertEquals(.15f, moves.last().translation.x, 1e-5f)
                    assertEquals(.6f, moves.last().translation.y, 1e-5f)
                    local.update(feet.offset(dx = 2.5), 4)
                    rig.show(turn.map { it.copy(at = it.at.offset(dx = 2.5)) })
                    verify(exactly = 1) { item.teleport(any()) }
                    verify(exactly = 1) { block.teleport(any()) }
                    verify(exactly = 1) { item.interpolationDuration = 4 }
                    assertEquals(.15f, moves.last().translation.x, 1e-5f)
                    verify(exactly = 1) { renderer.spawnItem(any(), any()) }
                    verify(exactly = 1) { renderer.spawnBlock(any(), any()) }
                }
                verify(exactly = 1) { item.remove() }
                verify(exactly = 1) { block.remove() }
            }
        }
    }
}
