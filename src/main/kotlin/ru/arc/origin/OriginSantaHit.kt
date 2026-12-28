package ru.arc.origin

import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.joml.Matrix4d
import org.joml.Quaterniond
import org.joml.Vector3d

/** Cubes in scripts/tools/arc_frost/santa.py (split model), grouped by their baked rotation. */
private class SantaCubes(vararg val boxes: BoundingBox, val inverse: Matrix4d = Matrix4d())

private fun leg(x: Double, z: Double, angle: Double) = SantaCubes(
    BoundingBox(x - 1.94, .0, z - 2.13, x + 1.94, 4.65, z + 2.28),
    BoundingBox(x - 1.92, 4.65, z - 2, x + 1.92, 8.45, z + 2),
    inverse = Matrix4d().rotateAround(Quaterniond().rotateY(Math.toRadians(-angle)), x, .0, z),
)

private fun arm(x: Double, angle: Double) = SantaCubes(
    BoundingBox(x - 1.98, 12.77, 6.04, x + 1.98, 20.08, 9.96),
    BoundingBox(x - 2.05, 11.26, 5.95, x + 2.05, 12.82, 10.05),
    BoundingBox(x - 1.79, 8.55, 6.21, x + 1.79, 11.26, 9.79),
    inverse = Matrix4d().rotateAround(Quaterniond().rotateX(Math.toRadians(-angle)), x, 18.42, 8.0),
)

private val santaCubes = mapOf(
    SantaPart.BASE to listOf(
        leg(5.926, 8.44, -3.0), leg(10.074, 7.72, 3.0),
        SantaCubes(BoundingBox(5.50, 8.43, 6.52, 10.50, 9.33, 9.48)),
    ),
    SantaPart.COAT to listOf(SantaCubes(
        BoundingBox(3.72, 8.42, 5.40, 12.28, 9.86, 10.69),
        BoundingBox(4.0, 9.86, 5.75, 12.0, 20.25, 10.25),
        BoundingBox(3.92, 11.87, 5.60, 12.08, 13.97, 10.40),
        BoundingBox(5.68, 19.77, 6.37, 10.32, 21.21, 9.78),
        BoundingBox(3.10, 17.45, 7.06, 4.54, 19.36, 8.94),
        BoundingBox(11.46, 17.45, 7.06, 12.90, 19.36, 8.94),
        // The sack and its strap move with the coat.
        BoundingBox(9.03, 10.56, 1.07, 15.12, 12.30, 5.85),
        BoundingBox(8.47, 11.84, .40, 15.88, 18.15, 5.96),
        BoundingBox(9.48, 18.15, 1.25, 15.52, 19.48, 5.83),
        BoundingBox(10.98, 19.48, 2.06, 14.69, 20.17, 5.52),
        BoundingBox(10.74, 20.17, 2.37, 15.01, 21.67, 5.26),
        BoundingBox(12.50, 19.81, 3.23, 13.73, 20.52, 9.67),
    )),
    SantaPart.HEAD to listOf(
        SantaCubes(
            BoundingBox(4.0, 20.25, 4.25, 12.0, 28.25, 12.25),
            BoundingBox(7.07, 23.07, 12.22, 8.93, 24.05, 12.91),
            BoundingBox(5.0, 19.17, 10.0, 11.0, 23.13, 12.54),
            BoundingBox(6.0, 17.76, 10.0, 10.0, 19.17, 12.21),
            BoundingBox(3.56, 26.84, 3.84, 12.44, 28.59, 12.66),
            BoundingBox(3.85, 28.59, 4.14, 11.94, 30.91, 12.22),
            BoundingBox(2.02, 30.29, 5.30, 10.02, 32.0, 11.64),
            BoundingBox(.20, 24.97, 7.54, 3.0, 27.69, 10.35),
        ),
        SantaCubes(
            BoundingBox(1.02, 26.84, 6.72, 3.99, 31.32, 10.93),
            inverse = Matrix4d().rotateAround(Quaterniond().rotateZ(Math.toRadians(23.0)), 2.68, 29.18, 8.9),
        ),
    ),
    SantaPart.RIGHT to listOf(arm(2.04, -5.0)),
    SantaPart.LEFT to listOf(arm(13.96, -16.0)),
)

/** Trace in each displayed part's model space. FIXED turns the item half a turn around Y. */
internal fun OriginSantaPose.hitDistance(actor: OriginPlazaProp, from: JobPoint, aim: JobPoint, reach: Double): Double? {
    if (!reach.isFinite() || reach <= .0 || !from.dot(from).isFinite() || aim.dot(aim) !in 1e-12..Double.MAX_VALUE) return null
    val pixels = 16.0 / actor.scale
    val scratch = Vector3d()
    var nearest: Double? = null
    for ((part, groups) in santaCubes) {
        val pose = transform(part, actor)
        val inverse = Quaterniond(pose.leftRotation).conjugate()
        val start = Vector3d(from.x - actor.x, from.y - actor.y, from.z - actor.z)
            .sub(pose.translation).rotate(inverse).mul(-pixels, pixels, -pixels).add(8.0, 8.0, 8.0)
        val ray = Vector3d(aim.x, aim.y, aim.z).rotate(inverse).mul(-1.0, 1.0, -1.0)
        for (group in groups) {
            val local = Vector.fromJOML(group.inverse.transformPosition(start, scratch))
            val direction = Vector.fromJOML(group.inverse.transformDirection(ray, scratch))
            for (box in group.boxes) {
                val limit = nearest ?: (reach * pixels)
                val hit = box.rayTrace(local, direction, limit) ?: continue
                val distance = local.distance(hit.hitPosition)
                if (distance <= limit) nearest = distance
            }
        }
    }
    return nearest?.div(pixels)
}
