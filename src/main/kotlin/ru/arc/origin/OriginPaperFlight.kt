package ru.arc.origin

import org.bukkit.util.BoundingBox
import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

// Model space is centred on (8, 8, 8), nose +Z. One unit of model space is 16 texels.
internal const val PAPER_PLANE_SCALE = .72
private val REST_PITCH = -atan(.2175)
private const val GRAVITY = .028 // blocks/tick²
internal const val PAPER_CHARGE_TICKS = 24

// A level throw travels about 5, 14 and 24 blocks at 0, 12 and 24 ticks. Tick 18 matches a quick throw.
internal fun paperLaunchPower(ticks: Int): Double = .64 + .02 * ticks.coerceIn(0, PAPER_CHARGE_TICKS)

// Outward-rounded extrema of arc_fair:item/paper_plane in the baked NONE context.
// The missing corners matter: a banked triangular wing can clear the floor by a third of a
// block when a box of its overall dimensions has already hit it.
private val paperHull = buildList {
    for (side in listOf(-1.0, 1.0)) {
        fun point(x: Double, y: Double, z: Double) = add(Vector3d(x * side, y, z).mul(PAPER_PLANE_SCALE / 16))
        point(.40, .40, 8.01)
        point(.40, .73, 8.01)
        point(.37, -2.54, -5.0)
        point(.37, .23, 7.805)
        for (z in listOf(-8.01, -7.70)) {
            point(7.74, 2.13, z)
            point(7.74, 2.53, z)
        }
    }
}

internal data class PaperPose(val at: JobPoint, val yaw: Double, val pitch: Double, val bank: Double) {
    val rotation = Quaterniond().rotationYXZ(yaw, -pitch, -bank)

    private val hull = BoundingBox(at.x, at.y, at.z, at.x, at.y, at.z).also { box ->
        val point = Vector3d()
        for (vertex in paperHull) {
            rotation.transform(vertex, point)
            box.union(at.x + point.x, at.y + point.y, at.z + point.z)
        }
    }
    fun bounds(): BoundingBox = hull.clone()

    fun towards(next: PaperPose, fraction: Double): PaperPose {
        val delta = (next.at - at) * fraction
        return PaperPose(at.offset(delta.x, delta.y, delta.z), yaw + (next.yaw - yaw) * fraction,
            pitch + (next.pitch - pitch) * fraction, bank + (next.bank - bank) * fraction)
    }
}

/** Clip the six moving faces in time. A thin pane, diagonal corner or wingtip can win before the nose. */
internal class PaperSweep(from: PaperPose, to: PaperPose) {
    private val start = from.bounds()
    // Rotation between two poses bows a corner out past its chord. At fraction t its excess is
    // bounded by radius * angle² * t * (1-t) / 2. Inflate only the moving end so we can lift off.
    private val end = to.bounds().expand(turnClearance(from, to))
    val bounds: BoundingBox = start.clone().union(end)

    data class Hit(val time: Double, val floor: Double?)

    fun startsInside(box: BoundingBox) = start.overlaps(box)

    companion object {
        fun turnClearance(from: PaperPose, to: PaperPose): Double {
            val angle = 2 * Math.acos(abs(from.rotation.dot(to.rotation)).coerceAtMost(1.0))
            return .27 * angle * angle
        }
    }

    fun contact(box: BoundingBox): Hit? {
        if (!bounds.overlaps(box)) return null
        var enter = .0
        var exit = 1.0
        var floor: Double? = null
        fun face(before: Double, after: Double, surface: Double? = null): Boolean {
            if (before >= .0 && after >= .0) return false
            if (before < .0 && after < .0) return true
            val time = before / (before - after)
            if (before < .0) exit = minOf(exit, time)
            else if (time >= enter) {
                enter = time
                floor = surface
            }
            return enter < exit
        }
        if (!face(box.minX - start.maxX, box.minX - end.maxX) ||
            !face(start.minX - box.maxX, end.minX - box.maxX) ||
            !face(box.minZ - start.maxZ, box.minZ - end.maxZ) ||
            !face(start.minZ - box.maxZ, end.minZ - box.maxZ) ||
            !face(box.minY - start.maxY, box.minY - end.maxY) ||
            !face(start.minY - box.maxY, end.minY - box.maxY, box.maxY)) return null
        return Hit(enter, floor)
    }
}

/** A fold is rolled once at release. Wind torques the wing, banking redirects lift, and
 * the speed lost in a climb comes back in the dive. All velocities are per server tick. */
