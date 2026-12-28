package ru.arc.origin

import org.bukkit.Material
import org.joml.Quaterniond
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** One-handed cuts. The wrist and iron sword use the same pivot as Bran's walking equipment. */
internal class OriginBranSequence(
    private val stand: JobPoint,
    private val dummy: JobPoint,
    contacts: Map<Int, JobPoint>,
    val duration: Int,
) {
    private data class Key(val tick: Int, val pose: ScribePose, val sword: Quaterniond)
    private val heading = atan2(dummy.x - stand.x, dummy.z - stand.z)
    private val forward = JobPoint(sin(heading), .0, cos(heading))
    private val right = JobPoint(-forward.z, .0, forward.x)
    private val reach = hypot(dummy.x - stand.x, dummy.z - stand.z)
    // The route may stop short by its arrival margin. Plant the lead foot once, not once per cut.
    // Step inside the granite post south of the dummy when approaching from the side.
    private val base = stand - forward * (1.39 - reach).coerceIn(-.24, .24) -
        right * (stand.z - dummy.z + .08).coerceIn(.0, .17)
    private fun local(x: Double, y: Double, z: Double) = base.offset(right.x * x + forward.x * z, y,
        right.z * x + forward.z * z)

    private fun carry(tick: Int): Key {
        val pose = scribeWalkingPose(stand, -Math.toDegrees(heading), dummy - stand.offset(dy = 1.65),
            .0, .0, Material.IRON_SWORD)
        return Key(tick, pose, Quaterniond().rotationY(heading).rotateX(.058).rotateY(-PI / 2 - .27))
    }

    private fun pose(grip: JobPoint, twist: Double, lean: Double, crouch: Double, hand: JobPoint) =
        ScribePose(base, -Math.toDegrees(heading + twist), dummy, grip, hand, lean, crouch,
            stride = PI / 2, strideWeight = .74)

    // The blade runs along (+X,+Y) in the FIXED model. Keep the two faces broadside to the cut.
    private fun edge(yaw: Double, elevation: Double): Quaterniond =
        Quaterniond().rotationY(yaw).rotateX(-elevation).rotateY(-PI / 2).rotateZ(-PI / 4)

    private fun guard(tick: Int) = Key(tick,
        pose(local(.415, 1.105, .418), -.10, .032, .046, local(-.29, 1.215, .315)),
        edge(heading - .08, 1.04))

    private fun chamber(tick: Int, cut: Int): Key {
        val (grip, yaw, elevation) = when (cut) {
            0 -> Triple(local(.565, 1.847, .038), -.78, 1.69)
            1 -> Triple(local(.052, 1.606, .574), 1.10, .94)
            2 -> Triple(local(.642, 1.756, .040), -1.17, 1.96)
            else -> Triple(local(.496, 1.908, .228), -.25, 2.03)
        }
        val twist = when (cut) {
            1 -> .46
            3 -> -.29
            else -> -.48
        }
        return Key(tick, pose(grip, twist, -.099, .032, local(-.325, 1.18, .32)), edge(heading + yaw, elevation))
    }

    private fun contact(tick: Int, point: JobPoint): Key {
        // Solve back from the centre of the last opaque pixel, not from the edge of the item quad.
        val aim = point - local(.487, 1.305, .205)
        val grip = point - aim * (SIZE * 11.0 / 16 * sqrt(2.0 / aim.dot(aim)))
        val sword = edge(atan2(aim.x, aim.z), atan2(aim.y, hypot(aim.x, aim.z)))
        return Key(tick, pose(grip, .24, .177, .138, local(-.408, 1.024, .077)), sword)
    }

    private fun follow(tick: Int, cut: Int): Key {
        val outside = cut == 1
        val grip = when (cut) {
            1 -> local(.431, .931, .271)
            2 -> local(.338, 1.048, .534)
            else -> local(.146, .935, .450)
        }
        return Key(tick, pose(grip, if (outside) -.14 else .44, .145, .121, local(-.375, 1.093, .146)),
            edge(heading + if (outside) .38 else .82, if (cut == 2) -.30 else -.70))
    }

    private val keys = buildList {
        add(carry(0))
        var previous = 0
        for ((ordinal, strike) in contacts.entries.withIndex()) {
            val (tick, point) = strike
            if (tick - previous >= 20) {
                add(guard(previous + 8))
                if (tick - previous > 22) add(guard(tick - 12))
            }
            val cut = ordinal % 4
            val load = chamber(tick - 4, cut)
            val hit = contact(tick, point)
            add(load)
            // Lead with the shoulder. The edge catches up in the final two ticks of the cut.
            val drive = blendScribePose(load.pose, hit.pose, .54)
            val hand = checkNotNull(drive.right).offset(forward.x * .136 + right.x * .063,
                .079, forward.z * .136 + right.z * .063)
            add(Key(tick - 2, drive.copy(right = hand), Quaterniond(load.sword).slerp(hit.sword, .38)))
            add(hit)
            add(follow(tick + 4, cut))
            previous = tick
        }
        add(guard(previous + 10))
        add(carry(duration))
    }

    fun frame(tick: Int): ArtisanFrame {
        val index = keys.binarySearchBy(tick) { it.tick }
        val key = if (index >= 0) keys[index] else {
            val start = keys[-index - 2]
            val end = keys[-index - 1]
            val t = (tick - start.tick).toDouble() / (end.tick - start.tick)
            Key(tick, blendScribePose(start.pose, end.pose, t),
                Quaterniond(start.sword).slerp(end.sword, t * t * (3 - 2 * t)))
        }
        val item = scribeHandheld("held-right", checkNotNull(key.pose.right), Material.IRON_SWORD, key.sword, SIZE)
        return ArtisanFrame(key.pose, listOf(item))
    }

    companion object { const val SIZE = .90 }
}
