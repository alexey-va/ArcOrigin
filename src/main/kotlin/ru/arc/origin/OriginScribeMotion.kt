package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun smooth(t: Double) = t.coerceIn(.0, 1.0).let { it * it * (3 - 2 * it) }

private class Stroke(phase: Double, mace: Boolean = false) {
    private val down = if (mace) smooth((phase - .20) / .30) else smooth(4 * phase - 1)
    // At a two-tick cadence the first sample of a six-tick windup is phase 1/6.
    val lift = smooth((if (mace) 6 else 4) * phase) - down
    val contact = down - smooth(2 * phase - 1)
}

private const val MACE_SIZE = .74
private const val MACE_GRIP = 4.5 / 16
private const val SMITH_GRIP = 6.0 / 16
private const val SMITH_REST_YAW = .78
private const val SMITH_REST_PITCH = .235

// With the shaft horizontal at impact, the diagonal lower edge of the head faces the iron.
private fun Stroke.maceRotation(yaw: Double) = Quaterniond().rotationY(yaw - .23 + .66 * contact)
    .rotateX(.058 - 1.30 * lift + (PI / 4 - .058) * contact).rotateY(-PI / 2)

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
    saddle: Boolean = false, tongs: Boolean = false, strikeAt: JobPoint? = null,
): ScribePose {
    val speed = moving.coerceIn(.0, 1.0)
    // At mid-stance the planted boot travels back one block per block of forward motion.
    val phase = if (speed == .0) .0 else distance / .196
    val stroke = Stroke(if (saddle || tongs) .0 else swing, main == Material.MACE)
    if (main == Material.MACE && strikeAt != null && !saddle && !tongs && speed == .0 && swing > .0 && swing < 1.0) {
        val delta = strikeAt - feet
        val reach = hypot(delta.x, delta.z)
        if (reach in .60..1.95 && delta.y in .90..1.50) {
            return smithMacePose(feet, yaw, strikeAt, reach, swing, off)
        }
    }
    val lean = .032 * speed + .084 * stroke.contact - .038 * stroke.lift
    val body = ScribePose(feet, yaw, direction, lean = lean, stride = phase, strideWeight = speed,
        braced = main == Material.MACE && !tongs && !saddle && speed == .0)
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
        val raised = if (main == Material.MACE) feet.local(yaw, -.572, 1.88, .065)
            else feet.local(yaw, -.386, 1.445, .322)
        val hit = feet.local(yaw, -.217, if (main == Material.MACE) 1.23 else 1.148, .564)
        return rest - (rest - raised) * stroke.lift - (rest - hit) * stroke.contact
    }
    return body.copy(look = eye.offset(direction.x, direction.y, direction.z),
        right = hand(true, main), left = hand(false, off))
}

