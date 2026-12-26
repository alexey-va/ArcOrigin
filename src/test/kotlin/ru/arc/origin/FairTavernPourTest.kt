package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.Location
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs

class FairTavernPourTest : StringSpec({
    val at = Location(null, -5.0, 71.0, 52.43, 180f, 0f)
    fun List<JobPart>.part(key: String) = single { it.key == key }
    fun close(a: Double, b: Double) = (abs(a - b) < 1e-7) shouldBe true
    fun JobPoint.vector() = Vector3f(x.toFloat(), y.toFloat(), z.toFloat())
    fun List<JobPart>.sight() = part("head").rotation().transform(Vector3f(0f, 0f, 1f))
    fun List<JobPart>.looksAt(point: JobPoint) {
        val left = point - part("eye-1").at
        val right = point - part("eye1").at
        (sight().distance(left.vector().add(right.vector()).normalize()) < 1e-6f) shouldBe true
    }

    "the sight line meets the tap, rising surface, wet spot and moving cloth in the rotated tavern" {
        for (yaw in listOf(180f, 37f, -89f)) {
            val origin = at.clone().apply { this.yaw = yaw }
            var previous: Vector3f? = null
            for (age in 26..168 step 2) {
                val pose = FairKeeperPour(origin, age)
                val body = pose.keeper()
                val tray = pose.tray()
                val sight = body.sight()
                previous?.let { (it.distance(sight) < .22f) shouldBe true }
                previous = sight
                when (age) {
                    in 28..34, in 150..158 -> body.looksAt(tray.part("work-foot").at.offset(dy = .151 + .133))
                    46, 48 -> tray.part("nozzle").let { body.looksAt(it.at.offset(dy = -it.height / 2)) }
                    in 62..84 -> tray.part("ale").let { body.looksAt(it.at.offset(dy = it.height / 2)) }
                    108 -> body.looksAt(tray.part("wet").at)
                    in 116..138 -> body.looksAt(tray.part("cloth").at)
                }
            }
        }
    }

    "an interrupted wipe turns the whole face and foamy cap toward the guest's moving eyes and returns to rest" {
        val pour = FairKeeperPour(at, 116)
        val feet = pour.feet
        var previous = pour.keeper().part("head")
        for (age in 0..FairTavernModel.RELEASE step 2) {
            val eyes = feet.jobPoint().offset(-2.2, 1.62 - age * .012, .4 - age * .04)
            val body = FairTavernModel.keeper(feet, anger = .75, replyAge = age, eyes = eyes, previousHead = previous)
            val head = body.part("head")
            (abs(head.pitch - previous.pitch) <= .16001) shouldBe true
            if (age >= 10) body.looksAt(eyes)
            previous = head
            val neutral = FairTavernModel.keeper(feet, anger = .75, replyAge = age)
            val pivot = neutral.part("head")
            val turn = head.rotation().mul(pivot.rotation().conjugate())
            for (p in neutral.dropWhile { it.key != "head" }) {
                val rotated = body.part(p.key)
                val offset = turn.transform((p.at - pivot.at).vector())
                (offset.distance((rotated.at - head.at).vector()) < 1e-6f) shouldBe true
                (abs(Quaternionf(turn).mul(p.rotation()).dot(rotated.rotation())) > .999999f) shouldBe true
                rotated.material shouldBe p.material
            }
        }
        repeat(5) { previous = FairTavernModel.keeper(feet, previousHead = previous).part("head") }
        previous shouldBe FairTavernModel.keeper(feet).part("head")
        val overhead = FairTavernModel.keeper(feet, eyes = feet.jobPoint().offset(dy = 4.0))
        (overhead.sight().y in 0f..0.48f) shouldBe true
    }

    "the keeper grips the loop and the rotating valve, then wipes the actual drip point" {
        for (yaw in listOf(180f, 37f)) {
            val origin = at.clone().apply { this.yaw = yaw }
            var last: JobPart? = null
            for (age in 0..FairKeeperPour.END step 2) {
                val pose = FairKeeperPour(origin, age)
                val tray = pose.tray()
                val body = pose.keeper()
                tray.map { it.key }.distinct().size shouldBe tray.size
                body.map { it.key }.distinct().size shouldBe body.size
                tray.filter { it.glow != null }.map { it.key }.toSet() shouldBe
                    setOf("mug-1-clay", "mug-1-handle", "mug1-clay", "mug1-handle")
                val handle = tray.part("work-handle")
                last?.let { handle.at.near(it.at, .15) shouldBe true }
                last = handle
                if (age in 32..108) body.part("fist-1").at.near(handle.at, 1e-7) shouldBe true
                if (age in 146..160) body.part("fist1").at.near(handle.at, 1e-7) shouldBe true
                if (age in 46..88) body.part("fist1").at.near(tray.part("knob").at, 1e-7) shouldBe true
                if (age in 116..138) {
                    body.part("fist-1").at.near(tray.part("cloth").at.offset(dy = .112), 1e-7) shouldBe true
                }
                if (age == 122) tray.part("cloth").at.near(tray.part("wet").at, .055) shouldBe true
                val foot = tray.part("work-foot")
                val mat = tray.part("pad")
                val bottom = foot.at.y - foot.height / 2
                val support = mat.at.y + mat.height / 2
                (bottom >= support - 1e-7) shouldBe true
                if (age == 106 || age == 0 || age >= 160) close(bottom, support)
                if (age >= 174) (tray.part("work-hatch").height > .5) shouldBe true
            }
            val idle = FairKeeperPour(origin, 0)
            val end = FairKeeperPour(origin, FairKeeperPour.END)
            end.tray() shouldBe idle.tray()
            end.feet shouldBe idle.feet
        }
    }

    "a continuous stream fills the open tankard, the valve closes before the last drop falls on the board" {
        fun tray(t: Int) = FairKeeperPour(at, t).tray()
        tray(48).none { it.key == "ale" || it.key == "stream" } shouldBe true
        var level = .0
        for (t in 52..84 step 2) {
            val frame = tray(t)
            val spout = frame.part("nozzle")
            val stream = frame.part("stream")
            val liquid = frame.part("ale")
            close(stream.at.y + stream.height / 2, spout.at.y - spout.height / 2)
            close(stream.at.y - stream.height / 2, liquid.at.y + liquid.height / 2)
            close(stream.at.x, liquid.at.x)
            close(stream.at.z, liquid.at.z)
            (liquid.height > level) shouldBe true
            level = liquid.height
        }
        tray(86).none { it.key == "stream" } shouldBe true
        tray(86).part("work-crest").height shouldBe FairTavernModel.mug().part("crest").height
        tray(86).part("knob") shouldBe tray(0).part("knob")
        val drop = tray(104).part("drop")
        drop.at.near(tray(106).part("wet").at, .035) shouldBe true
        tray(130).none { it.key == "wet" || it.key == "drop" } shouldBe true
    }

    "two reserves slide out of independent hatches, stay unlit in transit and cannot be taken twice" {
        val frame = slot<List<JobPart>>()
        val tray = mockk<OriginJobScene>()
        justRun { tray.show(capture(frame)) }
        val keeper = mockk<OriginJobScene>(relaxUnitFun = true)
        val home = FairKeeperPour(at, 0).feet
        val feet = home.clone()
        val pour = FairTavernPour(at, home, feet, tray, keeper)
        for (t in 1..108) pour.tick(t, true, false)
        frame.captured.any { it.key == "stream" } shouldBe true
        val before = feet.clone()
        pour.take(0, 108)
        pour.take(1, 109)
        frame.captured.none { it.key.startsWith("mug") } shouldBe true
        pour.tick(110, false, true) shouldBe true
        feet shouldBe before
        frame.captured.none { it.key == "stream" } shouldBe true
        pour.take(0, 111)
        var previousZ = Double.POSITIVE_INFINITY
        for (t in 111..133) {
            pour.tick(t, false, true) shouldBe false
            pour.ready(0) shouldBe (t >= 132)
            pour.ready(1) shouldBe (t >= 133)
            val frameNow = frame.captured
            if (t >= 112) {
                val pot = frameNow.part("mug-1-clay")
                close(pot.at.y, at.y + FairTavernModel.MUG_Y)
                if (t == 112) (pot.at.z > frameNow.part("hatch-1").at.z + pot.depth / 2) shouldBe true
                (pot.at.z <= previousZ) shouldBe true
                previousZ = pot.at.z
                (pot.glow != null) shouldBe pour.ready(0)
            }
        }
        val settled = frame.captured
        for (t in 134..400) pour.tick(t, false, false)
        frame.captured shouldBe settled
        verify(exactly = 31) { keeper.show(any()) }
    }
})
