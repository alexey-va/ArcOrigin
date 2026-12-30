package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class OriginSnowMotionTest {
    private val base = JobPoint(2.5, 70.0, 3.5)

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
    fun `the same loose displays roll and ride until a successful placement changes owners once`() {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("snow")
                val player = paper.server.addPlayer()
                val fast = Layer()
                val props = Layer()
                var placements = 0
                val active = OriginJobScene(fast.renderer, world, 2)
                val ball = SnowBuild(player.uniqueId, base, active, 0) {
                    placements++
                    OriginJobScene(props.renderer, world, 1)
                }
                ball.draw()
                val shell = fast.blocks.toList()
                assertEquals(11, shell.size)
                ball.advance(SnowStep(base.offset(dx = .25), null, .25, .48, .32), SnowStack(listOf(1.05)))
                ball.draw()
                fast.assertDuration(2)
                assertEquals(shell, fast.blocks)
                shell.forEach { verify(exactly = 1) { it.teleport(any()) } }

                fun lift() {
                    ball.scene.carryOnHead(player, ball.base.offset(dy = -.18))
                    ball.phase = SnowPhase.CARRIED
                }
                lift()
                ball.draw() // A rejected placement leaves the ball on the player.
                assertEquals(0, placements)
                assertSame(active, ball.scene)
                fast.assertDuration(0)
                for (display in shell) {
                    verify(exactly = 1) { display.attachTo(player) }
                    verify(exactly = 0) { display.detach(); display.remove() }
                }

                ball.phase = SnowPhase.ROLLING
                ball.base = base.offset(dz = 3.0)
                ball.spin = .0
                ball.draw()
                ball.draw() // No movement yet, even if the owner redraws the same frame.
                fast.assertDuration(0)
                shell.forEach { verify(exactly = 1) { it.detach() } }
                ball.advance(SnowStep(ball.base.offset(dz = .2), null, .2, .38, .0), ball.stack)
                ball.draw()
                fast.assertDuration(2)
                assertEquals(shell, fast.blocks)
                assertEquals(0, placements)
                lift()
                ball.phase = SnowPhase.PLACED
                ball.draw()
                shell.forEach { verify(exactly = 1) { it.remove() } }
                val foundation = props.blocks.toList()
                assertEquals(10, foundation.size)
                props.assertDuration(1)
                ball.stack = SnowStack(ball.stack.sizes + .90)
                ball.draw()
                assertEquals(1, placements)
                assertEquals(20, props.blocks.size)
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
                ball.scene.carryOnHead(player, base.offset(dy = -.18))
                ball.phase = SnowPhase.CARRIED
                ball.base = base.offset(dx = 2.0)
                ball.phase = SnowPhase.PLACED
                assertThrows(IllegalStateException::class.java) { ball.draw() }
                assertSame(active, ball.scene)
                assertEquals(OriginSnowFigure.body(ball.base, ball.stack, ball.yaw, emptySet()), ball.scene.parts)
                fast.blocks.dropLast(1).forEach {
                    verify(exactly = 1) { it.detach() }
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
