package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class FairGoblinPose(
    val pace: Double = 1.0,
    val crouch: Double = .0,
    val reach: Double = .0,
    val swing: Double = .0,
    val turn: Double = .0,
    val pitch: Double = .0,
    val startled: Double = .0,
    val source: JobPoint? = null,
    val transfer: Double = 1.0,
)

/** +Z is the front. The boots stay on the ground when the knees bend. */
internal fun fairGoblinFrame(
    feet: Location, tick: Int, masked: Boolean = false,
    pose: FairGoblinPose = FairGoblinPose(), skin: (() -> ItemStack)? = null,
): List<JobPart> = PilloryModel(feet, worldLight = true).apply {
    val green = Material.LIME_TERRACOTTA
    val jacket = Material.PURPLE_WOOL
    val brass = Material.GOLD_BLOCK
    val boot = Material.BROWN_TERRACOTTA
    val red = Material.RED_WOOL
    val stride = sin(tick * PI / 5.5) * pose.pace
    val bob = .044 * abs(stride) - .16 * pose.crouch + .054 * pose.startled
    val h = .967 + bob
    val nose = .04 + .067 * pose.crouch

    box("coat", jacket, .0, .492 + bob, .0, .396, .436, .292)
    box("belt", timber, .0, .39 + bob, .0, .428, .105, .319)
    box("buckle", brass, .0, .391 + bob, .173, .124, .091, .043)
    box("kerchief", red, .0, .69 + bob, .012, .462, .118, .353)
    box("tail", red, .166, .658 + bob, -.25, .138, .076, .252, -.26, -.28 + .24 * stride)
    for (side in intArrayOf(-1, 1)) {
        val step = side * stride
        val sole = .064 + .092 * maxOf(.0, side * cos(tick * PI / 5.5)) * pose.pace
        val leg = .332 + bob - sole
        val forward = step * .165 + .066 * pose.crouch
        box("leg$side", band, side * .112, sole + leg * .5, forward * .5, .141,
            hypot(leg, forward), .146, tilt = -atan2(forward, leg))
        box("boot$side", boot, side * .112, sole, forward + .042, .174, .128, .225)

        val arm = -.26 + .95 * step - 2.03 * pose.reach - 2.22 * pose.startled -
            if (side == -1) 1.73 * pose.swing else .0
        fun armPart(key: String, mat: Material, length: Double, width: Double, height: Double) {
            box(key, mat, side * .274, .627 + bob - length * cos(arm),
                .013 - length * sin(arm), width, height, width, tilt = arm)
        }
        val stretch = .275 * pose.reach
        armPart("sleeve$side", jacket, .119 + stretch * .5, .159, .274 + stretch)
        armPart("hand$side", green, .315 + stretch, .153, .17)
    }

    // Pivot the mask, nose, hat and pointed ears about the same spot even during a double take.
    val pitch = pose.pitch - .23 * pose.reach - .27 * pose.startled
    val c = cos(pose.turn)
    val s = sin(pose.turn)
    fun face(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, height: Double, d: Double) {
        val f = y * sin(pitch) + z * cos(pitch)
        box(key, mat, c * x + s * f, h + y * cos(pitch) - z * sin(pitch),
            nose + c * f - s * x, w, height, d, pose.turn, pitch)
    }
    for (side in intArrayOf(-1, 1)) {
        face("ear$side", green, side * .314, .016, -.026, .18, .16, .099)
        face("tip$side", green, side * .431, .089, -.046, .105, .084, .074)
    }
    face("earring", brass, .366, -.084, -.022, .059, .082, .063)
    if (!masked) {
        val ink = Material.BLACK_CONCRETE
        face("head", green, .0, -.006, .0, .482, .426, .437)
        face("cap", red, .0, .204, -.025, .513, .119, .476)
        face("fold", Material.RED_TERRACOTTA, -.062, .294, -.073, .354, .082, .316)
        face("domino", ink, .0, .042, .218, .496, .149, .045)
        for (side in intArrayOf(-1, 1)) {
            face("eye$side", Material.YELLOW_CONCRETE, side * .125, .045, .243,
                .118, .067 + .042 * pose.startled, .021)
            face("pupil$side", ink, side * .106, .043, .259, .046, .069, .017)
        }
        face("nose", Material.GREEN_WOOL, .0, -.031, .271, .102, .127, .141)
        face("grin", ink, -.015, -.125, .222, .247, .036 + .061 * pose.startled, .026)
        face("fang", Material.BONE_BLOCK, -.094, -.104, .24, .047, .069, .028)
    }
    if (masked || pose.source != null) {
        val yaw = -Math.toRadians(feet.yaw.toDouble())
        val seat = feet.jobPoint().offset(sin(yaw) * nose, h, cos(yaw) * nose)
        val from = pose.source ?: seat
        val p = pose.transfer
        val delta = (seat - from) * p
        val center = from.offset(delta.x, delta.y + 1.62 * p * (1 - p), delta.z)
        // FIXED player heads are half-block cubes. Reuse the same stack supplier throughout the flight.
        parts += JobPart("mask", center, Material.PLAYER_HEAD, .76 + .28 * p,
            yaw = yaw + pose.turn, pitch = pitch + .36 * sin(PI * p), item = skin, fixed = true, worldLight = true)
    }
}.parts