/** Raise, drive and recoil have distinct paths. The actual striking edge still lands at phase .5. */
private fun smithMacePose(
    feet: JobPoint, yaw: Double, target: JobPoint, reach: Double, phase: Double, off: Material?,
): ScribePose {
    val delta = target - feet
    val aim = yaw + Math.IEEEremainder(-Math.toDegrees(atan2(delta.x, delta.z)) - yaw, 360.0)
    val heading = -Math.toRadians(aim)
    val up = (4 * phase).coerceAtMost(1.0)
    val down = (4 * phase - 1).coerceIn(.0, 1.0)
    val settle = (2 * phase - 1).coerceAtLeast(.0)
    val drive = sin(PI * down)
    val lift = if (phase < .5) (.6 * smooth(up) + .4 * up) * (1 - down * (.34 + .66 * down)) else .0
    val load = lift - .18 * drive
    val release = smooth(settle) * (.66 + .34 * settle)
    val hit = smooth(down) - release
    val weight = smooth(2 * up) - settle
    val advance = ((reach - 1.20) * .61).coerceIn(-.185, .33) * hit
    val lean = (.10 + ((reach - 1.02) * .42).coerceIn(.0, .25)) * hit - .052 * load
    val turn = aim + 19 * load - 21 * hit
    val waist = feet.local(aim, .0, .0, advance)
    val side = .51 + (1.20 - reach).coerceIn(.0, .42) * .59
    // Strike with the near corner of the head. Lifting the shaft towards high stock
    // keeps the grip below the shoulder, instead of carrying the fist past the cheek.
    val contactPitch = (.34 - (delta.y - 1.10) * .79).coerceIn(.11, .38)
    val contact = Quaterniond().rotationY(heading + side).rotateX(contactPitch).rotateY(-PI / 2)
    val face = contact.transform(Vector3d(SMITH_GRIP + 4.0 / 16, SMITH_GRIP - 3.0 / 16, .0).mul(MACE_SIZE))
    val impact = target.offset(-face.x, -face.y, -face.z)
    val carry = feet.local(yaw, -.342, 1.018, .316)
    val raised = feet.local(aim, -.494, 1.866, .025)
    // Keep the head of the tool over the stock on the first rebound. Draw it back
    // only after the nearer edge has cleared the raised lip of the clasp.
    val bounce = sin(PI * settle)
    val draw = smooth(3 * settle - 1) * (1 - settle)
    val grip = when {
        phase < .25 -> carry.towards(raised, lift).local(aim, -.048 * sin(PI * up), .0, .164 * sin(PI * up))
        phase < .5 -> raised.towards(impact, 1 - lift).local(aim, -.071 * drive, -.136 * drive,
            (.145 + .25 * (reach - .84)) * drive)
        else -> impact.towards(carry, release).local(aim, .053 * bounce + .21 * draw,
            .039 * bounce - .042 * draw, .057 * bounce)
    }
    val pitch = if (phase < .5) SMITH_REST_PITCH - (SMITH_REST_PITCH + 1.427) * up + (contactPitch + 1.427) * down
        else contactPitch + (SMITH_REST_PITCH - contactPitch) * release - .113 * bounce
    val tilt = if (phase < .25) .36 * weight else .36 * lift + .17 * drive
    val toolYaw = if (phase < .5) SMITH_REST_YAW - (SMITH_REST_YAW + .23) * up + (.23 + side) * hit
        else side + (SMITH_REST_YAW - side) * release + .34 * bounce
    val rotation = smithRotation(heading + toolYaw, pitch - contactPitch, tilt)
        .rotateX(contactPitch).rotateY(-PI / 2)
    val left = if (off != null && !off.isAir) waist.local(turn, .342, 1.018, .316)
        else waist.local(turn, .356 + .07 * weight, .812 + .08 * hit, .032 + .39 * sin(lean))
    return ScribePose(waist, turn, target, grip, left, lean, crouch = .13 * advance * advance,
        smith = SmithStance(heading, load, weight, rotation, advance), braced = true)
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

// ItemDisplayRenderer and generated's FIXED transform each turn 180° around Y. In the resulting
// model space the handle is below and left of centre. Grip the mace one pixel farther down its shaft.
internal fun scribeHandheld(
    key: String, grip: JobPoint, material: Material, rotation: Quaterniond, size: Double,
    item: (() -> ItemStack)? = null,
    handle: Double = if (material == Material.MACE) MACE_GRIP else 3.5 / 16,
): JobPart {
    // JobPart stores X-Y-X, just as for the tilted features in FairTavernModel.
    val sum = atan2(rotation.x, rotation.w)
    val difference = atan2(rotation.z, rotation.y)
    val tool = JobPart(key, grip, material, size, item = item, fixed = true,
        basePitch = sum + difference, yaw = 2 * atan2(hypot(rotation.y, rotation.z), hypot(rotation.w, rotation.x)),
        pitch = sum - difference)
    // Use the exact float rotation sent to the client, including at the X-Y-X seam.
    val arm = (size * handle).toFloat()
    val center = tool.rotation().transform(Vector3f(arm, arm, 0f))
    return tool.copy(at = grip.offset(center.x.toDouble(), center.y.toDouble(), center.z.toDouble()))
}

internal fun scribeEquipment(
    pose: ScribePose, main: ItemStack? = null, off: ItemStack? = null, swing: Double = .0, actorId: Int? = null,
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
        val stroke = Stroke(if (right) swing else .0, stack.type == Material.MACE)
        if (stack.type == Material.MACE) {
            val smith = right && (actorId == Artisan.DORAN.id || actorId == Artisan.EDGAR.id || pose.smith != null)
            val rotation = when {
                smith && pose.smith?.mace != null -> pose.smith.mace
                smith && (swing == .0 || swing == 1.0) -> Quaterniond().rotationY(yaw + SMITH_REST_YAW)
                    .rotateX(SMITH_REST_PITCH).rotateY(-PI / 2)
                else -> stroke.maceRotation(yaw)
            }
            parts.add(scribeHandheld(key, grip, stack.type, rotation, MACE_SIZE, item,
                if (smith) SMITH_GRIP else MACE_GRIP))
            return
        }
        val pitch = .058 - .83 * stroke.lift + 1.04 * stroke.contact
        val rotation = Quaterniond().rotationY(yaw).rotateX(pitch).rotateY(-PI / 2 + if (right) -.27 else .27)
        val size = when {
            stack.type == Material.IRON_SWORD && actorId == Artisan.BRAN.id -> OriginBranSequence.SIZE
            stack.type == Material.SHEARS -> .45
            else -> .59
        }
        parts.add(scribeHandheld(key, grip, stack.type, rotation, size, item))
    }
    show(main, true)
    show(off, false)
    return parts
}
