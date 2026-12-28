package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import org.bukkit.Material
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2

class OriginSmithArmTest : StringSpec({
    fun JobPart.axis(x: Float, y: Float, z: Float) = rotation().transform(Vector3f(x, y, z))
    fun checkArm(id: Int, pose: ScribePose, shaft: Vector3f, crest: Boolean) {
        val parts = scribeActorFrame(id, pose).associateBy { it.key }
        val upper = parts.getValue("right-sleeve")
        val forearm = parts.getValue("right-forearm")
        val fist = parts.getValue("right-hand")
        val fore = forearm.axis(.0f, -1f, .0f)
        // The centre of the glove grasps the shaft. Its local Z follows the wrist,
        // even while the elbow bends and the head rolls outside the shoulder.
        check(fist.at.near(pose.right!!, 1e-6))
        check(fist.axis(.0f, .0f, 1f).dot(fore) > .9999f)
        if (crest) {
            check(abs(upper.axis(.0f, 1f, .0f).dot(fore)) < .60f)
            check(abs(shaft.normalize().dot(fore)) < .75f)
            check(abs(upper.height / 1.345 - .313) < .001)
            check(abs(forearm.height / .99 - .313) < .001)
        }
    }

    "the glove follows the forearm through every authored hammer blow" {
        for ((id, feet, anvil) in listOf(
            Triple(349, JobPoint(76.5, 70.0, 70.5), JobPoint(76.5, 71.0, 71.5)),
            Triple(358, JobPoint(76.6215, 70.0, 79.2315), JobPoint(75.5, 71.0, 80.5)),
        )) for (variant in 0..2) {
            val scene = smithSequence(feet, anvil, variant)
            for (cue in scene.cues.take(if (variant == 1) 3 else scene.cues.size)) {
                val arc = (cue.tick - 8..cue.tick step 2).map(scene::frame)
                val peak = arc.maxBy { it.pose.right!!.y }
                for (frame in arc) {
                    val shaft = frame.parts.single { it.key == if (variant == 0) "shaft" else "handle" }
                    checkArm(id, frame.pose, shaft.axis(.0f, .0f, 1f), frame === peak)
                }
            }
        }
    }

    "a mace winds up in three visible frames with a bent elbow and planted feet" {
        for (id in listOf(349, 358)) {
            val feet = JobPoint(if (id == 349) 76.5 else 75.5, 70.0, 70.5)
            val aim = if (id == 349) JobPoint(76.545, 71.13, 71.34) else JobPoint(76.4, 71.115, 71.99)
            val delta = aim - feet
            val yaw = -Math.toDegrees(atan2(delta.x, delta.z))
            val poses = (0..6).map { scribeWalkingPose(feet, yaw, delta, .0, .0, Material.MACE,
                swing = it / 12.0, strikeAt = aim) }
            val boot = scribeActorFrame(id, poses.first()).single { it.key == "right-boot" }.at
            for (i in 1..6) {
                val pose = poses[i]
                val rotation = checkNotNull(pose.smith?.mace)
                val shaft = rotation.transform(org.joml.Vector3d(1.0, 1.0, .0))
                checkArm(id, pose, Vector3f(shaft), i == 3)
                check(scribeActorFrame(id, pose).single { it.key == "right-boot" }.at.near(boot, 1e-6))
                if (i <= 3) {
                    val previous = poses[i - 1].right!!
                    check(pose.right!!.y > previous.y && pose.right.near(previous, .45))
                }
            }
        }
    }
})
