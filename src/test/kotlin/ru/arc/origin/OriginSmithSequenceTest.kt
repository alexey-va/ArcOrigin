package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class OriginSmithSequenceTest : StringSpec({
    val hammer = JobPoint(75.5, 71.01, 80.5)
    val master = JobPoint(76.5, 71.04, 71.5)
    val stations = listOf(
        OriginSmithSequence(JobPoint(76.6215, 70.0, 79.2315), hammer),
        OriginSmithSequence(JobPoint(76.5, 70.0, 70.5), master),
        // Citizens can settle off-centre after returning from a joint cycle.
        OriginSmithSequence(JobPoint(76.4728, 70.0, 79.2553), hammer),
        OriginSmithSequence(JobPoint(76.7655, 70.0, 70.5), master),
    )

    fun ArtisanFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.surface(y: Double, z: Double = .0): JobPoint {
        val delta = rotation().transform(Vector3f(0f, (height * y).toFloat(), (depth * z).toFloat()))
        return at.offset(delta.x.toDouble(), delta.y.toDouble(), delta.z.toDouble())
    }
    fun ArtisanFrame.face() = part("hammer-face").surface(-.5)
    fun ArtisanFrame.metal(edge: Boolean) = if (edge) part("strap").surface(.5, .5) else part("rivet").surface(.5)

    "the high clasp stays in sight at contact and while the iron yields" {
        for (station in stations) {
            val id = if (station.bench == hammer) 358 else 349
            for (cue in station.cues) for (tick in listOf(cue.tick, cue.tick + 2)) {
                val frame = station.frame(tick)
                val body = scribeActorFrame(id, frame.pose).associateBy { it.key }
                val fist = body.getValue("right-hand").at
                val head = body.getValue("head").at
                check(fist.y < head.y - .26 && body.getValue("right-forearm").at.y < head.y - .27)
                val face = frame.part("hammer-face")
                check(abs(face.surface(-.5, .5).y - face.surface(-.5, -.5).y) < 1e-6)
            }
        }
    }

    "each ring comes from the actual striking face and the same face follows the metal through compression" {
        for (station in stations) {
            station.cues.map { it.tick } shouldBe listOf(64, 86, 112, 130)
            for ((i, cue) in station.cues.withIndex()) {
                val edge = i < 2
                val hit = station.frame(cue.tick)
                val pressed = station.frame(cue.tick + 2)
                hit.face().near(hit.metal(edge), 1e-5) shouldBe true
                hit.face().near(cue.at, 1e-5) shouldBe true
                pressed.face().near(pressed.metal(edge), 1e-5) shouldBe true
                (pressed.face().y < hit.face().y - .025) shouldBe true
                (station.frame(cue.tick - 6).face().y > cue.at.y + .35) shouldBe true
                (station.frame(cue.tick - 2).face().y > cue.at.y + .15) shouldBe true
                (station.frame(cue.tick + 6).face().y > pressed.face().y + .10) shouldBe true
                hit.parts.none { it.key.startsWith("spark-") } shouldBe true
                pressed.parts.count { it.key.startsWith("spark-") } shouldBe 3
            }
        }
    }

    "the base stays seated, the strip closes before peening and the finished clasp turns over in the same tongs" {
        for (station in stations) {
            val bent = station.frame(48)
            val flat = station.frame(88)
            val done = station.frame(132)
            for (tick in 48..138 step 2) {
                val frame = station.frame(tick)
                val base = frame.part("base")
                base shouldBe bent.part("base")
                (abs(base.surface(-.5).y - station.bench.y) < 1e-5) shouldBe true
                frame.pose.left shouldBe frame.part("tongs-grip").at
                frame.pose.right shouldBe frame.part("hammer-grip").at
            }
            (abs(bent.part("strap").pitch) > .5) shouldBe true
            (abs(flat.part("strap").pitch) < 1e-6) shouldBe true
            flat.part("strap") shouldBe done.part("strap")
            val pin = flat.part("rivet")
            val head = done.part("rivet")
            (head.height < pin.height / 3 && head.width > pin.width * 1.7) shouldBe true
            (abs(pin.width * pin.height * pin.depth - head.width * head.height * head.depth) < 1e-8) shouldBe true
            val show = station.frame(152)
            val turn = station.frame(164)
            (show.part("base").at.y > station.bench.y + .20) shouldBe true
            (show.part("base").pitch > .30 && turn.part("base").pitch < -.20) shouldBe true
            for (frame in listOf(show, turn)) {
                frame.pose.left shouldBe frame.part("tongs-grip").at
                frame.part("rivet").width shouldBe head.width
            }
        }
    }

    "the clasp and hammer clear the outside of each elbow as they leave and return to the belt" {
        for (station in stations) {
            val forward = station.bench - station.stand
            val left = JobPoint(forward.z, .0, -forward.x)
            for (tick in listOf(30, 34, 174, 178)) {
                val frame = station.frame(tick)
                ((frame.part("base").at - frame.pose.left!!).dot(left) > .25) shouldBe true
            }
            for (tick in listOf(40, 44, 150, 154)) {
                val frame = station.frame(tick)
                ((frame.part("hammer-head").at - frame.pose.right!!).dot(left) < -.30) shouldBe true
            }
        }
    }

    "both working distances have a clean loop, stable grips and continuous projected frames" {
        for (station in stations) {
            val start = station.frame(0)
            start.pose.feet shouldBe station.stand
            start.parts.isEmpty() shouldBe true
            station.frame(station.duration) shouldBe start
            station.frame(-1) shouldBe start
            station.frame(station.duration + 1) shouldBe start
            var previous = start
            for (tick in 2..station.duration step 2) {
                val frame = station.frame(tick)
                frame.parts.map { it.key }.distinct().size shouldBe frame.parts.size
                frame.parts.all { it.block && it.glow == null && it.target == null } shouldBe true
                frame.pose.feet.near(previous.pose.feet, .12) shouldBe true
                frame.pose.left!!.near(previous.pose.left!!, .23) shouldBe true
                val swinging = tick in 46..134
                frame.pose.right!!.near(previous.pose.right!!, if (swinging) .45 else .19) shouldBe true
                frame.pose.look.near(previous.pose.look, .26) shouldBe true
                for (part in frame.parts) {
                    val old = previous.parts.firstOrNull { it.key == part.key } ?: continue
                    val hammerArc = swinging && (part.key.startsWith("hammer-") || part.key == "shaft")
                    part.at.near(old.at, if (hammerArc) .81 else .35) shouldBe true
                    (abs(part.rotation().dot(old.rotation())) > if (hammerArc) .91f else .93f) shouldBe true
                }
                previous = frame
            }
        }
    }
})
