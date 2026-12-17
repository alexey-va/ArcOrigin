package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class FairPrivyTest : StringSpec({
    val model = FairPrivyModel
    val base = Location(null, .0, .0, .0)

    fun JobPart.point(x: Double, y: Double, z: Double): JobPoint {
        val offset = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble())
    }

    "the seat hands off to the outside button only after the latch closes" {
        val idle = model.frame(base, 1.0, 0)
        val closed = model.frame(base, .0, 0)
        idle.single { it.glow != null }.key shouldBe "seat"
        for (i in 1..8) model.frame(base, i / 9.0, 0).none { it.glow != null } shouldBe true
        val button = closed.single { it.glow != null }
        button.key shouldBe "plunger"
        button.material shouldBe Material.RED_CONCRETE
        val pushed = model.frame(base, .0, 1).single { it.key == button.key }
        (button.at.z - pushed.at.z > .08) shouldBe true
        val door = closed.single { it.key == "door" }
        (closed.single { it.key == "knob" }.at.z < door.at.z && button.at.z > door.at.z) shouldBe true
        val seat = idle.single { it.key == "seat" }
        val eye = model.rider(0).offset(dy = 1.62 - .60)
        (abs(eye.y - 1.62 + .70 - seat.at.y - seat.height / 2) < .001) shouldBe true
        // A horizontal ray from inside crosses the cut-out but hits both shoulders of the heart.
        val aperture = closed.filter { it.key.startsWith("heart-") && abs(it.at.y - eye.y) < it.height / 2 }
        aperture.size shouldBe 2
        aperture.all { abs(it.at.x) - it.depth / 2 in .12..0.30 } shouldBe true
        model.frame(base, .0, model.RESET) shouldBe idle
    }

    "both hinges and the bottom skid stay fixed on their axes through closure, recoil and recovery" {
        for (yaw in listOf(0f, 90f, -90f, 180f, 37f)) {
            val at = Location(null, 14.5, 68.0, -6.5, yaw, 0f)
            val original = at.clone()
            val rest = model.frame(at, 1.0, 0)
            val names = rest.map { it.key }
            names.distinct() shouldBe names
            val skid = rest.single { it.key == "sill" }
            val pivot = skid.point(.0, -skid.height / 2, -skid.depth / 2)
            for (t in -9..model.RESET) {
                val frame = model.frame(at, (-t / 9.0).coerceIn(.0, 1.0), maxOf(0, t))
                frame.map { it.key } shouldBe names
                if (t in 1 until model.RESET) frame.none { it.glow != null } shouldBe true
                val sill = frame.single { it.key == "sill" }
                sill.point(.0, -sill.height / 2, -sill.depth / 2).near(pivot, 1e-6) shouldBe true
                val leaf = frame.single { it.key == "door" }
                for (y in listOf(.375, 1.378)) {
                    val hinge = frame.single { it.key == "hinge$y" }
                    // JOML's float quaternion loses a few millionths of a block close to a half-turn.
                    leaf.point(.0, y - .841, -.60).near(hinge.at, 1e-5) shouldBe true
                }
            }
            at shouldBe original
        }
    }

    "the door clears the guest before takeoff and the whole cabin lands behind the exit" {
        val path = (0..model.LAND).map { tick ->
            model.rider(tick).offset(dy = if (tick < model.LAND) -.60 else .0)
        }
        path.take(model.RELEASE + 1).distinct().size shouldBe 1
        val launch = model.frame(base, .0, model.RELEASE)
        launch.single { it.key == "sill" }.pitch shouldBe .0
        launch.single { it.key == "door" }.yaw shouldBe .0
        path.drop(model.RELEASE).zipWithNext().all { (a, b) -> b.z > a.z && a.near(b, .24) } shouldBe true
        path.all { it.y in .0..0.39 } shouldBe true
        path.last().near(JobPoint(.0, .0, model.EXIT), 1e-8) shouldBe true
        (model.LAND < model.THUD) shouldBe true
        val flat = model.frame(base, .0, model.THUD)
        flat.single { it.key == "sill" }.pitch shouldBe -PI / 2
        (model.frame(base, .0, model.THUD + 2).first().pitch > -PI / 2 + .08) shouldBe true
        val signs = listOf(-.5, .5)
        for (t in 0..model.RESET) {
            val frame = model.frame(base, .0, t)
            for (part in frame) {
                for (x in signs) for (y in signs) for (z in signs) {
                    val p = part.point(x * part.width, y * part.height, z * part.depth)
                    check(p.y in -1e-6..3.55 && abs(p.x) < 1.20 && p.z in -3.65..2.35) { "$t ${part.key} @ $p" }
                    if (t == model.THUD) check(p.z < -.75)
                }
            }
        }
    }

    "three flies circle above the face without crossing the camera or inheriting its yaw" {
        val eye = Location(null, 14.5, 69.62, -6.5, 87f, 15f)
        val origin = eye.clone()
        var last = emptyList<JobPart>()
        for (tick in 0..140 step 2) {
            val frame = model.flies(eye, tick, "visitor")
            frame.size shouldBe 6
            frame.distinctBy { it.key }.size shouldBe 6
            frame.all { part ->
                val p = part.at - eye.jobPoint()
                hypot(p.x, p.z) in .479..0.621 && p.y in .19..0.52
            } shouldBe true
            if (last.isNotEmpty()) frame.zip(last).all { (a, b) ->
                a.key == b.key && a.at.near(b.at, .39)
            } shouldBe true
            last = frame
        }
        eye shouldBe origin
    }
})