internal class OriginPaperFlight(
    hand: JobPoint, eye: JobPoint, private var heading: Double, private var slope: Double,
    random: Random = Random.Default,
    power: Double = 1.0,
) {
    private val trim = random.nextDouble(.407, .443)
    private val drag = random.nextDouble(.128, .166)
    private val phase = random.nextDouble(.0, Math.PI * 2)
    private val gust = random.nextDouble(.12, .33)
    private val fold = when (random.nextInt(10)) {
        0, 1 -> random.nextDouble(.53, .88) * if (random.nextBoolean()) 1 else -1
        2, 3, 4 -> random.nextDouble(-.24, .24)
        else -> random.nextDouble(-.055, .055)
    }
    private var speed = random.nextDouble(.49, .555) * power
    private var roll = random.nextDouble(-.13, .13)
    private var rollRate = .0
    private val grip: JobPoint
    private var falling: JobPoint? = null
    private var landing: Landing? = null
    private val recent = ArrayDeque<PaperPose>(4)
    var pose = PaperPose(hand, heading, slope, roll)
        private set
    var age = 0
        private set
    var resting = false
        private set
    val touchedDown get() = landing != null

    init {
        val aim = JobPoint(sin(heading) * cos(slope), sin(slope), cos(heading) * cos(slope))
        val across = eye - hand
        grip = across - aim * across.dot(aim)
    }

    private fun glide(): PaperPose {
        val gusts = gust * (.76 * sin(age * .22 + phase) + .47 * sin(age * .37 + 2 * phase))
        val target = gusts + fold * minOf(1.0, age / 10.0)
        rollRate += .087 * (target - roll) - .34 * rollRate
        roll += rollRate
        val pressure = speed * speed / (trim * trim)
        val lift = GRAVITY * pressure * (1 + .07 * sin(age * .27 + phase * 1.7))
        val stall = maxOf(.0, 1 - speed / trim)
        heading += lift * sin(roll) / (maxOf(speed, .22) * maxOf(cos(slope), .6))
        val turn = (lift * cos(roll) - GRAVITY * cos(slope)) / maxOf(speed, .2)
        slope = (slope + (turn - .042 * (slope + .11) - .18 * stall).coerceIn(-.145, .10)).coerceIn(-1.52, 1.52)
        speed = (speed - GRAVITY * (sin(slope) + pressure * (drag + .039 * roll * roll))).coerceIn(.12, .675)

        // Blend the release hand onto the original sight line, independent of subsequent head turns.
        val wrist = grip * (maxOf(0, 13 - age * 2) / 36.0)
        val forward = speed * cos(slope)
        val at = pose.at.offset(sin(heading) * forward + wrist.x, speed * sin(slope) + wrist.y,
            cos(heading) * forward + wrist.z)
        return PaperPose(at, heading + rollRate * .74, slope + .052 - .17 * stall, roll)
    }

    /** A crumpled nose loses its drive against a wall. It recoils and slips down on the near side. */
    private fun drop(velocity: JobPoint): PaperPose {
        val next = JobPoint(velocity.x * .82, maxOf(-.24, velocity.y - GRAVITY), velocity.z * .82)
        falling = next
        return pose.copy(at = pose.at.offset(next.x, next.y, next.z))
    }

    private class Landing(val floor: Double, val contact: PaperPose, val velocity: JobPoint) {
        var tick = 0
        fun slide(previous: PaperPose): PaperPose {
            val t = ++tick
            val drift = .54 * (1 - .66.pow(t)) / (1 - .66)
            val target = if (t >= 12) REST_PITCH else
                REST_PITCH + (contact.pitch - REST_PITCH) * .64.pow(t) + .18 * sin(.80 * t) * .75.pow(t)
            val pitch = target.coerceIn(previous.pitch - .23, previous.pitch + .23)
            val bank = if (t >= 12) .0 else contact.bank * .64.pow(t)
            val flat = PaperPose(contact.at.offset(dx = velocity.x * drift, dz = velocity.z * drift),
                contact.yaw, pitch, bank)
            val hop = if (t < 5) .087 * sin(Math.PI * t / 5) else .0
            val gap = maxOf(hop, PaperSweep.turnClearance(previous, flat)) + .004
            return flat.copy(at = flat.at.offset(dy = floor - flat.bounds().minY + gap))
        }
    }

    fun loseSupport() {
        resting = false
        landing = null
        falling = JobPoint(.0, .0, .0)
    }

    // A closing door or repaired embrasure can occupy the current pose. Only then recheck the
    // last four poses, retreating to the near side without crossing any other obstacle.
    private fun retreat(read: (BoundingBox) -> List<BoundingBox>?): Boolean {
        while (recent.isNotEmpty()) {
            val before = recent.removeLast()
            val back = PaperSweep(pose, before)
            val blocks = read(back.bounds) ?: continue
            val target = before.bounds()
            if (blocks.any { target.overlaps(it) || !back.startsInside(it) && back.contact(it) != null }) continue
            pose = before
            loseSupport()
            return true
        }
        return false
    }

    /** One loaded footprint per ordinary step. Never read the world for a sleeping plane. */
    fun advance(read: (BoundingBox) -> List<BoundingBox>?): Boolean {
        if (resting) return true
        age++
        val slide = landing
        val next = falling?.let(::drop) ?: slide?.slide(pose) ?: glide()
        val sweep = PaperSweep(pose, next)
        val blocks = read(sweep.bounds)
        if (blocks == null) {
            if (falling?.let { it.x == .0 && it.z == .0 } == true) return false
            // Freeze the wings and drop on this side. If only the rebound crossed the
            // boundary, the first touchdown still counts, just as at a solid kerb.
            falling = JobPoint(.0, .0, .0)
            return true
        }
        var hit: PaperSweep.Hit? = null
        for (box in blocks) {
            if (sweep.startsInside(box)) return retreat(read)
            val contact = sweep.contact(box) ?: continue
            if (hit == null || contact.time < hit.time) hit = contact
        }
        if (recent.size == 4) recent.removeFirst()
        recent.addLast(pose)
        if (hit != null) {
            val velocity = next.at - pose.at
            pose = pose.towards(next, maxOf(.0, hit.time - .001))
            if (hit.floor != null) {
                // A kerb can interrupt a skid. Settle against it on the next contact rather
                // than repeatedly trying the same rebound between the wall and the floor.
                resting = slide != null
                landing = Landing(checkNotNull(hit.floor), pose, velocity)
                falling = null
            } else {
                falling = if (falling == null) JobPoint(-.18 * velocity.x, .0, -.18 * velocity.z)
                    else JobPoint(.0, .0, .0)
            }
        } else {
            pose = next
            if (slide != null && falling == null) {
                val footprint = next.bounds().expandDirectional(.0, -.20, .0)
                if (blocks.none { it.maxY == slide.floor && footprint.overlaps(it) }) {
                    landing = null
                    falling = slide.velocity * (.54 * .66.pow(slide.tick))
                } else resting = slide.tick >= 12
            }
        }
        return true
    }
}
