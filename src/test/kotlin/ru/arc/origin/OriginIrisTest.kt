package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import io.mockk.verifyOrder
import org.bukkit.World
import org.bukkit.entity.Player
import org.joml.Vector3f
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.util.function.Predicate

private fun irisLayout(): OriginCharmsLayout {
    val file = Files.createTempFile("iris", ".yml")
    try {
        OriginIrisSequence::class.java.getResourceAsStream("/modules/origin-charms.yml")!!.use { Files.write(file, it.readBytes()) }
        return OriginCharmsLayout(Config(file.parent, file.fileName.toString()))
    } finally {
        Files.deleteIfExists(file)
    }
}

class OriginIrisTest : StringSpec({
    val layout = irisLayout()
    val desk = layout.scribe
    val scene = OriginIrisSequence(desk, layout.iris)
    fun OriginIrisFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.local(x: Double, y: Double, z: Double): JobPoint {
        val point = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(point.x.toDouble(), point.y.toDouble(), point.z.toDouble())
    }

    "one public book starts at rest, its two loose leaves lift separately and the next visit opens the closed book" {
        val first = scene.frame(0)
        first.parts shouldBe desk.idle
        first.pose.feet shouldBe layout.iris.home
        val last = scene.frame(layout.iris.duration)
        last.pose.feet shouldBe layout.iris.home
        last.part("scribe-nib") shouldBe first.part("scribe-nib")
        last.part("scribe-pull-1") shouldBe first.part("scribe-pull-1")
        last.parts.none { it.key.startsWith("iris-") } shouldBe true
        scene.frame(0, reopen = true).parts shouldBe last.parts
        scene.frame(60, reopen = true).parts shouldBe scene.frame(60).parts
        val lift = scene.frame(82)
        lift.part("scribe-cover0") shouldBe first.part("scribe-cover0")
        lift.part("scribe-page1") shouldBe first.part("scribe-page1")
        (lift.part("scribe-page0").at.z > first.part("scribe-page0").at.z + .16) shouldBe true
        val other = scene.frame(116)
        other.part("scribe-page0") shouldBe first.part("scribe-page0")
        other.part("scribe-cover1") shouldBe first.part("scribe-cover1")
        other.part("scribe-ink0-1").yaw shouldBe other.part("scribe-page1").yaw
        (other.part("scribe-page1").at.z > first.part("scribe-page1").at.z + .15) shouldBe true
        val keys = desk.furniture.map { it.key }.toSet()
        for (tick in 0..layout.iris.duration step layout.frame) {
            val parts = scene.frame(tick).parts
            parts.none { it.key in keys || it.glow != null || it.target != null || it.focusTarget != null } shouldBe true
            parts.map { it.key }.distinct().size shouldBe parts.size
        }
    }

    "hands follow the pen, drawer and weight at contact, and the nib writes at the end of the actual line" {
        for (tick in 52..224 step 2) {
            val frame = scene.frame(tick)
            frame.pose.right shouldBe frame.part("scribe-ferrule").at
            if (tick in 120..132) frame.pose.left!!.near(frame.part("scribe-pull-1").at, .081) shouldBe true
            if (tick in 142..178) frame.pose.left shouldBe frame.part("iris-grip").at
        }
        for (tick in 230..264 step 2) {
            val frame = scene.frame(tick)
            frame.pose.right shouldBe frame.part("iris-grip").at
        }
        for ((row, tick) in listOf(80, 196, 208).withIndex()) {
            val frame = scene.frame(tick)
            val word = frame.part("scribe-word$row-1")
            val nib = frame.part("scribe-nib")
            val end = word.local(word.width * (if (row == 1) -.5 else .5), .0, .0)
            nib.local(.0, -nib.height / 2, .0).near(end, .010) shouldBe true
        }
        for (tick in 166..228 step 2) {
            val frame = scene.frame(tick)
            val foot = frame.part("iris-foot")
            val rule = frame.part("scribe-rule-1-1")
            foot.local(.0, .0, -foot.depth / 2).near(rule.local(.132, .015, rule.depth / 2), 1e-5) shouldBe true
        }
    }

    "leaving, losing the actor and interrupting a take each restore the existing idle desk" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>(relaxed = true)
            val viewer = mockk<Player>(relaxed = true)
            val actor = mockk<OriginScribeActor>(relaxed = true)
            val idle = mockk<OriginJobScene>(relaxed = true)
            var seen = true
            var available = true
            every { world.getNearbyPlayers(any(), any<Double>(), any<Predicate<in Player>>()) } answers {
                if (seen) listOf(viewer) else emptyList()
            }
            every { actor.start() } returns true
            every { actor.show(any()) } answers { available }
            val run = OriginIrisScene(layout, world, mockk(relaxed = true), actor)
            run.tick(0, idle)
            run.tick(150, idle)
            run.interrupt(150, idle)
            run.tick(152, idle)
            verify(exactly = 1) { actor.close() }
            verify(exactly = 1) { actor.start() }
            verify(exactly = 2) { idle.show(desk.idle) }
            run.tick(220, idle)
            seen = false
            run.tick(230, idle)
            verify(exactly = 2) { actor.close() }
            seen = true
            available = false
            run.tick(340, idle)
            verify(exactly = 3) { actor.close() }
            verify(exactly = 5) { idle.show(desk.idle) }
        }
    }

    "the first pending admission interrupts Iris before payment and no table may restart her until the last worker leaves" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = OddJobWorld().also { it.name = CHARMS_WORLD; paper.server.addWorld(it) }
            val one = paper.server.addPlayer()
            val two = paper.server.addPlayer()
            for (p in listOf(one, two)) p.teleport(layout.table.offset(dz = 2.0).inWorld(world))
            val clock = TestTaskScheduler()
            val pay = mockk<OriginCharmPay>(relaxed = true)
            val iris = mockk<OriginIrisScene>(relaxed = true)
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            lateinit var admit: (Int) -> Unit
            every { pay.begin(any(), any(), any(), any()) } answers { admit = thirdArg() }
            OriginCharmsGame(layout, world, renderer, pay, LifecycleTaskScope(clock), iris = iris) { false }.use { game ->
                game.open()
                clock.tick(2)
                game.beginShift(one) shouldBe true
                verifyOrder { iris.tick(2L, any()); iris.interrupt(2L, any()); pay.begin(one, any(), any(), any()) }
                clock.tick(20)
                admit(0)
                game.currentCase(one.uniqueId)?.scribing shouldBe false
                game.beginShift(two) shouldBe true
                clock.tick(20)
                game.stop(one) shouldBe true
                clock.tick(20)
                verify(exactly = 1) { iris.tick(any(), any()) }
                verify(exactly = 1) { iris.interrupt(any(), any()) }
                game.stop(two) shouldBe true
                clock.tick(2)
                verify(exactly = 2) { iris.tick(any(), any()) }
            }
            verify(exactly = 1) { iris.close() }
        }
    }

    "cancelling while admission is pending leaves the same public desk clean, even after a late reply" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = OddJobWorld().also { it.name = CHARMS_WORLD; paper.server.addWorld(it) }
            val player = paper.server.addPlayer()
            player.teleport(layout.table.offset(dz = 2.0).inWorld(world))
            val viewers = mockk<World>(relaxed = true)
            every { viewers.getNearbyPlayers(any(), any<Double>(), any<Predicate<in Player>>()) } returns
                listOf(mockk<Player>(relaxed = true))
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            val actor = mockk<OriginScribeActor>(relaxed = true)
            every { actor.start() } returns true
            every { actor.show(any()) } returns true
            val iris = spyk(OriginIrisScene(layout, viewers, renderer, actor))
            val pay = mockk<OriginCharmPay>(relaxed = true)
            val clock = TestTaskScheduler()
            val shared = slot<OriginJobScene>()
            lateinit var admit: (Int) -> Unit
            every { pay.begin(any(), any(), any(), any()) } answers {
                shared.captured.parts shouldBe desk.idle
                admit = thirdArg()
            }
            OriginCharmsGame(layout, world, renderer, pay, LifecycleTaskScope(clock), iris = iris) { false }.use { game ->
                game.open()
                clock.tick(152)
                verify(exactly = 1) { iris.tick(152L, capture(shared)) }
                shared.captured.parts shouldBe scene.frame(150).parts
                game.beginShift(player) shouldBe true
                verify(exactly = 1) { actor.close() }
                game.stop(player) shouldBe true
                admit(0)
                game.isWorking(player.uniqueId) shouldBe false
                game.currentCase(player.uniqueId) shouldBe null
                clock.tick(58)
                shared.captured.parts shouldBe desk.idle
                verify(exactly = 1) { actor.start() }
                clock.tick(2)
                verify(exactly = 2) { actor.start() }
                shared.captured.parts shouldBe desk.idle
            }
            shared.captured.parts shouldBe emptyList()
        }
    }
})
