package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun smooth(t: Double) = t.coerceIn(.0, 1.0).let { it * it * (3 - 2 * it) }

private class Stroke(phase: Double) {
    private val down = smooth(4 * phase - 1)
    val lift = smooth(4 * phase) - down
    val contact = down - smooth(2 * phase - 1)
}

// Local X is the actor's left. This is the same frame as the native scene's actorAnchor.
private fun JobPoint.local(yaw: Double, x: Double, y: Double, z: Double): JobPoint {
    val angle = Math.toRadians(yaw)
    val c = cos(angle)
    val s = sin(angle)
    return offset(x * c - z * s, y, x * s + z * c)
}

private fun JobPoint.towards(end: JobPoint, t: Double) = this - (this - end) * t

/** Rotate both grips about the same feet as the coat, including an item held during a greeting. */
internal fun ScribePose.turnedBy(degrees: Double): ScribePose {
    if (degrees == .0) return this
    fun turn(point: JobPoint): JobPoint {
        val offset = point - feet
        return feet.local(degrees, offset.x, offset.y, offset.z)
    }
    return copy(yaw = yaw + degrees, look = turn(look), right = right?.let(::turn), left = left?.let(::turn))
}

// Match the neck in scribeActorFrame so that bobbing and leaning never steer the gaze.
private fun ScribePose.eye() = feet.local(yaw, .0, hipHeight + .720 * cos(lean) + .195, .720 * sin(lean))

/** Distance is cumulative horizontal travel in blocks. The native swing reaches contact at phase .5. */
internal fun scribeWalkingPose(
    feet: JobPoint, yaw: Double, direction: JobPoint, distance: Double, moving: Double,
    main: Material? = null, off: Material? = null, swing: Double = .0,
    saddle: Boolean = false, tongs: Boolean = false,
): ScribePose {
    val speed = moving.coerceIn(.0, 1.0)
    // At mid-stance the planted boot travels back one block per block of forward motion.
    val phase = if (speed == .0) .0 else distance / .196
    val stroke = Stroke(if (saddle || tongs) .0 else swing)
    val lean = .032 * speed + .084 * stroke.contact - .038 * stroke.lift
    val body = ScribePose(feet, yaw, direction, lean = lean, stride = phase, strideWeight = speed)
    val step = body.step
    val eye = body.eye()
    fun hand(right: Boolean, material: Material?): JobPoint? {
        val side = if (right) -1 else 1
        // The saddle and tongs already exist as multipart props. Keep the final two-handed
        // grip of OriginSaddlerSequence, or grasp the handles just behind the forge hinge.
        if (saddle) return feet.local(yaw, side * .382, 1.205, .600)
        if (tongs && right) return feet.local(yaw, -.302, .951, .207)
        val carry = if (material == null || material == Material.AIR) null
            else feet.local(yaw, side * .342, 1.018 + .022 * abs(step), .316 + side * .055 * step)
        if (!right || stroke.lift + stroke.contact == .0) return carry
        val rest = carry ?: scribeRestHand(body, true)
        val raised = feet.local(yaw, -.386, 1.445, .322)
        val hit = feet.local(yaw, -.217, 1.148, .564)
        return rest - (rest - raised) * stroke.lift - (rest - hit) * stroke.contact
    }
    return body.copy(look = eye.offset(direction.x, direction.y, direction.z),
        right = hand(true, main), left = hand(false, off))
}

/** Turn the grips with the torso before blending. A half-turn must not pull either fist through the coat. */
internal fun blendScribePose(from: ScribePose, to: ScribePose, progress: Double): ScribePose {
    if (progress <= .0) return from
    if (progress >= 1.0) return to
    val t = smooth(progress)
    val yaw = from.yaw + Math.IEEEremainder(to.yaw - from.yaw, 360.0) * t
    val feet = from.feet.towards(to.feet, t)
    fun mix(a: Double, b: Double) = a + (b - a) * t
    // Authored scenes can end at 2π or 4π. Blend displacement rather than replaying those steps.
    val step = mix(from.step, to.step)
    val lift = mix(from.lift, to.lift)
    val body = ScribePose(feet, yaw, from.look, lean = mix(from.lean, to.lean),
        crouch = mix(from.crouch, to.crouch), stride = atan2(step, lift), strideWeight = hypot(step, lift))
    fun turn(origin: JobPoint, v: JobPoint, pose: ScribePose) = origin.local(yaw - pose.yaw, v.x, v.y, v.z)
    val eye = body.eye()
    val gaze = turn(eye, from.look - from.eye(), from).towards(turn(eye, to.look - to.eye(), to), t)
    fun grip(first: JobPoint?, last: JobPoint?, right: Boolean): JobPoint? {
        if (first == null && last == null) return null
        val start = turn(feet, (first ?: scribeRestHand(from, right)) - from.feet, from)
        val end = turn(feet, (last ?: scribeRestHand(to, right)) - to.feet, to)
        return start.towards(end, t)
    }
    return body.copy(look = gaze, right = grip(from.right, to.right, true), left = grip(from.left, to.left, false))
}

// Equipment is already a snapshot. Value equality keeps a moving display from re-sending the same item.
private data class HeldStack(val stack: ItemStack) : () -> ItemStack {
    override fun invoke() = stack
}

internal fun scribeEquipment(
    pose: ScribePose, main: ItemStack? = null, off: ItemStack? = null, swing: Double = .0,
): List<JobPart> {
    if (main == null && off == null) return emptyList()
    val parts = ArrayList<JobPart>(2)
    fun show(stack: ItemStack?, right: Boolean) {
        if (stack == null || stack.type.isAir || stack.amount <= 0) return
        val key = if (right) "held-right" else "held-left"
        val grip = (if (right) pose.right else pose.left) ?: scribeRestHand(pose, right)
        val yaw = -Math.toRadians(pose.yaw)
        val tool = when (stack.type) {
            Material.MACE, Material.IRON_PICKAXE, Material.IRON_AXE, Material.IRON_SWORD,
            Material.TRIDENT, Material.SHEARS, Material.WOODEN_SHOVEL -> true
            else -> false
        }
        val item = HeldStack(stack)
        if (!tool) {
            // Dining vessels use their authored GROUND model and a uniform scale on all three axes.
            val serving = stack.type == Material.PAPER && stack.hasItemMeta()
            val at = grip.local(pose.yaw, .0, if (serving) .206 else .043, .083)
            parts.add(JobPart(key, at, stack.type, .65, yaw = yaw, item = item, ground = true))
            return
        }
        val stroke = Stroke(if (right) swing else .0)
        val pitch = .058 - .83 * stroke.lift + 1.04 * stroke.contact
        val rotation = Quaterniond().rotationY(yaw).rotateX(pitch).rotateY(PI / 2 + if (right) -.27 else .27)
        // A FIXED handheld sprite faces backwards. Rotate the model around its lower handle pixel.
        val size = if (stack.type == Material.SHEARS) .45 else .59
        val arm = size * .21875
        val center = rotation.transform(Vector3d(-arm, arm, .0))
        val at = grip.offset(center.x, center.y, center.z)
        // JobPart stores X-Y-X, just as for the tilted features in FairTavernModel.
        val sum = atan2(rotation.x, rotation.w)
        val difference = atan2(rotation.z, rotation.y)
        parts.add(JobPart(key, at, stack.type, size, item = item, fixed = true,
            basePitch = sum + difference, yaw = 2 * atan2(hypot(rotation.y, rotation.z), hypot(rotation.w, rotation.x)),
            pitch = sum - difference))
    }
    show(main, true)
    show(off, false)
    return parts
}
