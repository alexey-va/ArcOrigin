package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.origin.scene.OriginScenePropContract
import ru.arc.origin.scene.OriginSceneVector
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginScribeMotionTest : StringSpec({
    val home = JobPoint(54.5, 70.0, -119.5)
    fun look(yaw: Double, pitch: Double = .0): JobPoint {
        val h = Math.toRadians(yaw)
        val v = Math.toRadians(pitch)
        return JobPoint(-sin(h) * cos(v), -sin(v), cos(h) * cos(v))
    }
    fun JobPart.point(x: Double, y: Double): JobPoint {
        val v = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), .0f))
        return at.offset(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
    }

    "all nine walkers alternate the planted boot and opposite hand without losing their gaze" {
        val direction = look(-23.0, 12.0)
        for (npc in Artisan.entries.map { it.id } + listOf(399, 402)) {
            val lifted = mutableSetOf<String>()
            for (i in 0..32) {
                val distance = .196 * PI * i / 16
                val feet = home.offset(dz = distance)
                val pose = scribeWalkingPose(feet, .0, direction, distance, 1.0)
                val parts = scribeActorFrame(npc, pose).associateBy { it.key }
                val face = parts.getValue("head").rotation().transform(Vector3f(0f, 0f, 1f))
                check(JobPoint(face.x.toDouble(), face.y.toDouble(), face.z.toDouble()).near(direction, 1e-5))
                val boots = listOf("right-boot", "left-boot").map { parts.getValue(it) }
                val soles = boots.map { it.at.y - it.height / 2 - feet.y }
                check(abs(soles.min()) < 1e-7 && soles.max() < .086)
                if (i == 16) check(soles[1] > .08)
                for (j in boots.indices) if (soles[j] > .01) lifted.add(boots[j].key)
                val arms = parts.getValue("right-hand").at.z - parts.getValue("left-hand").at.z
                check(arms * (boots.first().at.z - boots.last().at.z) <= 1e-10)
            }
            lifted shouldBe setOf("right-boot", "left-boot")
        }
        val stopped = scribeWalkingPose(home, .0, direction, 11.8, .0)
        scribeActorFrame(399, stopped) shouldBe scribeActorFrame(399, scribeWalkingPose(home, .0, direction, .0, .0))
    }

    "slowing down shortens a step without switching the lifted boot early" {
        fun sole(phase: Double, speed: Double): Double {
            val pose = scribeWalkingPose(home, .0, look(.0), phase * .196, speed)
            val boot = scribeActorFrame(349, pose).single { it.key == "right-boot" }
            return boot.at.y - boot.height / 2 - home.y
        }
        val full = sole(PI / 4, 1.0)
        check(full > .04)
        check(abs(sole(PI / 4, .5) - full / 2) < 1e-7)
        check(abs(sole(PI / 2 - .001, .5) - sole(PI / 2 + .001, .5)) < .0001)
    }

    "scene handoff turns across the yaw seam without a phantom step or a fist crossing the chest" {
        val from = scribeWalkingPose(home, 179.0, look(178.0), .0, .0, Material.MACE)
        val to = scribeWalkingPose(home.offset(dx = .4), -179.0, look(-178.0), .0, .0)
            .copy(stride = 4 * PI, strideWeight = null)
        blendScribePose(from, to, .0) shouldBe from
        blendScribePose(from, to, 1.0) shouldBe to
        for (i in 0..20) {
            val pose = blendScribePose(from, to, i / 20.0)
            val parts = scribeActorFrame(358, pose).associateBy { it.key }
            val gaze = parts.getValue("head").rotation().transform(Vector3f(0f, 0f, 1f))
            check(gaze.z < -.999f && abs(pose.step) < 1e-8)
            check(parts.getValue("right-hand").at.x - pose.feet.x > .31)
            check(abs(parts.getValue("right-boot").at.y - home.y - .231 / 2) < 1e-8)
            if (i == 10) check(abs(gaze.x) < 1e-6)
        }
        val start = scribeWalkingPose(home, .0, look(.0), .0, .0, Material.MACE)
        val end = scribeWalkingPose(home, 180.0, look(180.0), .0, .0, Material.MACE)
        val middle = blendScribePose(start, end, .5)
        check(middle.right!!.near(scribeWalkingPose(home, 90.0, look(90.0), .0, .0, Material.MACE).right!!, 1e-7))
    }

    "the saddle grips continue the last sewing frame and tongs remain between the fingers on turns" {
        for (yaw in listOf(-179.0, -90.0, .0, 68.5, 179.0)) {
            val direction = look(yaw)
            val scene = OriginSaddlerSequence(home, home.offset(direction.x, 1.0, direction.z), yaw)
            val last = scene.frame(scene.duration).pose
            val carry = scribeWalkingPose(home, yaw, direction, .85, 1.0, swing = .5, saddle = true)
            check(carry.right!!.near(last.right!!, 1e-6) && carry.left!!.near(last.left!!, 1e-6))
            scribeEquipment(carry) shouldBe emptyList()

            val tongs = scribeWalkingPose(home, yaw, direction, .85, 1.0, swing = .5, tongs = true)
            val actor = Location(null, home.x, home.y, home.z, yaw.toFloat(), 0f)
            // Handle centres 18 cm behind the pivot on the two spread jaws of draw-jaw-a/b.
            for (handle in listOf(OriginSceneVector(-.270, .951, .188), OriginSceneVector(-.310, .951, .244))) {
                val grip = OriginScenePropContract.actorAnchor(actor, handle)
                check(tongs.right!!.near(JobPoint(grip.x, grip.y, grip.z), .05))
            }
            tongs.left shouldBe null
        }
    }

    "the native stroke rotates around the actual grip and returns without replacing unchanged stacks" {
        MockBukkitTestRuntime.open().use {
            val mace = ItemStack(Material.MACE)
            val cup = ItemStack(Material.PAPER).also { s -> s.editMeta { it.displayName(Component.text("Кружка")) } }
            fun pose(t: Double, yaw: Double = .0) =
                scribeWalkingPose(home, yaw, look(yaw), .0, .0, mace.type, cup.type, t)
            val rest = scribeEquipment(pose(.0), mace, cup)
            rest.map { it.key } shouldBe listOf("held-right", "held-left")
            rest.last().ground shouldBe true
            rest.last().stack().itemMeta shouldBe cup.itemMeta
            rest shouldBe scribeEquipment(pose(1.0), mace.clone(), cup.clone(), 1.0)
            scribeEquipment(pose(.0), ItemStack(Material.AIR)) shouldBe emptyList()
            val other = cup.clone().also { s -> s.editMeta { it.displayName(Component.text("Тарелка")) } }
            check(rest.last().item != scribeEquipment(pose(.0), off = other).single().item)
            for (yaw in -180..180 step 45) for (i in 0..16) {
                val t = i / 16.0
                val frame = pose(t, yaw.toDouble())
                val items = scribeEquipment(frame, mace, cup, t)
                val tool = items.first()
                val arm = tool.width * .21875
                check(tool.fixed && tool.point(arm, -arm).near(frame.right!!, 1e-6))
                check(tool.item == rest.first().item)
                check(items.last() == scribeEquipment(pose(.0, yaw.toDouble()), off = cup).single())
                val tip = tool.point(-arm, arm)
                if (i == 4) check(tip.y > home.y + 1.74)
                if (i == 8) {
                    check(tip.y in home.y + .99..home.y + 1.07)
                    check((tip - home).dot(look(yaw.toDouble())) > .87)
                }
            }
            val empty = scribeWalkingPose(home, .0, look(.0), .0, .0, swing = .5)
            check(empty.right!!.z > home.z + .50 && scribeEquipment(empty).isEmpty())
        }
    }
})
