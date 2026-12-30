package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.util.BoundingBox

class OriginSnowGroundTest : FreeSpec({
    val floor = BoundingBox(-2.0, 69.0, -2.0, 3.0, 70.0, 3.0)
    val start = JobPoint(.55, 70.0, .5)
    val next = start.offset(dx = .20)
    val slab = BoundingBox(1.0, 70.0, 0.0, 2.0, 70.5, 1.0)
    fun roll(from: JobPoint = start, to: JobPoint = next, diameter: Double = .65) =
        SnowGroundProbe(from, to, diameter, diameter, rolling = true)
    fun fits(at: JobPoint, diameter: Double, height: Double) =
        SnowGroundProbe(at, at, diameter, height, rolling = false)

    "all eight snow depths support the ball at the visible top of the picked drift" {
        for (layers in 1..8) {
            val base = JobPoint(-.5, 70.0 + layers / 8.0, .5)
            val probe = fits(base, .65, .65)
            probe.solid(floor)
            probe.snow(-1, 70, 0, layers)
            probe.landing() shouldBe base
        }
    }

    "the leading edge climbs snow and slabs, then drops to the path when the rear clears" {
        val snow = roll()
        snow.solid(floor)
        snow.snow(1, 70, 0, 2)
        snow.landing() shouldBe next.copy(y = 70.25)
        val up = roll()
        up.solid(floor)
        up.solid(slab)
        val elevated = next.copy(y = 70.5)
        up.landing() shouldBe elevated
        val down = roll(elevated, start)
        down.solid(slab)
        down.solid(BoundingBox(-1.0, 69.0, .0, 1.0, 69.9375, 1.0))
        down.landing() shouldBe start.copy(y = 69.9375)
    }

    "a wall, a thin pane, water and a low ceiling during ascent stop the step" {
        for (wall in listOf(
            BoundingBox(1.0, 70.0, .0, 2.0, 71.0, 1.0),
            BoundingBox(1.0, 70.0, .0, 1.05, 72.0, 1.0),
        )) {
            val probe = roll()
            probe.solid(floor)
            probe.solid(wall)
            probe.landing() shouldBe null
        }
        val water = roll()
        water.solid(floor)
        water.obstacle(BoundingBox(1.0, 69.0, .0, 2.0, 70.0, 1.0))
        water.landing() shouldBe null
        val roof = roll()
        roof.solid(floor)
        roof.solid(slab)
        roof.solid(BoundingBox(.0, 71.0, .0, 1.0, 72.0, 1.0))
        roof.landing() shouldBe null
    }

    "an edge under the back of a large ball cannot bridge a pit or a full block drop" {
        val edge = BoundingBox(-2.0, 69.0, -2.0, 1.0, 70.0, 2.0)
        val probe = roll(start.copy(x = .9), start.copy(x = 1.1), 1.9)
        probe.solid(edge)
        probe.landing() shouldBe null
        probe.solid(BoundingBox(1.0, 68.0, -2.0, 3.0, 69.0, 2.0))
        probe.landing() shouldBe null
    }

    "assembly requires the exact base and clearance across the full width up through the hat" {
        val awning = BoundingBox(1.3, 73.875, .0, 2.0, 74.0, 1.0)
        fun room(diameter: Double, height: Double, at: JobPoint = start) = fits(at, diameter, height).apply {
            solid(floor)
            solid(awning)
        }.landing()
        room(.65, .65) shouldBe start
        room(1.9, 3.875) shouldBe start
        room(1.9, 4.0) shouldBe null
        room(1.9, 1.9, start.copy(y = 70.125)) shouldBe null
    }

    "the loaded and sent guard spans a negative chunk boundary before the centre crosses it" {
        val from = start.copy(x = -15.55)
        val blocks = roll(from, from.offset(dx = -.25)).blocks
        blocks.minX shouldBe -17.0
        blocks.maxX shouldBe -15.0
        blocks.minY shouldBe 68.0
        blocks.maxY shouldBe 72.0
    }
})
