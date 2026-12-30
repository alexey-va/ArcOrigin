package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs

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

    val edge = BoundingBox(-2.0, 69.0, -2.0, 1.0, 70.0, 2.0)
    fun path(y: Double, x: Double = 1.0) = BoundingBox(x, y - 1, -2.0, 20.0, y, 2.0)
    fun downhill(diameter: Double, at: JobPoint, push: Double, steps: List<BoundingBox>): List<SnowStep> {
        var base = at
        var fall: SnowFall? = null
        val frames = mutableListOf<SnowStep>()
        repeat(40) {
            val direction = fall?.velocity ?: JobPoint(push, .0, .0)
            val probe = roll(base, base.offset(dx = direction.x, dz = direction.z), diameter)
            probe.solid(edge)
            steps.forEach(probe::solid)
            val step = checkNotNull(probe.step(fall)) { "Stopped at $base with $fall" }
            frames += step
            base = step.base
            fall = step.fall
            if (fall == null) return frames
        }
        error("Still falling after 40 ticks from $at")
    }

    "an edge cannot support a stationary ball over a pit, but a push rolls its centre past the lip" {
        val probe = roll(start.copy(x = .9), start.copy(x = 1.1), 1.9)
        probe.solid(edge)
        probe.landing() shouldBe null
        val launch = checkNotNull(probe.step(null))
        check(launch.fall != null && launch.base.y < 70.0 && launch.base.y > 69.9)
        check(abs(launch.travel - .1) < .00001)
        check(launch.spin > .0)
        launch.yaw shouldBe Math.PI / 2
    }

    "even a tiny last push clears the back of the largest ball over slabs, blocks and high ledges" {
        for (height in listOf(69.5, 69.0, 66.0, 62.5)) {
            val frames = downhill(1.9, start.copy(x = .999), .002, listOf(path(height)))
            check(frames.first().fall != null && frames.size > 2)
            check(frames.zipWithNext().all { (a, b) -> b.base.y <= a.base.y && b.base.x > a.base.x })
            check(frames.drop(1).all { it.travel == .0 && it.spin > .0 })
            check(frames.first().travel in 0.00099..0.00101)
            frames.last().base.y shouldBe height
            frames.last().fall shouldBe null
            if (height <= 69.0) check(frames.last().base.x >= 1.95)
        }
    }

    "gravity accelerates, stops at the actual visible drift and never credits free flight as rolled snow" {
        val landingY = 65.375
        val frames = downhill(.7, start.copy(x = .9), .5,
            listOf(path(65.0), BoundingBox(1.0, 65.0, -2.0, 20.0, landingY, 2.0)))
        val speeds = frames.mapNotNull { it.fall?.velocity?.y }
        check(speeds.size >= 8 && speeds[1] < speeds[0] && speeds.all { it in -0.9..0.0 })
        check(frames.all { it.base.y >= landingY })
        frames.last().base.y shouldBe landingY
        frames.drop(1).sumOf { it.travel } shouldBe .0
    }

    "a flight follows a descending staircase and settles on the lower path" {
        val treads = (0..3).map { i ->
            val x = 1.0 + .5 * i
            val y = 69.5 - .5 * i
            BoundingBox(x, y - .5, -2.0, x + .5, y, 2.0)
        }
        val frames = downhill(1.6, start.copy(x = .91), .26, treads + path(68.0, 3.0))
        frames.last().base.y shouldBe 68.0
        frames.last().fall shouldBe null
        check(frames.zipWithNext().all { (a, b) -> a.base.y >= b.base.y })
        // The centre can still be over the lower path while the leading edge is climbing a slab.
        val climbing = roll(next.copy(y = 70.5), next.copy(x = .85, y = 70.5))
        climbing.solid(floor)
        climbing.solid(slab)
        val step = checkNotNull(climbing.step(null))
        step.base.y shouldBe 70.5
        step.fall shouldBe null
    }

    "the rear corner of a single bottom slab cannot turn into a wall after a diagonal descent" {
        for (origin in listOf(-20.0, .0)) for (sign in listOf(-1.0, 1.0)) {
            val corner = origin + sign
            val low = minOf(origin, corner)
            val tile = BoundingBox(low, 70.0, low, low + 1.0, 70.5, low + 1.0)
            val paving = BoundingBox(origin - 6, 69.0, origin - 6, origin + 6, 70.0, origin + 6)
            for (size in listOf(.73, .82303658, 1.0, 1.6)) for (stride in listOf(.13, .145, .16)) {
                var at = JobPoint(corner - sign * .05, 70.5, corner - sign * .05)
                var fall: SnowFall? = null
                var diameter = size
                for (tick in 0..15) {
                    val dx = fall?.velocity?.x ?: (sign * stride)
                    val probe = roll(at, at.offset(dx = dx, dz = dx), diameter)
                    probe.solid(paving)
                    probe.solid(tile)
                    val step = checkNotNull(probe.step(fall)) { "Stopped at $at with $fall" }
                    check(step.base.y <= at.y && step.base.y >= 70.0)
                    check((step.base.x - at.x) * sign > .0)
                    diameter = minOf(SNOW_ROLLED, diameter + step.travel * .06)
                    at = step.base
                    fall = step.fall
                    if (fall == null) break
                }
                at.y shouldBe 70.0
                fall shouldBe null
            }
        }
    }

    "crossing the seam between two slabs does not end a diagonal fall on the rear edge" {
        var at = JobPoint(.95, 70.5, .90)
        var fall: SnowFall? = null
        for (tick in 0..15) {
            val v = fall?.velocity ?: JobPoint(.10, .0, .20)
            val probe = roll(at, at.offset(dx = v.x, dz = v.z), 1.20)
            probe.solid(floor)
            for (z in 0..4) probe.solid(BoundingBox(.0, 70.0, z.toDouble(), 1.0, 70.5, z + 1.0))
            val step = checkNotNull(probe.step(fall))
            if (tick > 0) step.travel shouldBe .0
            at = step.base
            fall = step.fall
            if (fall == null) break
        }
        at.y shouldBe 70.0
        check(at.x > 1.59)
    }

    "a grazing push clears a long curb quickly without added speed or free growth" {
        for (x in listOf(.00001, .012, .04)) for (z in listOf(-.20, .20)) {
            var at = JobPoint(-x / 2, 70.5, .95)
            var fall: SnowFall? = null
            for (tick in 0..12) {
                val v = fall?.velocity ?: JobPoint(x, .0, z)
                val probe = roll(at, at.offset(dx = v.x, dz = v.z), 1.55)
                probe.solid(BoundingBox(-3.0, 69.0, -6.0, 3.0, 70.0, 6.0))
                for (i in -5..5) probe.solid(BoundingBox(-1.0, 70.0, i.toDouble(), .0, 70.5, i + 1.0))
                val step = checkNotNull(probe.step(fall))
                if (tick > 0) step.travel shouldBe .0
                if (tick == 0) {
                    val velocity = checkNotNull(step.fall).velocity
                    check(abs(velocity.x * velocity.x + velocity.z * velocity.z - x * x - z * z) < .000001)
                    check(velocity.z * z > .0)
                }
                at = step.base
                fall = step.fall
                if (fall == null) break
            }
            at.y shouldBe 70.0
            check(at.x > .7 && abs(at.z - .95) < 2.0)
        }
    }

    "the next drift can catch the front before the centre touches the lower path" {
        for (size in listOf(.70, .95, 1.1, 1.6)) for (layers in 1..4) {
            val drift = BoundingBox(2.0, 69.5, -2.0, 5.0, 69.5 + layers / 8.0, 2.0)
            val frames = downhill(size, start.copy(x = .95), .20, listOf(path(69.5), drift))
            val at = frames.last().base
            check(at.y in 69.5..drift.maxY && at.x > 1.0)
            frames.drop(1).sumOf { it.travel } shouldBe .0
            val nextPush = roll(at, at.offset(dx = .20), size).apply {
                solid(edge)
                solid(path(69.5))
                solid(drift)
            }
            val step = checkNotNull(nextPush.step(null))
            check(step.travel > .0 && step.base.x > at.x)
            step.fall shouldBe null
        }
    }

    "a rolling ball brakes against a wall at the end of a one-block gap and then lands in it" {
        val wall = BoundingBox(2.0, 70.0, -2.0, 3.0, 71.0, 2.0)
        val lower = path(69.0)
        val curb = BoundingBox(2.0, 69.0, -2.0, 3.0, 70.0, 2.0)
        fun advance(at: JobPoint, size: Double, fall: SnowFall?): SnowStep? {
            val impulse = fall?.velocity?.x ?: .30
            return roll(at, at.offset(dx = impulse), size).apply {
                solid(edge)
                solid(lower)
                solid(curb)
                solid(wall)
            }.step(fall)
        }

        val above = start.copy(x = .95)
        // The controller reserves the entire push for growth, then adds only the distance on the path.
        val launch = checkNotNull(advance(above, .982 + .30 * .06, null))
        val diameter = .982 + launch.travel * .06
        check(abs(diameter - .985) < .000001)
        launch.base.x shouldBe 1.25
        val brake = checkNotNull(advance(launch.base, diameter, checkNotNull(launch.fall)))
        check(brake.base.x >= 1.0 + diameter / 2 && brake.base.x <= 2.0 - diameter / 2 + .00001)
        check(brake.base.x > launch.base.x && brake.base.y < launch.base.y)
        brake.fall?.velocity?.x shouldBe .0
        brake.travel shouldBe .0
        var current = brake
        repeat(8) {
            val airborne = current.fall ?: return@repeat
            val nextFrame = checkNotNull(advance(current.base, diameter, airborne))
            nextFrame.base.x shouldBe brake.base.x
            check(nextFrame.base.y < current.base.y)
            nextFrame.yaw shouldBe null
            nextFrame.travel shouldBe .0
            current = nextFrame
        }
        current.base.y shouldBe 69.0
        current.fall shouldBe null

        // The leading edge does not touch the wall yet, but a larger ball cannot clear its rear.
        advance(above, 1.04, null) shouldBe null
    }

    "a narrow gap is rejected before take-off in either direction and a fitting ball can still pass" {
        val west = BoundingBox(.0, 70.0, -2.0, 1.0, 71.0, 2.0)
        val east = BoundingBox(2.0, 69.0, -2.0, 4.0, 70.0, 2.0)
        val at = start.copy(x = 2.05)
        fun across(diameter: Double) = roll(at, at.offset(dx = -.3), diameter).apply {
            solid(east)
            solid(west)
            solid(path(69.0))
        }.step(null)
        across(1.05) shouldBe null
        check(checkNotNull(across(.99)).fall != null)
    }

    "water, fence rails and walls cannot become platforms, and a wall in flight only cancels lateral drift" {
        val at = start.copy(x = .9)
        fun ledge() = roll(at, at.offset(dx = .25), .7).apply { solid(edge) }
        ledge().apply { obstacle(BoundingBox(1.0, 69.0, .0, 2.0, 70.0, 1.0)) }.step(null) shouldBe null
        ledge().apply { solid(BoundingBox(1.0, 69.0, .25, 2.0, 70.5, .75)) }.step(null) shouldBe null
        ledge().apply { solid(BoundingBox(1.0, 70.0, .0, 2.0, 71.0, 1.0)) }.step(null) shouldBe null

        val air = JobPoint(1.61, 69.6, .5)
        val probe = roll(air, air.offset(dx = .24), .7)
        probe.solid(BoundingBox(2.1, 69.0, .0, 3.1, 70.0, 1.0))
        val stopped = checkNotNull(probe.step(SnowFall(JobPoint(.24, -.30, .0))))
        check(abs(stopped.base.x - 1.75) < .00002)
        check(stopped.base.y < air.y)
        stopped.yaw shouldBe Math.PI / 2
        stopped.travel shouldBe .0
        stopped.fall?.velocity?.x shouldBe .0
    }

    "a fast vertical fall settles on a half slab without tunnelling through it or changing direction" {
        val high = start.copy(y = 71.18)
        val probe = roll(high, high, .7)
        probe.solid(BoundingBox(.0, 70.0, .0, 1.0, 70.5, 1.0))
        val step = checkNotNull(probe.step(SnowFall(JobPoint(.0, -.88, .0))))
        step.base shouldBe high.copy(y = 70.5)
        step.fall shouldBe null
        step.travel shouldBe .0
        step.yaw shouldBe null
    }

    "each stacked ball gets its own clearance, with a support requirement only at the ground" {
        val upper = fits(start.offset(dy = 1.4), .75, .75)
        upper.clear() shouldBe true
        upper.landing() shouldBe null
        upper.solid(BoundingBox(.88, 71.5, .0, 1.88, 72.5, 1.0))
        upper.clear() shouldBe false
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

    "an unloaded or unsent neighbouring chunk aborts the whole step before the first block read" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>()
            val player = mockk<Player>()
            every { world.uid } returns UUID.randomUUID()
            every { world.minHeight } returns -64
            every { world.maxHeight } returns 320
            every { player.world } returns world
            every { player.isChunkSent(any<Long>()) } returns true
            every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { firstArg<Int>() == 0 }
            val ground = OriginSnowGround(world)
            val at = start.copy(x = 15.55)
            val push = JobPoint(.25, .0, .0)
            ground.step(player, at, push, .7, null) shouldBe null
            every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
            every { player.isChunkSent(any<Long>()) } returns false
            ground.step(player, at, null, .7, SnowFall(push)) shouldBe null
            verify(exactly = 0) { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) }
        }
    }
})
