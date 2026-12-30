package ru.arc.origin

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PaperPacketDisplays
import kotlin.random.Random

class OriginScribeGestureTest {
    private val hands = listOf(369, 393, 399, 402, 405, 411, 439)
    private val all = hands + listOf(349, 350, 355, 358, 367, 390, 426, 447, 466, 467, 468)

    @Test
    fun `per worker shuffled bags survive interleaved turns even when the previous last is drawn first`() {
        val order = Random(1977)
        val cast = OriginScribeCast(mockk<PaperPacketDisplays>(), LifecycleTaskScope(TestTaskScheduler()))
        assertEquals(all.toSet(), OriginScribeCast.identities.keys)
        val history = all.associateWith { mutableListOf<Int>() }
        repeat(150) {
            for (id in all.shuffled(order)) history.getValue(id).add(cast.draw(id))
        }
        for (sequence in history.values) {
            sequence.chunked(3).forEach { assertEquals(setOf(0, 1, 2), it.toSet()) }
            sequence.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
        }
    }

    @Test
    fun `a hidden citizen has no outline and keeps all unrelated flags`() {
        assertEquals(0x20.toByte(), concealedFlags(0x40))
        for (original in 0..255) {
            val result = concealedFlags(original.toByte()).toInt() and 255
            assertEquals(original and 0x9f, result and 0x9f)
            assertEquals(0x20, result and 0x60)
            assertEquals(result.toByte(), concealedFlags(result.toByte()))
        }
    }

    @Test
    fun `each stationary worker has three distinct paths and always returns both hands with no forgotten prop`() {
        val feet = JobPoint(54.5, 70.0, -120.55)
        val idle = ScribePose(feet, -89.0, feet.offset(1.0, 1.65))
        for (id in hands) {
            val actions = (0..2).map { variant ->
                val series = ScribeInterlude(id, variant, idle)
                val frames = generateSequence { if (series.done) null else series.next() }.take(40).toList()
                assertEquals(32, frames.size)
                assertEquals(ArtisanFrame(idle, emptyList()), frames.last())
                assertEquals(ArtisanFrame(idle, emptyList()), scribeGesture(id, variant, idle, 0))
                assertTrue(frames.any { it.pose.right != scribeRestHand(idle, true) && it.pose.right != null })
                for ((pose, props) in frames) {
                    assertEquals(feet, pose.feet)
                    assertEquals(props.size, props.distinctBy { it.key }.size)
                    assertTrue(props.size <= 5, "npc=$id action=$variant count=${props.size}")
                    assertTrue(props.all { it.key.startsWith("gesture-") && it.at.near(feet, 2.4) && it.block })
                }
                frames.map { it.pose.right to it.pose.left }
            }
            assertEquals(3, actions.distinct().size, "NPC $id must move differently, even without props")
        }
    }
}
