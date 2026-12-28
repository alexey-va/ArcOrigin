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
    private val base = stand - forward * (1.24 - reach).coerceIn(-.24, .12) -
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
        pose(local(.32, 1.105, .405), -.10, .032, .046, local(-.29, 1.215, .315)),
        edge(heading - .12, .91))

    private fun chamber(tick: Int, cut: Int): Key {
        val (grip, yaw, elevation) = when (cut) {
            0 -> Triple(local(.418, 1.535, .165), -.82, .99)
            1 -> Triple(local(.036, 1.255, .475), 1.02, .38)
            2 -> Triple(local(.27, .981, .35), -.59, -.21)
            else -> Triple(local(.47, 1.665, .435), -.27, 1.83)
        }
        val twist = when (cut) {
            1 -> .25
            3 -> -.04
            else -> -.29
        }
        return Key(tick, pose(grip, twist, -.058, .078, local(-.325, 1.125, .247)), edge(heading + yaw, elevation))
    }

    private fun contact(tick: Int, point: JobPoint): Key {
        // Solve back from the centre of the last opaque pixel, not from the edge of the item quad.
        val aim = point - local(.404, 1.305, .205)
        val grip = point - aim * (SIZE * 11.0 / 16 * sqrt(2.0 / aim.dot(aim)))
        val sword = edge(atan2(aim.x, aim.z), atan2(aim.y, hypot(aim.x, aim.z)))
        return Key(tick, pose(grip, .22, .155, .113, local(-.408, 1.024, .077)), sword)
    }

    private fun follow(tick: Int, cut: Int): Key {
        val outside = cut == 1
        val grip = when (cut) {
            1 -> local(.29, .995, .46)
            2 -> local(.168, 1.43, .61)
            else -> local(.115, .995, .434)
        }
        return Key(tick, pose(grip, if (outside) -.08 else .33, .12, .117, local(-.375, 1.093, .146)),
            edge(heading + if (outside) -.295 else .68, if (cut == 2) .45 else -.57))
    }

    private val keys = buildList {
        add(carry(0))
        var previous = 0
        for ((ordinal, hit) in contacts.entries.withIndex()) {
            val (tick, point) = hit
            if (tick - previous >= 20) {
                add(guard(previous + 8))
                if (tick - previous > 22) add(guard(tick - 12))
            }
            val cut = ordinal % 4
            add(chamber(tick - 4, cut))
            add(contact(tick, point))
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

    private companion object { const val SIZE = .59 }
}
