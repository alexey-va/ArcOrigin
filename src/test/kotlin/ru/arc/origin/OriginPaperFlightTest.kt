package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.util.BoundingBox
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.random.Random

class OriginPaperFlightTest : StringSpec({
    val hand = JobPoint(-.37, 1.14, .36)
    val eye = JobPoint(.0, 1.62, .0)
    val street = BoundingBox(-80.0, -1.0, -80.0, 80.0, .0, 80.0)
    fun flight(seed: Int, angle: Double = .0) = OriginPaperFlight(hand, eye, .0, angle, Random(seed))
    fun charged(seed: Int, ticks: Int, angle: Double = .0) =
        OriginPaperFlight(hand, eye, .0, angle, Random(seed), paperLaunchPower(ticks))

    fun fly(plane: OriginPaperFlight, vararg blocks: BoundingBox): List<PaperPose> {
        val poses = mutableListOf(plane.pose)
        while (!plane.resting && plane.age < 160) {
            plane.advance { blocks.asList() } shouldBe true
            val bounds = plane.pose.bounds()
            check(blocks.none(bounds::overlaps)) { "penetrated an obstacle on tick ${plane.age}: ${plane.pose}" }
            poses += plane.pose
        }
        check(plane.resting) { "never settled: ${plane.pose}" }
        return poses
    }

    "each tick adds launch speed until full charge and a long hold keeps it" {
        paperLaunchPower(-1) shouldBe paperLaunchPower(0)
        for (ticks in 1..24) check(paperLaunchPower(ticks) > paperLaunchPower(ticks - 1))
        paperLaunchPower(18) shouldBe 1.0
        paperLaunchPower(Int.MAX_VALUE) shouldBe paperLaunchPower(24)
        fly(charged(40, 18), street) shouldBe fly(flight(40), street)
    }

    "a longer hold sends the same fold farther and higher while a crooked fold can still bank away" {
        val short = mutableListOf<Double>()
        val medium = mutableListOf<Double>()
        val full = mutableListOf<Double>()
        fun List<PaperPose>.range() = last().at.let { hypot(it.x, it.z) }
        for (seed in 0..127) {
            val tap = fly(charged(seed, 0), street)
            val half = fly(charged(seed, 12), street)
            val strong = fly(charged(seed, 24), street)
            short += tap.range()
            medium += half.range()
            full += strong.range()
            check(short.last() < medium.last() && medium.last() < full.last()) { "seed $seed" }
            check(tap[1].at.z < half[1].at.z && half[1].at.z < strong[1].at.z)
            check(strong.maxOf { it.at.y } > half.maxOf { it.at.y })
        }
        check(short.sorted()[64] in 4.0..6.0)
        check(medium.sorted()[64] in 12.0..16.0)
        check(full.sorted()[64] in 23.0..30.0)
        check(abs(fly(charged(40, 24), street).last().at.x) > 8)
    }

    "release starts at the hand and finds the sight line before a bad fold can pull it away" {
        var straight = 0
        var left = 0
        var right = 0
        for (seed in 0..127) {
            val track = fly(flight(seed), street)
            track.first().at shouldBe hand
            val launch = track[6].at
            check(abs(launch.x) < .5 && launch.z in 2.8..3.9)
            val landing = track.last()
            check(landing.bounds().minY in .003.. .005)
            landing.bank shouldBe .0
            landing.pitch shouldBe -atan(.2175)
            if (abs(landing.at.x) < 2 && landing.at.z > 13) straight++
            if (landing.at.x < -5 && track.minOf { it.bank } < -.45) left++
            if (landing.at.x > 5 && track.maxOf { it.bank } > .45) right++
            for ((a, b) in track.zipWithNext()) {
                check(abs(b.yaw - a.yaw) < .18 && abs(b.bank - a.bank) < .46)
                check(a.at.near(b.at, .72))
            }
        }
        check(straight >= 20 && left >= 3 && right >= 3) { "straight=$straight left=$left right=$right" }
    }

    "a steep pitch stalls, dives, skips once then comes to rest on the slab" {
        val slab = BoundingBox(-30.0, .0, -30.0, 30.0, .5, 30.0)
        val plane = flight(17, 1.27)
        val track = fly(plane, slab)
        val apex = track.indices.maxBy { track[it].at.y }
        check(track[apex].at.y > 4)
        check(track[apex].at.near(track[apex - 1].at, .30))
        check(track.drop(apex).minOf { it.pitch } < -.5)
        val contact = track.indexOfFirst { it.bounds().minY < .51 }
        check(contact > apex)
        check(track[contact + 2].bounds().minY > .56)
        check(track.last().bounds().minY in .503.. .505)
        val skid = track.last().at - track[contact].at
        check(hypot(skid.x, skid.z) in .1..1.0)
        plane.advance { error("a resting plane must not poll the world") } shouldBe true
    }

    "a thin pane, ceiling and wingtip contact never let the trajectory continue through a barrier" {
        val pane = BoundingBox(-8.0, .0, 3.0, 8.0, 10.0, 3.03)
        val beam = BoundingBox(-8.0, 2.4, -8.0, 8.0, 2.5, 8.0)
        for (seed in 0..15) for (ticks in listOf(18, 24)) {
            val wallTrack = fly(charged(seed, ticks), street, pane)
            check(wallTrack.maxOf { it.bounds().maxZ } in 2.96..3.0)
            check(wallTrack.last().at.z < wallTrack.maxOf { it.at.z })
            val ceilingTrack = fly(charged(seed, ticks, 1.35), street, beam)
            check(ceilingTrack.maxOf { it.bounds().maxY } <= 2.4)
        }
        val start = PaperPose(JobPoint(.0, 1.0, .0), .0, .0, .0)
        val turn = start.copy(at = start.at.offset(dz = .65), bank = .50)
        val corner = BoundingBox(.29, .75, .40, .31, .87, .43)
        check(PaperSweep(start, turn).contact(corner) != null)
    }

    "the previous loaded footprint remains usable when the next chunk is unknown" {
        val plane = flight(7)
        repeat(5) { plane.advance { listOf(street) } }
        val here = plane.pose.at
        plane.advance { null } shouldBe true
        plane.pose.at shouldBe here
        val track = fly(plane, street)
        check(track.all { it.at.z == here.z && it.at.x == here.x })
    }

    "a wing that would rotate into an unknown chunk cannot restart the landing every other tick" {
        for (seed in 0..127) {
            val plane = flight(seed)
            for (step in 1..90) {
                if (plane.resting) break
                plane.advance { if (it.maxZ > 8.0) null else listOf(street) } shouldBe true
                check(plane.pose.bounds().maxZ <= 8.0)
            }
            check(plane.resting) { "seed $seed still moving on the chunk edge at ${plane.pose}" }
        }
    }

    "a blocked rebound by a kerb settles once, even after a near vertical ceiling strike" {
        val wall = BoundingBox(-10.0, .0, 3.57, 10.0, 20.0, 3.67)
        val kerb = BoundingBox(-10.0, .0, 1.6658, 10.0, .5, 2.6658)
        val roof = BoundingBox(-10.0, 3.597, -10.0, 10.0, 3.697, 10.0)
        for (plane in listOf(flight(6, -.4407), flight(94, 1.5316))) {
            val poses = fly(plane, street, wall, kerb, roof)
            check(poses.size < 60 && poses.last().bounds().minY < .01)
        }
    }

    "closing a door across the current wings pushes the sheet back toward the thrower" {
        val plane = flight(6)
        repeat(8) { plane.advance { listOf(street) } }
        val depth = plane.pose.at.z
        val door = BoundingBox(-2.0, .0, depth - .48, 2.0, 4.0, depth + .48)
        check(plane.pose.bounds().overlaps(door))
        plane.advance { listOf(street, door) } shouldBe true
        check(plane.pose.bounds().maxZ <= door.minZ)
        val track = fly(plane, street, door)
        check(track.all { it.bounds().maxZ <= door.minZ })

        val trapped = flight(6)
        repeat(3) { trapped.advance { listOf(street) } }
        val solid = BoundingBox(-3.0, .0, -3.0, 3.0, 5.0, 4.0)
        trapped.advance { listOf(street, solid) } shouldBe false
    }
})
