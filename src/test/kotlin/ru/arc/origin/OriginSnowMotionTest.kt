package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.hypot

class OriginSnowMotionTest {
    private val base = JobPoint(2.5, 70.0, 3.5)

    @Test
    fun `a U-turn walks a large ball around the camera and never creates movement at rest`() {
        for (size in listOf(.70, 1.0, 4.0, 8.0)) {
            val radius = size / 2
            var feet = base
            var ball = feet.offset(dx = -radius - .14, dz = 1.60 + .22 * radius)
            assertEquals(null, snowFollow(ball, size, feet, feet, 180f))
            assertEquals(null, snowFollow(ball, size, feet, feet.offset(dx = 8.0), 180f))
            assertEquals(null, snowFollow(ball, size, feet, feet.offset(dy = .4), 180f))
            repeat(180) {
                val next = feet.offset(dz = -.20)
                val motion = checkNotNull(snowFollow(ball, size, feet, next, 180f))
                assertTrue(motion.z < .0 && hypot(motion.x, motion.z) <= .500001)
                ball = ball.offset(motion.x, .0, motion.z)
                feet = next
                assertTrue(hypot(ball.x - feet.x, ball.z - feet.z) >= radius + .37)
            }
            assertTrue(ball.z < feet.z && ball.x > feet.x)
        }
    }

    private class Layer {
        val renderer = mockk<PaperPacketDisplays>()
        val blocks = mutableListOf<PacketBlockDisplay>()
        var failAfter = Int.MAX_VALUE

        init {
            every { renderer.spawnBlock(any(), any()) } answers {
                check(blocks.size < failAfter) { "renderer stopped" }
                val block = mockk<PacketBlockDisplay>(relaxed = true)
                var interpolation = 0
                var teleport = 0
                every { block.interpolationDuration } answers { interpolation }
                every { block.teleportDuration } answers { teleport }
                every { block.interpolationDuration = any() } answers { interpolation = firstArg() }
                every { block.teleportDuration = any() } answers { teleport = firstArg() }
                blocks.add(block)
                block
            }
        }

        fun assertDuration(ticks: Int) {
            blocks.forEach {
                assertEquals(ticks, it.interpolationDuration)
                assertEquals(ticks, it.teleportDuration)
            }
        }
    }

    @Test
    fun `a planted ball returns to the fast queue and keeps its size and its display ids on each walk`() {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("snow")
                val player = paper.server.addPlayer()
                val fast = Layer()
                val props = Layer()
                val changes = mutableListOf<Boolean>()
                val active = OriginJobScene(fast.renderer, world, 2)
                val ball = SnowBuild(player.uniqueId, base, active, 0) { fixed ->
                    changes += fixed
                    if (fixed) OriginJobScene(props.renderer, world, 1)
                    else OriginJobScene(fast.renderer, world, 2)
                }
                ball.draw()
                val shell = fast.blocks.toList()
                assertEquals(11, shell.size)
                ball.advance(SnowStep(base.offset(dx = .25), null, .25, .48, .32), SnowStack(listOf(1.05)))
                ball.draw()
                fast.assertDuration(2)
                assertEquals(shell, fast.blocks)
                shell.forEach { verify(exactly = 1) { it.teleport(any()) } }
                ball.phase = SnowPhase.RESTING
                ball.draw()
                assertSame(active, ball.scene)
                assertEquals(emptyList<Boolean>(), changes)
                ball.phase = SnowPhase.PLACED
                ball.draw()
                ball.draw()
                assertEquals(listOf(true), changes)
                shell.forEach { verify(exactly = 1) { it.remove() } }
                val first = props.blocks.toList()
                assertEquals(10, first.size)
                props.assertDuration(1)

                ball.phase = SnowPhase.ROLLING
                ball.draw()
                assertEquals(1.05, ball.diameter)
                assertEquals(listOf(true, false), changes)
                first.forEach { verify(exactly = 1) { it.remove() } }
                val resumed = fast.blocks.drop(11)
                assertEquals(11, resumed.size)
                ball.advance(SnowStep(ball.base.offset(dz = .2), null, .2, .38, .0), SnowStack(listOf(1.062)))
                ball.draw()
                assertEquals(resumed, fast.blocks.drop(11))
                fast.assertDuration(2)
                fast.blocks.forEach { verify(exactly = 0) { it.attachTo(player) } }

                ball.phase = SnowPhase.PLACED
                ball.draw()
                resumed.forEach { verify(exactly = 1) { it.remove() } }
                val foundation = props.blocks.drop(10)
                assertEquals(10, foundation.size)
                props.assertDuration(1)
                ball.stack = SnowStack(ball.stack.sizes + 1.10)
                ball.draw()
                assertEquals(listOf(true, false, true), changes)
                assertEquals(30, props.blocks.size)
                assertEquals(OriginSnowFigure.body(ball.base, ball.stack, ball.yaw, emptySet()), ball.scene.parts)
                foundation.forEach { verify(exactly = 0) { it.remove() } }
                ball.scene.close()
                props.blocks.forEach { verify(exactly = 1) { it.remove() } }
            }
        }
    }

    @Test
    fun `failed static render retires just the incomplete copy and a retry installs the whole base`() {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("snow")
                val fast = Layer()
                val props = Layer().apply { failAfter = 3 }
                val active = OriginJobScene(fast.renderer, world, 2)
                val player = paper.server.addPlayer()
                val ball = SnowBuild(player.uniqueId, base, active, 0) { OriginJobScene(props.renderer, world, 1) }
                ball.draw()
                ball.base = base.offset(dx = 2.0)
                ball.phase = SnowPhase.PLACED
                assertThrows(IllegalStateException::class.java) { ball.draw() }
                assertSame(active, ball.scene)
                assertEquals(OriginSnowFigure.body(ball.base, ball.stack, ball.yaw, emptySet()), ball.scene.parts)
                fast.blocks.dropLast(1).forEach {
                    verify(exactly = 0) { it.attachTo(player) }
                    verify(exactly = 0) { it.remove() }
                }
                verify(exactly = 1) { fast.blocks.last().remove() }
                props.blocks.forEach { verify(exactly = 1) { it.remove() } }
                props.failAfter = Int.MAX_VALUE
                ball.repairScene = true
                ball.draw()
                ball.draw()
                assertEquals(13, props.blocks.size)
                assertEquals(10, ball.scene.parts.size)
                fast.blocks.forEach { verify(exactly = 1) { it.remove() } }
                ball.scene.close()
                props.blocks.forEach { verify(exactly = 1) { it.remove() } }
            }
        }
    }
}
