package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class PilloryDunkTest : StringSpec({
    val dunk = PilloryDunk
    val base = Location(null, .0, .0, .0)

    "the golden target matches the strike point in each orientation and recoils away from the throw" {
        for (yaw in listOf(-90f, 0f, 90f, 180f)) {
            val feet = Location(null, -27.0, 68.0, 1.0, yaw, 0f)
            val original = feet.clone()
            val plate = dunk.frame(feet, 0).single { it.glow != null }
            plate.material shouldBe Material.TARGET
            plate.width shouldBe 1.0
            plate.height shouldBe 1.0
            val front = feet.direction
            val face = plate.at.offset(front.x * plate.depth / 2, .0, front.z * plate.depth / 2)
            face.near(dunk.target(feet).jobPoint(), 1e-8) shouldBe true
            val hit = dunk.frame(feet, 2).single { it.key == plate.key }
            val recoil = plate.at - hit.at
            (recoil.x * front.x + recoil.z * front.z > .09) shouldBe true
            dunk.seat(feet, 20).jobPoint().near(
                feet.jobPoint().offset(.38 * front.x, .34, .38 * front.z), 1e-8,
            ) shouldBe true
            feet shouldBe original
        }
    }

    "release precedes the fall, spray starts at water contact and the rider resurfaces before reset" {
        val idle = dunk.frame(base, 0)
        val pan = idle.single { it.key == "seat" }
        val water = idle.filter { it.key.startsWith("water") }.maxOf { it.at.y + it.height / 2 }
        val lip = idle.filter { it.key.startsWith("rim") }.maxOf { it.at.y + it.height / 2 }
        val path = (0..dunk.DURATION).map { dunk.seat(base, it) }
        (abs(path.first().y - pan.at.y - pan.height / 2) < 1e-8) shouldBe true
        (dunk.frame(base, 6).single { it.key == "seat" }.pitch > .7) shouldBe true
        path[6].y shouldBe path.first().y
        (abs(path[dunk.SPLASH].y - water) < .02) shouldBe true
        (path[dunk.SPLASH - 1].y > water && path[dunk.SPLASH + 1].y < water) shouldBe true
        (path.count { it.y < .40 } >= 12) shouldBe true
        (path.minOf { it.y } + 1.02 > lip + .10) shouldBe true
        path.all { it.z in .0..0.5 && it.y in .30..2.01 } shouldBe true
        path.zipWithNext().all { (a, b) -> a.jobPoint().near(b.jobPoint(), .32) } shouldBe true
        path.last() shouldBe path.first()
    }

    "the seat rotates about the axle, clears the water and leaves the splash visible beside the face" {
        val idle = dunk.frame(base, 0).associateBy { it.key }
        val axle = idle.getValue("axle").at
        val reach = idle.getValue("seat").at.z - axle.z
        for (tick in 1 until dunk.DURATION) {
            val parts = dunk.frame(base, tick)
            parts.none { it.glow != null } shouldBe true
            (parts.count { it != idle[it.key] } <= 20) shouldBe true
            val tray = parts.single { it.key == "seat" }
            val center = JobPoint(.0, axle.y - reach * sin(tray.pitch), axle.z + reach * cos(tray.pitch))
            tray.at.near(center, 1e-8) shouldBe true
            val bottom = tray.at.y - (tray.height * cos(tray.pitch) + tray.depth * sin(tray.pitch)) / 2
            (bottom > 1.15) shouldBe true
            val rider = dunk.seat(base, tick)
            for (p in parts.filter { it.key.startsWith("spray") && abs(it.at.x) <= .28 && it.at.z >= rider.z }) {
                (p.at.y + (p.height + p.depth * sin(p.pitch)) / 2 < rider.y + 1.02) shouldBe true
            }
        }
    }
})
