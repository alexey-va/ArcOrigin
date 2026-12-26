package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.joml.Vector3f
import ru.arc.origin.scene.OriginScenePlan
import ru.arc.origin.scene.OriginScenePropContract
import ru.arc.origin.scene.OriginScenePropOrigin
import ru.arc.origin.scene.OriginSceneStep
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginSaddlerSequenceTest : StringSpec({
    val bench = JobPoint(54.5, 71.0, -120.5)
    val stations = listOf(
        OriginSaddlerSequence(JobPoint(54.6336, 70.0, -119.518), bench),
        // Citizens can stop short of the stand on the return from the rack.
        OriginSaddlerSequence(JobPoint(54.1479, 70.0, -119.5), bench),
        OriginSaddlerSequence(JobPoint(54.1479, 70.0, -119.5), bench, 172.25),
        OriginSaddlerSequence(JobPoint(-119.518, 70.0, -54.6336), JobPoint(-120.5, 71.0, -54.5)),
    )
    fun ArtisanFrame.part(name: String) = parts.single { it.key == name }
    fun JobPart.end(side: Double): JobPoint {
        val d = rotation().transform(Vector3f(0f, (height * side * .5).toFloat(), 0f))
        return at.offset(d.x.toDouble(), d.y.toDouble(), d.z.toDouble())
    }

    "every puncture reaches the hide and each pull runs from the previous hole to the moving tip" {
        for (station in stations) {
            val piercings = station.cues.filter { it.tick in 100..204 }
            piercings.size shouldBe 8
            station.frame(98).parts.none { it.key.startsWith("saddle-stitch") } shouldBe true
            for ((index, cue) in piercings.withIndex()) {
                val f = station.frame(cue.tick)
                val point = f.part("awl-point").end(-1.0)
                point.near(cue.at, 1e-6) shouldBe true
                (abs(point.y - f.part("saddle-seat").end(1.0).y) < 1e-6) shouldBe true
                val hand = if (index < 4) f.pose.right else f.pose.left
                hand!!.near(f.part("awl-handle").at, 1e-6) shouldBe true
                if (index == 3 || index == 7) continue
                val pulled = station.frame(cue.tick + 6)
                val thread = pulled.parts.single { it.key.startsWith("thread-") }
                thread.end(-1.0).near(point, 1e-6) shouldBe true
                thread.end(1.0).near(pulled.part("awl-point").end(-1.0), 1e-6) shouldBe true
                (thread.end(1.0).y > point.y + .070) shouldBe true
            }
            val transfer = station.frame(153)
            transfer.pose.right!!.near(transfer.part("awl-handle").at, .095) shouldBe true
            transfer.pose.left!!.near(transfer.part("awl-handle").at, .095) shouldBe true
            transfer.parts.none { it.key.startsWith("thread-") } shouldBe true
            val sewn = station.frame(OriginSaddlerSequence.STITCH_LINE_TICK)
            sewn.parts.count { it.key.startsWith("saddle-stitch") && abs(it.depth - .36) < 1e-6 } shouldBe 2
        }
    }

    "both hands stay continuous and the irons roll on the bench without penetrating it" {
        for (station in stations) {
            var previous = station.frame(0)
            previous.pose.feet shouldBe station.stand
            station.frame(-1) shouldBe previous
            for (tick in 1..station.duration) {
                val frame = station.frame(tick)
                check(frame.parts.map { it.key }.toSet().size == frame.parts.size)
                check(frame.pose.feet.near(previous.pose.feet, .033)) { "foot jump at $tick" }
                val right = checkNotNull(frame.pose.right)
                val left = checkNotNull(frame.pose.left)
                check(right.near(previous.pose.right!!, .108)) { "right grip jump at $tick" }
                check(left.near(previous.pose.left!!, .108)) { "left grip jump at $tick" }
                check(!left.near(right, .18)) { "palms collide at $tick" }
                if (tick in 80..228) {
                    val handle = frame.part("awl-handle").at
                    check(right.near(handle, .095) || left.near(handle, .095)) {
                        "dropped the awl at $tick"
                    }
                }
                for (p in frame.parts) {
                    val old = previous.parts.firstOrNull { it.key == p.key }
                    check(old == null || p.at.near(old.at, .110)) { "${p.key} jumped at $tick" }
                    if (!p.key.startsWith("saddle-")) continue
                    val low = p.at.y - (abs(cos(p.pitch)) * p.height + abs(sin(p.pitch)) * p.depth) / 2
                    check(low >= station.bench.y - 1e-6) { "${p.key} below the spruce planks at $tick" }
                    if (tick <= 344 && p.key.endsWith("-base")) check(abs(low - station.bench.y) < 1e-6)
                }
                previous = frame
            }
            station.frame(station.duration + 1) shouldBe previous
            previous.pose.feet shouldBe station.stand
        }
    }

    "the half block head clears the raised horn throughout the work and lift" {
        val scene = stations.first()
        for (tick in 0..scene.duration) {
            val frame = scene.frame(tick)
            val head = scribeActorFrame(369, frame.pose).single { it.key == "head" }
            val cap = frame.part("saddle-horn-cap")
            val v = cap.at - head.at
            val local = head.rotation().conjugate().transform(Vector3f(v.x.toFloat(), v.y.toFloat(), v.z.toFloat()))
            // Even the cap's circumscribed sphere clears the oriented face of the FIXED player head.
            val radius = .5 * kotlin.math.sqrt(cap.width * cap.width + cap.height * cap.height + cap.depth * cap.depth)
            check(maxOf(abs(local.x), abs(local.y), abs(local.z)) > .25 + radius) { "horn touches head at $tick" }
        }
    }

    "the finished saddle passes to the configured native carrier without moving or resizing a single part" {
        val folder = Files.createTempDirectory("saddler-handoff")
        val cycle = try {
            MockBukkitTestRuntime.open().use {
                val yard = OriginScenePlan.load(folder).scene("mount-yard")
                val board = yard.propSurfaces.getValue("saddler-bench")
                val top = board.pointFor(54, 70, -121)
                board.near.z shouldBe bench.z
                JobPoint(top.x, top.y, top.z) shouldBe bench
                yard.cycles.single { it.id == "saddler-work" }
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
        val carried = cycle.steps.filterIsInstance<OriginSceneStep.BlockDisplay>().filter { it.followActorId == 369 }
        carried.size shouldBe 19
        for (station in stations) {
            val end = station.frame(station.duration)
            val actor = Location(null, station.stand.x, station.stand.y, station.stand.z, end.pose.yaw.toFloat(), 0f)
            end.parts.count { it.key.startsWith("saddle-") } shouldBe carried.size
            for (step in carried) {
                val p = end.part(step.key)
                val at = OriginScenePropContract.actorAnchor(actor, step.followOffset)
                val yaw = OriginScenePropContract.actorRelativeRotationY(step.rotationYDegrees, actor.yaw)
                step.origin shouldBe OriginScenePropOrigin.BOTTOM_CENTER
                p.end(-1.0).near(JobPoint(at.x, at.y, at.z), 1e-6) shouldBe true
                p.material.name shouldBe step.material
                (abs(p.width - step.scale.x) + abs(p.height - step.scale.y) + abs(p.depth - step.scale.z) < 1e-6) shouldBe true
                (abs(sin(p.yaw - Math.toRadians(yaw.toDouble()))) < 1e-6) shouldBe true
            }
        }
    }
})
