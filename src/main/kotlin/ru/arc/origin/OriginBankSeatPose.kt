package ru.arc.origin

import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private fun Double.ease(from: Double, to: Double): Double {
    val p = ((this - from) / (to - from)).coerceIn(.0, 1.0)
    return p * p * (3 - 2 * p)
}

/** The open stair has the same knee room as a diner without a table. Distances are relative to the hips. */
internal data class BankSeatPose(private val rise: Double, private val distance: Double) {
    val travel = rise.ease(.11, .94)
    val fold = 1 - rise.ease(.30, .92)
    // Let the wide bridal hem drop only as the hips finish clearing the lip.
    val drape = 1 - rise.ease(.37, .94)
    private val reach = 1 - rise.ease(.08, .84)
    private val right = rise.ease(.40, .70)
    private val left = rise.ease(.70, 1.0)

    fun step(side: Int) = if (side == 1) right else left
    fun ankle(step: Double) = SEATED_KNEE * (1 - step) + distance * (step - travel)
    fun knee(foot: Double, crouch: Double) = SEATED_KNEE * reach + .5 * (foot + crouch) * (1 - reach)
}

/** Seat is the hip contact on the slab. The standing mark supplies the real floor height. */
internal fun bankSeatFrame(
    visitor: BankVisitor, seat: JobPoint, yaw: Double, standing: ArtisanFrame, sitting: Double,
): ArtisanFrame {
    if (sitting <= .0) return standing
    val idle = standing.pose
    val rise = 1 - sitting.coerceAtMost(1.0)
    val heading = -Math.toRadians(yaw)
    val forward = JobPoint(sin(heading), .0, cos(heading))
    val bench = BankSeatPose(rise, (idle.feet - seat).dot(forward))
    val feet = idle.feet - (idle.feet - seat.copy(y = idle.feet.y)) * (1 - bench.travel)
    // Let the shoulders lead. Both feet still carry weight as the hips clear the wood.
    val press = rise.ease(.0, .35) * (1 - rise.ease(.35, .97))
    val low = 1 - rise.ease(.16, .86)
    val hip = idle.hipHeight + (seat.y - feet.y + THIGH_WIDTH / 2 - idle.hipHeight) * low
    val pose = idle.copy(feet = feet, yaw = yaw, bench = bench, stride = .0, strideWeight = .0,
        lean = idle.lean * (1 - .5 * low) + .036 * low + .36 * press, crouch = .735 - hip)
    val g = ScribeGesture(pose, 0)
    val rest = 1 - rise.ease(.31, .91)
    fun grip(right: Boolean, side: Double, up: Double, ahead: Double): JobPoint {
        val hand = (if (right) idle.right else idle.left) ?: scribeRestHand(idle, right)
        val carry = hand - (idle.feet - feet)
        return g.mix(carry, g.point(side, hip + up, ahead), rest)
    }

    val parcel = visitor == BankVisitor.COURIER
    val paper = visitor == BankVisitor.PASSBOOK || visitor == BankVisitor.TICKET
    val foldedHands = visitor == BankVisitor.TICKET && standing.parts.isEmpty()
    val bookInLeft = visitor == BankVisitor.TICKET && standing.parts.firstOrNull()?.key == "bank-cover"
    val holdRight = paper && !bookInLeft && standing.parts.isNotEmpty()
    val right = when {
        parcel -> grip(true, .256, .267 + .055 * press, .425 + .14 * press)
        foldedHands -> grip(true, .071, .334, .339 + .075 * press)
        holdRight -> grip(true, .206, .277, .373 + .13 * press)
        else -> grip(true, .201, .238, .314 + .042 * press)
    }
    val left = when {
        parcel -> grip(false, -.256, .267 + .055 * press, .425 + .14 * press)
        foldedHands -> grip(false, -.078, .233, .345 + .075 * press)
        paper && !bookInLeft -> grip(false, -.201, .241, .319 + .042 * press)
        // Sweep the pick below the chin while the shoulders tip forward.
        visitor == BankVisitor.MINER -> grip(false, -.402, .287 - .077 * press, .347 + .330 * press)
        visitor == BankVisitor.GUARD -> grip(false, -.399, .316, .393 + .079 * press)
        else -> grip(false, -.272, .303, .397 + .12 * press)
    }
    val props = when {
        standing.parts.isEmpty() -> emptyList()
        // Bring the handle upright while seated, keeping the pick out of the aisle.
        visitor == BankVisitor.MINER -> {
            val elevation = BANK_PICK_CARRY + .37 * rest - .24 * press
            listOf(bankHandProp(visitor, left, yaw, elevation, 1.12 * rest))
        }
        // Turn flat items across the lap instead of showing the aisle a one-pixel edge.
        visitor == BankVisitor.BRIDE || visitor == BankVisitor.BAKER || visitor == BankVisitor.GUARD -> {
            val item = standing.parts.single()
            // Hold the flowers across the skirt until the bride has lifted her knees clear.
            val across = if (visitor == BankVisitor.BRIDE) 1 - rise.ease(.55, .97) else rest
            val turn = Quaterniond().rotationY(1.05 * across)
            val offset = item.at - requireNotNull(idle.left)
            val pivot = turn.transform(Vector3d(offset.x, offset.y, offset.z))
            val center = left.offset(pivot.x, pivot.y, pivot.z)
            listOf(scribeHandheld(item.key, center, item.material, turn.mul(Quaterniond(item.rotation())),
                item.width, item.item, .0).copy(worldLight = true))
        }
        else -> {
            val delta = if (holdRight) right - requireNotNull(idle.right) else left - requireNotNull(idle.left)
            standing.parts.map { it.copy(at = it.at.offset(delta.x, delta.y, delta.z)) }
        }
    }
    return ArtisanFrame(pose.copy(right = right, left = left), props)
}

/** Fold the existing hem over the knees. Its rear edge rests on the tread until the hips leave the step. */
internal fun ScribePose.skirtPose(part: JobPart, drop: Double, span: Double = .486): JobPart {
    val fabric = bench?.drape ?: return part
    if (fabric == .0) return part
    val flounce = part.key == "costume-flounce"
    val reach = if (flounce) .334 else span / 2 - .071
    val pitch = -PI / 2 * fabric
    val length = drop + (reach - drop) * fabric
    val ahead = -length * sin(pitch)
    val at = feet.offset(sin(part.yaw) * ahead, hipHeight - length * cos(pitch) + .007 * fabric, cos(part.yaw) * ahead)
    return part.copy(at = at, height = part.height + (span - part.height) * fabric,
        depth = part.depth + ((if (flounce) .251 else .245) - part.depth) * fabric, pitch = pitch)
}
