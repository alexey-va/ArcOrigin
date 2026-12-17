package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.joml.Vector3f
import kotlin.math.abs

class FairCatapultTest : StringSpec({
    val model = FairCatapultModel
    val at = Location(null, 21.5, 67.0, 24.5, 90f, 0f)
    val hay = Location(null, 8.5, 67.0, 24.5)

    "boarding passes the light to the lever and both controls turn with the wagon" {
        for (yaw in listOf(0f, 37f, 90f, -90f, 180f)) {
            val base = at.clone().apply { this.yaw = yaw }
            val landing = base.clone().add(base.direction.multiply(14))
            val idle = model.frame(base, landing, 0)
            val loaded = model.frame(base, landing, 0, true)
            val bucket = idle.single { it.glow != null }
            bucket.key shouldBe "bucket"
            bucket.at.near(model.bucket(base).jobPoint(), 1e-8) shouldBe true
            val grip = loaded.single { it.glow != null }
            grip.key shouldBe "grip"
            grip.at.near(model.handle(base).jobPoint(), 1e-8) shouldBe true
            val stroke = model.frame(base, landing, 5, true)
            stroke.none { it.glow != null } shouldBe true
            (stroke.single { it.key == grip.key }.at - grip.at).dot(base.direction.let {
                JobPoint(it.x, it.y, it.z)
            }).let { it > 1.0 } shouldBe true
            model.frame(base, landing, model.END) shouldBe idle
        }
    }

    "the passenger stays exactly on the tilted cushion through release, then clears the bucket" {
        for (tick in 0..model.RELEASE) {
            val frame = model.frame(at, hay, tick, true)
            val pad = frame.single { it.key == "pad" }
            val up = pad.rotation().transform(Vector3f(.0f, (pad.height / 2).toFloat(), .0f))
            val surface = pad.at.offset(up.x.toDouble(), up.y.toDouble(), up.z.toDouble())
            surface.near(model.seat(at, hay, tick).jobPoint(), 1e-6) shouldBe true
            // The forward corners of a seated player's shoes must remain behind the outer face.
            val cup = frame.single { it.key == "bucket" }
            val foot = surface.offset(-.74, -.14) - cup.at
            val local = cup.rotation().conjugate().transform(Vector3f(foot.x.toFloat(), foot.y.toFloat(), foot.z.toFloat()))
            (local.z < cup.depth / 2) shouldBe true
        }
        val first = model.seat(at, hay, 0)
        (model.seat(at, hay, 4).y < first.y - .08) shouldBe true
        val release = model.seat(at, hay, model.RELEASE)
        val before = release.jobPoint() - model.seat(at, hay, model.RELEASE - 1).jobPoint()
        val after = model.seat(at, hay, model.RELEASE + 1).jobPoint() - release.jobPoint()
        after.near(before, .06) shouldBe true
        val free = model.RELEASE + 2
        val pan = model.frame(at, hay, free).single { it.key == "pad" }
        (model.seat(at, hay, free).y - pan.at.y > .45) shouldBe true
    }

    "short and long arcs meet the hay crown exactly once even with a one-block change of level" {
        for (range in listOf(11.0, 16.0)) for (rise in -1..1) {
            val landing = at.clone().add(-range, rise.toDouble(), .0)
            val original = landing.clone()
            val path = (0..model.END).map { model.seat(at, landing, it) }
            path.zipWithNext().all { (a, b) -> a.jobPoint().near(b.jobPoint(), .74) } shouldBe true
            path.all { abs(it.z - at.z) < 1e-8 && it.yaw == at.yaw } shouldBe true
            val flight = path.subList(model.RELEASE, model.IMPACT + 1)
            flight.zipWithNext().all { (a, b) -> b.x < a.x } shouldBe true
            flight.windowed(3).all { (a, b, c) -> abs(c.y - 2 * b.y + a.y + .028125) < 1e-8 } shouldBe true
            (flight.maxOf { it.y } - at.y in 5.9..7.0) shouldBe true
            val top = model.frame(at, landing, model.IMPACT).single { it.key == "crown" }
            val contact = top.at.y + top.height / 2
            (path[model.IMPACT - 1].y > contact && path[model.IMPACT + 1].y < contact) shouldBe true
            path[model.IMPACT].jobPoint().near(JobPoint(landing.x, contact, landing.z), 1e-8) shouldBe true
            path.subList(model.IMPACT, model.END).all { it.y - .60 >= landing.y - 1e-8 } shouldBe true
            path.last().jobPoint().near(landing.jobPoint().offset(1.70), 1e-8) shouldBe true
            landing shouldBe original
        }
    }

    "the stack compresses on contact, throws straw, then two boots kick while the rider is tucked inside" {
        fun frame(age: Int) = model.frame(at, hay, model.IMPACT + age, true)
        val base = frame(-1)
        base.none { it.key.startsWith("straw") || it.key.startsWith("boot") } shouldBe true
        frame(0).count { it.key.startsWith("straw") } shouldBe 9
        val crown = base.single { it.key == "crown" }
        (frame(3).single { it.key == crown.key }.height < crown.height - .20) shouldBe true
        for (age in 9..24) {
            val existing = frame(age)
            val legs = existing.filter { it.key.startsWith("boot") }
            legs.size shouldBe 2
            legs.all { it.at.y > hay.y + 2.38 } shouldBe true
            val rider = model.seat(at, hay, model.IMPACT + age)
            rider.jobPoint().near(hay.jobPoint().offset(dy = .60), 1e-8) shouldBe true
            val top = existing.single { it.key == crown.key }
            (rider.y - .60 + 1.91 < top.at.y + top.height / 2) shouldBe true
        }
        (frame(10).single { it.key == "boot1" }.pitch > frame(10).single { it.key == "boot-1" }.pitch) shouldBe true
        (frame(15).single { it.key == "boot1" }.pitch < frame(15).single { it.key == "boot-1" }.pitch) shouldBe true
        for (age in -1..model.END - model.IMPACT) {
            val keys = frame(age).map { it.key }
            keys.distinct() shouldBe keys
            keys.containsAll(base.map { it.key }) shouldBe true
        }
        frame(30).map { it.key } shouldBe base.map { it.key }
    }
})
