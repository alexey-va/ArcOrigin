package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class FairLogTest : StringSpec({
    val model = FairLogModel
    val base = Location(null, .0, .0, .0)

    "both pickable fish lie on the spar and the spectators' crate faces the audience after rotation" {
        fun frame(at: Location) = model.arena(at) + model.pile(at, playing = false) +
            model.fish(at, -1) + model.fish(at, 1)
        val idle = frame(base)
        idle.map { it.key }.distinct().size shouldBe idle.size
        idle.filter { it.glow != null }.map { it.key } shouldBe listOf("fish-1-body", "fish1-body")
        val top = idle.single { it.key == "log-crown" }.let { it.at.y + it.depth / 2 }
        (abs(top - model.TOP) < 1e-8) shouldBe true
        for (s in listOf(-1, 1)) {
            val belly = idle.single { it.key == "fish$s-belly" }
            (abs(belly.at.y - belly.height / 2 - top) < .01) shouldBe true
            // Both ends of the longer belly sit on the crown, clear of the centre and the far post.
            (belly.at.x * s - belly.depth / 2 > .65) shouldBe true
            (belly.at.x * s + belly.depth / 2 < 2.5) shouldBe true
        }
        val ready = model.pile(base, playing = true).filter { it.glow != null }
        (ready.isNotEmpty() && ready.all { it.key.startsWith("top-") }) shouldBe true
        for (yaw in listOf(-90f, 35f, 180f)) {
            val at = Location(null, 14.0, 68.0, -5.0, yaw, 0f)
            val original = at.clone()
            val angle = Math.toRadians(yaw.toDouble())
            for ((p, q) in idle.zip(frame(at))) {
                q.key shouldBe p.key
                val (x, y, z) = p.at
                q.at.near(at.jobPoint().offset(x * cos(angle) - z * sin(angle), y,
                    z * cos(angle) + x * sin(angle)), 1e-7) shouldBe true
            }
            at shouldBe original
        }
    }

    "long fish leave room between the riders and stay inside their own pickup zones" {
        val left = FairLogRider(-1, 0)
        val right = FairLogRider(1, 0)
        val span = right.feet(12).x - left.feet(12).x
        (span in 2.8..2.9) shouldBe true
        for (rider in listOf(left, right)) {
            val side = rider.side
            val idle = model.fish(base, side)
            val nose = idle.single { it.key.endsWith("-nose") }
            val grip = idle.single { it.key.endsWith("-grip") }
            (abs(nose.at.x - grip.at.x) > 2.0) shouldBe true
            for (part in idle) {
                val center = part.at.x * side
                (abs(center - model.PICK_X) + part.depth / 2 <= model.PICK_HALF) shouldBe true
                (center - part.depth / 2 > .3) shouldBe true
            }
            rider.strike(20, onTarget = true)
            for (t in 12..30) {
                (abs(rider.feet(t).y - model.TOP) < 1e-8) shouldBe true
                val palm = rider.feet(t).offset(-side * .267, .375, -side * .359)
                val held = model.fish(base, side, rider, t).single { it.key.endsWith("-grip") }
                held.at.near(palm, .28) shouldBe true
            }
        }
    }

    "the fish reaches the cheek before contact and a miss or repeated input cannot turn into a hit" {
        for (s in listOf(-1, 1)) {
            val attacker = FairLogRider(s, 0)
            val defender = FairLogRider(-s, 0)
            attacker.strike(20, onTarget = false)
            attacker.strike(21, onTarget = true)
            val start = 20 + FairLogRider.RECOVERY
            (20 until start).none { attacker.ready(it) || attacker.connects(it) } shouldBe true
            attacker.ready(start) shouldBe true
            val cheek = defender.feet(start).offset(dy = 1.02)
            fun pose(t: Int) = model.fish(base, s, attacker, t, defender)
            fun nose(t: Int) = pose(t).single { it.key.endsWith("-nose") }.at
            nose(20 + FairLogRider.CONTACT).near(cheek, .6) shouldBe false
            attacker.strike(start, onTarget = true)
            val hit = start + FairLogRider.CONTACT
            (start..start + FairLogRider.RECOVERY).filter(attacker::connects) shouldBe listOf(hit)
            nose(start + 2).near(cheek, 1.35) shouldBe false
            // Connect at the near cheek. Aiming at the centre puts the muzzle inside the camera.
            val contact = cheek.offset(s * .223, -.18, -s * .235)
            nose(hit - 1).near(contact, .195) shouldBe true
            for (p in pose(hit)) {
                val eye = (cheek - p.at).let { Vector3f(it.x.toFloat(), it.y.toFloat(), it.z.toFloat()) }
                p.rotation().transformInverse(eye)
                val dx = (abs(eye.x) - p.width / 2).coerceAtLeast(.0)
                val dy = (abs(eye.y) - p.height / 2).coerceAtLeast(.0)
                val dz = (abs(eye.z) - p.depth / 2).coerceAtLeast(.0)
                (dx * dx + dy * dy + dz * dz > .14 * .14) shouldBe true
            }
            nose(hit - 1).near(nose(hit), 1e-8) shouldBe true
            pose(hit).map { it.key } shouldBe model.fish(base, s).map { it.key }
            pose(hit).all { it.glow == null } shouldBe true
            nose(start + FairLogRider.RECOVERY).near(nose(start), 1e-8) shouldBe true
        }
    }

    "spectators can shift the balance but a crowd of tomato throwers cannot land the last blow" {
        val rider = FairLogRider(-1, 0)
        rider.hit(20, byTomato = true)
        rider.hit(35, byTomato = true)
        rider.slips shouldBe 1
        rider.hit(36, byTomato = true)
        rider.slips shouldBe 2
        repeat(12) { rider.hit(52 + it * 16, byTomato = true) }
        rider.slips shouldBe 7
        rider.fell shouldBe null
        (rider.feet(260).z in 0.3..0.38) shouldBe true
        rider.hit(260, byTomato = false)
        rider.fell shouldBe 260
        rider.hit(261, byTomato = false)
        rider.fell shouldBe 260
        rider.ready(280) shouldBe false
    }

    "the fourth clean slap drops the passenger into the trough and the spray exists only at the water" {
        val rider = FairLogRider(1, 0)
        for (t in listOf(20, 40, 60)) {
            rider.hit(t, byTomato = false)
            rider.fell shouldBe null
            (rider.feet(t + 3).x > rider.feet(t).x) shouldBe true
            (rider.feet(t + 10).z > rider.feet(t).z) shouldBe true
        }
        rider.hit(80, byTomato = false)
        rider.fell shouldBe 80
        val landing = 80 + FairLogRider.SPLASH
        val water = model.arena(base).single { it.key == "water" }.let { it.at.y + it.height / 2 }
        (rider.feet(landing - 1).y > water && rider.feet(landing + 1).y < water) shouldBe true
        (abs(rider.feet(landing).y - water) < .01) shouldBe true
        model.splash(base, rider, landing - 1).isEmpty() shouldBe true
        model.splash(base, rider, landing).size shouldBe 12
        model.splash(base, rider, landing + 14).isEmpty() shouldBe true
        val path = (80..landing + 14).map(rider::feet)
        path.zipWithNext().all { (a, b) -> a.near(b, .35) } shouldBe true
        path.last().z.let { it > .8 && it < 1.42 } shouldBe true
        (path.last().y + .92 > model.CRATE_Y) shouldBe true
    }

    "neither fallen fish pokes through the front rim, tomato shelf or log" {
        for (s in listOf(-1, 1)) {
            val rider = FairLogRider(s, 0)
            for (t in listOf(20, 40, 60, 80)) rider.hit(t, byTomato = false)
            for (part in model.fish(base, s, rider, 94)) {
                val rotation = part.rotation()
                for (i in 0..7) {
                    fun edge(n: Int, size: Double) = (size * if ((i and n) == 0) .5 else -.5).toFloat()
                    val corner = rotation.transform(Vector3f(edge(1, part.width), edge(2, part.height), edge(4, part.depth)))
                    if (part.at.y + corner.y >= model.TOP) continue
                    (abs(part.at.x + corner.x) > .675) shouldBe true
                    (part.at.z + corner.z in 0.39..1.54) shouldBe true
                }
            }
        }
    }
})
