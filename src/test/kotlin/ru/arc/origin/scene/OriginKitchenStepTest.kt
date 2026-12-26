package ru.arc.origin.scene

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.origin.JobPart
import ru.arc.origin.JobPoint
import ru.arc.origin.near
import ru.arc.origin.offset
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginKitchenStepTest : FreeSpec({
    "Jasper cuts on the supported board, pushes those pieces into the pot and brings the same spoon to his lips" {
        val paper = MockBukkitTestRuntime.open()
        try {
            val kitchen = OriginScenePlan.load(Files.createTempDirectory("origin-chef-")).scene("brewery-kitchen")
            val cycle = kitchen.cycles.single()
            cycle.actorIds shouldBe setOf(411)
            val step = cycle.steps.last() as OriginKitchenStep
            (cycle.steps.first() as OriginSceneStep.Move).anchor shouldBe step.stand
            val motion = step.motion(kitchen)
            val parts = motion.frame(0).parts.associateBy(JobPart::key)
            fun KitchenFrame.part(id: String) = this.parts.single { it.key == id }
            fun bottom(box: JobPart) = box.at.y - box.height / 2
            val deck = parts.getValue("board").let { it.at.y + it.height / 2 }
            bottom(parts.getValue("base")) shouldBe motion.board.y
            bottom(parts.getValue("pot")) shouldBe motion.pot.y
            for ((i, tick) in motion.cuts.withIndex()) {
                val strike = motion.frame(tick)
                val edge = strike.part("edge")
                (abs(bottom(edge) - deck) < .00001) shouldBe true
                // The contact must lie on the finite cutting edge, not just its infinite axis.
                val x = motion.board.x - .111 + .111 * i
                val dx = x - edge.at.x
                val dz = motion.board.z - edge.at.z
                (abs(dx * sin(edge.yaw) + dz * cos(edge.yaw)) < .001) shouldBe true
                (abs(dx * cos(edge.yaw) - dz * sin(edge.yaw)) < edge.width / 2) shouldBe true
                (motion.frame(tick - motion.chop / 2).part("edge").at.y > deck + .14) shouldBe true
                val sliced = motion.frame(tick + motion.chop / 2).part("carrot-$i")
                (sliced.at.x < strike.part("carrot-$i").at.x - .03) shouldBe true
                (abs(bottom(sliced) - deck) < .00001) shouldBe true
            }
            val soup = motion.frame(motion.pickedUp)
            val surface = soup.part("broth").let { it.at.y + it.height / 2 }
            for (i in 0..3) {
                val slice = soup.part("carrot-$i")
                (slice.at.y + slice.height / 2 < surface) shouldBe true
                (abs(slice.at.x - motion.pot.x) < .16 && abs(slice.at.z - motion.pot.z) < .16) shouldBe true
            }
            val sip = motion.frame(motion.sip)
            val yaw = Math.toRadians(sip.yaw)
            sip.part("spoon").at.near(motion.feet.offset(-.262 * sin(yaw), 1.482, .262 * cos(yaw)), .001) shouldBe true
            soup.part("spoon").at.near(motion.frame(motion.end).part("spoon").at, .001) shouldBe true
            var previous: KitchenFrame? = null
            for (tick in 0..motion.end) {
                val frame = motion.frame(tick)
                val chef = motion.cook(tick, frame)
                chef.pose.feet shouldBe motion.feet
                chef.pose.right shouldBe frame.grip
                (chef.parts === frame.parts) shouldBe true
                if (tick in motion.cuts) {
                    chef.pose.left!!.near(frame.part("edge").at, .20) shouldBe false
                    chef.pose.look shouldBe frame.part("edge").at
                }
                if (tick == motion.sip) {
                    chef.pose.left!!.near(frame.part("spoon").at, .25) shouldBe true
                    (chef.pose.crouch > .035) shouldBe true
                }
                if (tick <= motion.swept + motion.change / 2) frame.grip.near(frame.part("grip").at, .06) shouldBe true
                if (tick >= motion.pickedUp) {
                    val shaft = frame.part("shaft")
                    val axis = JobPoint(sin(shaft.yaw) * cos(shaft.pitch), -sin(shaft.pitch), cos(shaft.yaw) * cos(shaft.pitch))
                    val distance = (shaft.at - frame.grip).dot(axis).coerceIn(-shaft.depth / 2, shaft.depth / 2)
                    frame.grip.near(shaft.at - axis * distance, .08) shouldBe true
                }
                previous?.let { before ->
                    frame.grip.near(before.grip, .07) shouldBe true
                    frame.part("spoon").at.near(before.part("spoon").at, .10) shouldBe true
                }
                previous = frame
            }
            shouldThrow<IllegalArgumentException> { step.copy(pot = step.board).validate(kitchen) }
            shouldThrow<IllegalArgumentException> { step.copy(stand = "unknown").validate(kitchen) }
        } finally {
            paper.close()
        }
    }
})
