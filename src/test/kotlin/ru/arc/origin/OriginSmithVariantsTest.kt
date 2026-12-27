package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.sqrt

class OriginSmithVariantsTest : StringSpec({
    val stations = listOf(
        JobPoint(76.6215, 70.0, 79.2315) to JobPoint(75.5, 71.0, 80.5),
        JobPoint(76.4728, 70.0, 79.2553) to JobPoint(75.5, 71.0, 80.5),
        JobPoint(76.5, 70.0, 70.5) to JobPoint(76.5, 71.0, 71.5),
        JobPoint(76.7655, 70.0, 70.5) to JobPoint(76.5, 71.0, 71.5),
    )
    fun ArtisanFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.local(x: Double = .0, y: Double = .0, z: Double = .0): JobPoint {
        val delta = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(delta.x.toDouble(), delta.y.toDouble(), delta.z.toDouble())
    }
    fun JobPart.bottom() = local(y = -height / 2)
    fun JobPoint.distance(to: JobPoint) = (this - to).let { sqrt(it.dot(it)) }

    "the original clasp and the two new jobs start and finish empty on exactly the same clock" {
        for ((feet, bench) in stations) {
            val original = OriginSmithSequence(feet, bench)
            smithSequence(feet, bench, 0).frame(64) shouldBe original.frame(64)
            for (variant in 1..2) {
                val sequence = smithSequence(feet, bench, variant)
                sequence.duration shouldBe original.duration
                sequence.frame(-1) shouldBe original.frame(0)
                sequence.frame(sequence.duration) shouldBe original.frame(0)
                var previous = sequence.frame(0)
                for (tick in 2..sequence.duration step 2) {
                    val frame = sequence.frame(tick)
                    (frame.parts.size <= 16) shouldBe true
                    frame.parts.distinctBy { it.key }.size shouldBe frame.parts.size
                    frame.parts.all { it.block && it.glow == null && it.target == null } shouldBe true
                    frame.pose.feet.near(previous.pose.feet, .12) shouldBe true
                    frame.pose.left!!.near(previous.pose.left!!, .23) shouldBe true
                    frame.pose.right!!.near(previous.pose.right!!, .26) shouldBe true
                    frame.pose.look.near(previous.pose.look, .30) shouldBe true
                    for (part in frame.parts) {
                        val before = previous.parts.firstOrNull { it.key == part.key } ?: continue
                        part.at.near(before.at, .39) shouldBe true
                        (abs(part.rotation().dot(before.rotation())) > .91f) shouldBe true
                    }
                    previous = frame
                }
            }
            shouldThrow<IllegalArgumentException> { smithSequence(feet, bench, 3) }
        }
    }

    "three blows draw out the billet, then the stone runs along the near edge and back along the far one" {
        for ((feet, bench) in stations) {
            val blade = smithSequence(feet, bench, 1)
            blade.cues.map { it.tick } shouldBe listOf(52, 68, 82, 114, 132)
            for ((index, cue) in blade.cues.take(3).withIndex()) {
                val hit = blade.frame(cue.tick)
                val pressed = blade.frame(cue.tick + 2)
                val metal = hit.part("blade")
                val next = pressed.part("blade")
                val along = listOf(.156, .228, .307)[index]
                (along < metal.depth && next.depth > metal.depth && next.height < metal.height) shouldBe true
                (abs(next.depth * next.height - metal.depth * metal.height) < 1e-8) shouldBe true
                hit.part("face").bottom().near(cue.at, 1e-5) shouldBe true
                for (frame in listOf(hit, pressed)) {
                    val body = frame.part("blade")
                    val surface = body.local(.0, body.height / 2, along - body.depth / 2)
                    frame.part("face").bottom().near(surface, 1e-5) shouldBe true
                    (abs(body.bottom().y - bench.y) < 1e-5) shouldBe true
                }
                (blade.frame(cue.tick - 4).part("face").bottom().y > cue.at.y + .21) shouldBe true
            }
            blade.frame(100).parts.none { it.key == "stone" || it.key == "face" } shouldBe true
            for ((side, start) in listOf(-1 to 114, 1 to 132)) {
                val startAt = blade.frame(start).part("stone").bottom()
                val endAt = blade.frame(start + 12).part("stone").bottom()
                (startAt.distance(endAt) > .26) shouldBe true
                for (t in start..start + 12 step 2) {
                    val frame = blade.frame(t)
                    val body = frame.part("blade")
                    val stone = frame.part("stone")
                    val contact = stone.bottom()
                    val low = body.local(side * .053, body.height / 2, -body.depth / 2)
                    val high = body.local(side * .053, body.height / 2, body.depth / 2)
                    (abs(low.distance(contact) + contact.distance(high) - body.depth) < 1e-5) shouldBe true
                    val jaw = frame.part("clamp")
                    val edge = jaw.local(z = jaw.depth / 2)
                    for (i in listOf(-1, 1)) for (j in listOf(-1, 1)) {
                        val corner = stone.local(i * stone.width / 2, z = j * stone.depth / 2)
                        ((corner - edge).dot(high - low) > .0) shouldBe true
                    }
                }
            }
            val reveal = blade.frame(158)
            reveal.part("near-edge").depth shouldBe reveal.part("far-edge").depth
            (reveal.part("point").at.y > reveal.part("clamp").at.y + .06) shouldBe true
        }
    }

    "the two branches bend separately at the actual contact before the complete U is lifted and turned" {
        for ((feet, bench) in stations) {
            val shoe = smithSequence(feet, bench, 2)
            shoe.cues.map { it.tick } shouldBe listOf(54, 70, 100, 114, 128)
            for ((index, cue) in shoe.cues.withIndex()) {
                val side = if (index < 2) -1 else 1
                val hit = shoe.frame(cue.tick)
                val pressed = shoe.frame(cue.tick + 2)
                hit.part("branch-${-side}") shouldBe pressed.part("branch-${-side}")
                val before = hit.part("branch-$side")
                val after = pressed.part("branch-$side")
                (before.height > after.height && before.width < after.width) shouldBe true
                (abs(before.width * before.height - after.width * after.height) < 1e-8) shouldBe true
                for (frame in listOf(hit, pressed)) {
                    val branch = frame.part("branch-$side")
                    val metal = branch.local(.0, branch.height / 2, .149 - branch.depth / 2)
                    (abs(branch.bottom().y - bench.y) < 1e-5) shouldBe true
                    frame.part("face").bottom().near(metal, 1e-5) shouldBe true
                    frame.part("grip").at shouldBe frame.pose.left
                }
                hit.part("face").bottom().near(cue.at, 1e-5) shouldBe true
                (shoe.frame(cue.tick - 4).part("face").bottom().y > cue.at.y + .18) shouldBe true
            }
            fun opening(tick: Int) = shoe.frame(tick).let { it.part("heel--1").at.distance(it.part("heel-1").at) }
            (opening(48) > opening(72) && opening(72) > opening(130)) shouldBe true
            (abs(opening(130) - opening(158)) < 1e-6) shouldBe true
            val show = shoe.frame(158)
            for (s in listOf(-1, 1)) (show.part("heel-$s").at.y > show.part("crown").at.y + .26) shouldBe true
        }
    }
})
