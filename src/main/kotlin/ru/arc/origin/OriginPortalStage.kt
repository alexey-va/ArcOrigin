package ru.arc.origin

import org.bukkit.Material
import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Local +Z points out towards the plaza, +X towards the approaching viewer's right. */
internal class PortalStage(val feet: JobPoint, val heading: Double) {
    constructor(anchor: OriginPortalAnchor) :
        this(JobPoint(anchor.x, anchor.y, anchor.z), PI - Math.toRadians(anchor.yaw.toDouble()))

    private val c = cos(heading)
    private val s = sin(heading)

    fun point(x: Double, y: Double, z: Double) = feet.offset(c * x + s * z, y, c * z - s * x)
}

/** A single pivot and a single decomposition into JobPart's X-Y-X axes per rigid assembly. */
internal class PortalPartFrame(
    private val center: JobPoint, private val rotation: Quaterniond, private val size: Double,
) {
    private val sum = atan2(rotation.x, rotation.w)
    private val difference = atan2(rotation.z, rotation.y)
    private val yaw = 2 * atan2(hypot(rotation.y, rotation.z), hypot(rotation.w, rotation.x))

    fun point(x: Double, y: Double, z: Double): JobPoint {
        val v = rotation.transform(Vector3d(x * size, y * size, z * size))
        return center.offset(v.x, v.y, v.z)
    }

    fun box(key: String, material: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) =
        JobPart(key, point(x, y, z), material, w * size, h * size, d * size, yaw, worldLight = true,
            basePitch = sum + difference, pitch = sum - difference)
}

internal fun portalEase(tick: Int, start: Int, end: Int): Double {
    val progress = ((tick - start).toDouble() / (end - start)).coerceIn(.0, 1.0)
    return progress * progress * (3 - 2 * progress)
}
