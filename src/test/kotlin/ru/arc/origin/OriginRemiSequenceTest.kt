package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class OriginRemiSequenceTest : StringSpec({
    val home = JobPoint(.5, 70.0, 60.5)
    val scene = OriginRemiSequence(home, -153.4349)
    fun ArtisanFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.local(x: Double, y: Double, z: Double): JobPoint {
        val v = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
    }

    // Measure against the oriented faces actually drawn by the shared villager and prop models.
    fun JobPart.axes() = listOf(local(1.0, .0, .0) - at, local(.0, 1.0, .0) - at, local(.0, .0, 1.0) - at)
    fun JobPart.radius(axes: List<JobPoint>, n: JobPoint) =
        (width * abs(axes[0].dot(n)) + height * abs(axes[1].dot(n)) + depth * abs(axes[2].dot(n))) / 2
    fun JobPart.faceGap(other: JobPart): Double {
        val a = axes()
        val b = other.axes()
        return (a + b).maxOf { n -> abs((at - other.at).dot(n)) - radius(a, n) - other.radius(b, n) }
    }

    "the tankard returns behind the hip and both empty hands settle without a jump at display cadence" {
        val rest = scene.frame(0)
        rest.parts.isEmpty() shouldBe true
        rest.pose.right shouldBe scribeRestHand(rest.pose, true)
        rest.pose.left shouldBe scribeRestHand(rest.pose, false)
        scene.frame(-1) shouldBe rest
        scene.frame(scene.duration) shouldBe rest
        scene.frame(scene.duration + 1) shouldBe rest
        var previous = rest
        for (t in 2..scene.duration step 2) {
            val f = scene.frame(t)
            check(f.pose.feet == home && f.pose.stride == .0)
            check(f.parts.map { it.key }.distinct().size == f.parts.size)
            check(f.parts.all { it.block && it.glow == null && it.target == null })
            check(f.parts.isNotEmpty() == (t in 14..186))
            check(f.pose.right!!.near(previous.pose.right!!, .13)) { "right hand jumped at $t" }
            check(f.pose.left!!.near(previous.pose.left!!, .12)) { "left hand jumped at $t" }
            check(f.pose.look.near(previous.pose.look, .20)) { "gaze jumped at $t" }
            for (p in f.parts) {
                val old = previous.parts.firstOrNull { it.key == p.key } ?: continue
                check(p.at.near(old.at, .15)) { "${p.key} jumped at $t" }
            }
            previous = f
        }
        scene.frame(14).part("handle").at.near(scene.frame(186).part("handle").at, .00001) shouldBe true
    }

    "the fingers hold the handle and towel while the cup clears the nose and the bent right arm" {
        for (t in 14..186 step 2) {
            val f = scene.frame(t)
            val actor = scribeActorFrame(Artisan.REMI.id, f.pose).associateBy { it.key }
            check(actor.getValue("right-hand").at.near(f.part("handle").at, .00001))
            for (p in f.parts) {
                if (p.key == "handle" || p.key.startsWith("lug-")) continue
                for (key in listOf("nose", "right-forearm", "right-cuff", "right-hand", "coat")) {
                    check(p.faceGap(actor.getValue(key)) > .001) { "${p.key} intersects $key at $t" }
                }
            }
            if (t in 40..116) {
                val pad = f.part("pad")
                check(pad.faceGap(actor.getValue("left-hand")) in -.009..-.001) { "lost towel at $t" }
                if (t in 54..100) {
                    val stave = f.part("stave-1")
                    val touch = pad.local(-pad.width / 2, .0, .0)
                    val offset = touch - stave.local(stave.width / 2, .0, .0)
                    val axes = stave.axes()
                    check(abs(offset.dot(axes[0])) < .00001) { "cloth left the wood at $t" }
                    check(abs(offset.dot(axes[1])) + pad.height / 2 < stave.height / 2)
                    check(abs(offset.dot(axes[2])) < stave.depth / 2)
                }
            }
        }
    }

    "the cloth crosses the grain as the wrist turns, then the cup stays aloft through a nod" {
        fun wipeHeight(t: Int) = scene.frame(t).let { f ->
            val side = f.part("stave-1")
            (f.part("pad").at - side.at).dot(side.axes()[1])
        }
        for (t in listOf(62, 78, 94)) check(wipeHeight(t) > .045 && wipeHeight(t - 8) < .001)
        check(abs(scene.frame(66).part("handle").yaw - scene.frame(74).part("handle").yaw) > .55)
        fun pitch(t: Int) = scribeActorFrame(Artisan.REMI.id, scene.frame(t).pose).single { it.key == "head" }.pitch
        check(pitch(140) > pitch(132) + .25 && pitch(140) > pitch(146) + .20)
        for (t in 128..144 step 2) {
            val f = scene.frame(t)
            check(f.part("hoop").at.y > home.y + 1.43)
            check(f.parts.none { it.key == "pad" })
        }
    }

    "a quarter turn carries the folded wrist and all outer corners with the same stand" {
        val other = OriginRemiSequence(JobPoint(-3.5, 81.0, 2.5), scene.facing - 90)
        fun JobPoint.turned() = other.stand.offset(z - home.z, y - home.y, home.x - x)
        fun JobPart.corner() = local(width / 2, height / 2, depth / 2)
        for (t in listOf(14, 30, 40, 48, 66, 94, 108, 132, 158, 180)) {
            val f = scene.frame(t)
            val rotated = other.frame(t)
            check(f.pose.right!!.turned().near(rotated.pose.right!!, .00001))
            check(f.pose.left!!.turned().near(rotated.pose.left!!, .00001))
            for (p in f.parts) check(p.corner().turned().near(rotated.part(p.key).corner(), .00001))
        }
    }
})
