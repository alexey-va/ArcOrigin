package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class PillorySpinTest : StringSpec({
    "the passenger makes one eased revolution and returns exactly to the starting pose" {
        val feet = Location(null, -27.0, 68.0, 1.0, -90f, 0f)
        val start = feet.clone()
        val seats = (0..PillorySpin.DURATION).map { PillorySpin.seat(feet, it) }
        val step = seats.zipWithNext { a, b -> (b.yaw - a.yaw + 360.0) % 360.0 }
        (abs(step.sum() - 360.0) < .001) shouldBe true
        (step.first() < 1 && step.last() < 1 && step.all { it > 0 && it < 15 }) shouldBe true
        (step.take(step.size / 2).zipWithNext().all { (a, b) -> a < b }) shouldBe true
        (step.drop(step.size / 2).zipWithNext().all { (a, b) -> a > b }) shouldBe true
        seats.first().jobPoint().near(JobPoint(-26.12, 69.15, 1.0), 1e-8) shouldBe true
        seats[seats.size / 2].jobPoint().near(JobPoint(-27.88, 69.15, 1.0), 1e-8) shouldBe true
        seats.last() shouldBe seats.first()
        PillorySpin.frame(feet, PillorySpin.DURATION) shouldBe PillorySpin.frame(feet, 0)
        feet shouldBe start
    }

    "the seat stays under its marker, the post stays fixed and the whole arm clears its neighbours" {
        val feet = Location(null, 4.5, 68.0, -3.0, 37f, 0f)
        val idle = PillorySpin.frame(feet, 0).associateBy { it.key }
        for (tick in 0..PillorySpin.DURATION) {
            val seat = PillorySpin.seat(feet, tick)
            val frame = PillorySpin.frame(feet, tick)
            frame.map { it.key } shouldBe idle.keys.toList()
            frame.single { it.key == "post" } shouldBe idle.getValue("post")
            (frame.count { it != idle[it.key] } <= 20) shouldBe true
            val plank = frame.single { it.key == "seat" }
            plank.at.offset(dy = plank.height / 2).near(seat.jobPoint(), 1e-8) shouldBe true
            (abs(plank.yaw + Math.toRadians(seat.yaw.toDouble())) < 1e-8) shouldBe true
            (abs(hypot(seat.x - feet.x, seat.z - feet.z) - .88) < 1e-8) shouldBe true
            frame.all { part ->
                // Project the axle into the part's own axes, including the tilted foot braces.
                val dx = part.at.x - feet.x
                val dz = part.at.z - feet.z
                val x = abs(dx * cos(part.yaw) - dz * sin(part.yaw)) + part.width / 2
                val z = abs(dx * sin(part.yaw) + dz * cos(part.yaw)) +
                    (part.depth * abs(cos(part.pitch)) + part.height * abs(sin(part.pitch))) / 2
                hypot(x, z) <= 1.65
            } shouldBe true
        }
    }

    "the red and gold pennant balances the arm below the seated player's eyes" {
        val feet = Location(null, .0, .0, .0)
        val frame = PillorySpin.frame(feet, 0)
        val seat = PillorySpin.seat(feet, 0)
        val stripes = frame.filter { it.key.startsWith("stripe") }
        stripes.map { it.material }.toSet() shouldBe setOf(Material.RED_WOOL, Material.YELLOW_WOOL)
        stripes.all { it.at.z < -seat.z } shouldBe true
        frame.filter { it.at.z >= seat.z }.all { it.at.y + it.height / 2 < seat.y + .75 } shouldBe true
    }
})
