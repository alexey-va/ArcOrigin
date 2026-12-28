package ru.arc.origin

import org.bukkit.Material
import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Work direction is fixed while the coat twists. The elbow folds in front of the ribs on the way up. */
internal data class SmithStance(
    val heading: Double,
    val load: Double,
    val weight: Double,
    val mace: Quaterniond? = null,
    val advance: Double = .0,
) {
    private val forward = JobPoint(sin(heading), .0, cos(heading))
    private val outside = JobPoint(-cos(heading), .0, sin(heading))

    fun shoulder(socket: JobPoint, grip: JobPoint): JobPoint {
        val raised = socket.offset(forward.x * .044 * load, .067 * load, forward.z * .044 * load)
        val reach = grip - raised
        val length = sqrt(reach.dot(reach))
        // Let the shoulder blade follow the reach before the elbow locks.
        return raised - reach * (-weight * (length - .584).coerceIn(.0, .092) / length.coerceAtLeast(.001))
    }

    fun elbow(shoulder: JobPoint, grip: JobPoint, relaxed: JobPoint): JobPoint {
        val reach = grip - shoulder
        val length2 = reach.dot(reach).coerceAtLeast(.000001)
        // Open sideways as the fist rises. Keeping the elbow tucked at the top
        // puts the shaft in line with the forearm and makes the wrist look broken.
        val flare = load.coerceIn(.0, 1.0)
        val lateral = .22 + .41 * flare
        val pole = (forward * (reach.y * (.80 - .82 * flare)))
            .offset(outside.x * lateral, -reach.dot(forward) * (.99 - 1.18 * flare), outside.z * lateral)
        val bend = pole - reach * (pole.dot(reach) / length2)
        val radius = sqrt(maxOf(.0, .313 * .313 - length2 * .25))
        val joint = grip - reach * .5 - bend * (-radius / sqrt(bend.dot(bend).coerceAtLeast(.000001)))
        return relaxed - (relaxed - joint) * weight
    }

    // Transport the same transverse axis through sleeve, cuff and glove, including above the shoulder.
    fun width(axis: JobPoint): JobPoint {
        val reference = outside - forward * (.62 * load)
        val across = axis * axis.dot(reference) - reference
        return across * (1.0 / sqrt(across.dot(across).coerceAtLeast(.000001)))
    }
}

// The head travels outside the elbow. Conjugating the pitch leaves the entire tool,
// including its striking face, exactly on its authored axes at contact.
internal fun smithRotation(yaw: Double, pitch: Double, tilt: Double) =
    Quaterniond().rotationY(yaw).rotateZ(tilt).rotateX(pitch).rotateZ(-tilt)

internal class SmithHammer private constructor(private val grip: JobPoint, private val rotation: Quaterniond) {
    constructor(grip: JobPoint, yaw: Double, pitch: Double, tilt: Double) :
        this(grip, smithRotation(yaw, pitch, tilt))

    fun rakedHandle(rake: Double) = SmithHammer(grip, Quaterniond(rotation).rotateX(-rake))

    private val sum = atan2(rotation.x, rotation.w)
    private val difference = atan2(rotation.z, rotation.y)
    private val turn = 2 * atan2(hypot(rotation.y, rotation.z), hypot(rotation.w, rotation.x))

    fun box(key: String, mat: Material, y: Double, z: Double, w: Double, h: Double, d: Double): JobPart {
        val offset = rotation.transform(Vector3d(.0, y, z))
        return JobPart(key, grip.offset(offset.x, offset.y, offset.z), mat, w, h, d, turn,
            basePitch = sum + difference, pitch = sum - difference)
    }
}
