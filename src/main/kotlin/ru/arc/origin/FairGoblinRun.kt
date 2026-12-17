package ru.arc.origin

import org.bukkit.Location
import org.bukkit.inventory.ItemStack
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** One unscripted approach, then short sprints separated by conspicuous bouts of mimicry. */
internal class FairGoblinRun private constructor(
    val player: UUID, private val at: Location, val feet: Location, private val side: Int,
) {
    companion object {
        private const val RADIUS = 3.36 // the tips of the ears must stay in the four-block clearing
        private const val REACH = 1.06
        const val GRAB = 8
        const val WEAR = 18
        const val TIMEOUT = 166

        fun enter(player: UUID, at: Location, visitor: Location, side: Int): FairGoblinRun? {
            if (abs(visitor.y - at.y) > .22 || distance(at, visitor) > 3.65) return null
            // Come from the edge of the visitor's field of view where there is room.
            for (offset in intArrayOf(26, -26, 63, -63, 101, -101, 144, -144, 180)) {
                val angle = Math.toRadians(visitor.yaw.toDouble() + side * offset)
                val start = at.clone().apply {
                    x = visitor.x - 2.67 * sin(angle)
                    z = visitor.z + 2.67 * cos(angle)
                    yaw = bearing(this, visitor)
                }
                if (distance(at, start) <= RADIUS) return FairGoblinRun(player, at, start, side)
            }
            return null
        }

        private fun distance(a: Location, b: Location) = hypot(b.x - a.x, b.z - a.z)
        private fun bearing(a: Location, b: Location) = Math.toDegrees(atan2(a.x - b.x, b.z - a.z)).toFloat()
    }

    enum class Beat { APPROACH, LEAP, CHASE, CAUGHT, ESCAPED }

    var beat = Beat.APPROACH
        private set
    var tick = 0
        private set
    private var pose = FairGoblinPose()
    private var source: JobPoint? = null
    private var goal = at
    private var angle = .0
    private var lastSwing = -20
    val snatching get() = beat == Beat.LEAP && tick == GRAB
    val chasing get() = beat == Beat.CHASE
    val finished get() = (beat == Beat.CAUGHT || beat == Beat.ESCAPED) && tick >= 20

    private fun begin(next: Beat) {
        beat = next
        tick = 0
    }

    fun swing(id: UUID) {
        if (chasing && id == player && tick - lastSwing >= 5) lastSwing = tick
    }

    fun catch(id: UUID): Boolean {
        if (!chasing || id != player) return false
        begin(Beat.CAUGHT)
        return true
    }

    private fun turn(to: Location) {
        feet.yaw += Location.normalizeYaw(bearing(feet, to) - feet.yaw).coerceIn(-28f, 28f)
    }

    private fun walk(to: Location, speed: Double, stop: Double = .0): Boolean {
        val distance = distance(feet, to)
        if (distance <= stop + .001) return false
        turn(to)
        val fraction = minOf(speed, distance - stop) / distance
        feet.add((to.x - feet.x) * fraction, .0, (to.z - feet.z) * fraction)
        return true
    }

    private fun copyAt(eye: Location): JobPoint {
        // Lift the copy from one temple, off the first-person sightline.
        val d = distance(eye, feet).coerceAtLeast(.01)
        val x = (feet.x - eye.x) / d
        val z = (feet.z - eye.z) / d
        return eye.jobPoint().offset(.365 * x + side * .235 * z, .29, .365 * z - side * .235 * x)
    }

    fun advance(visitor: Location, eye: Location, sneak: Boolean): Boolean {
        tick++
        when (beat) {
            Beat.APPROACH -> {
                if (tick > 36 || abs(visitor.y - at.y) > .35) return false
                if (!walk(visitor, .185, REACH)) begin(Beat.LEAP)
            }
            Beat.LEAP -> {
                if (tick <= GRAB) {
                    if (!walk(visitor, .18, REACH)) turn(visitor)
                    if (tick == GRAB) {
                        if (distance(feet, visitor) !in .72..1.26 || abs(visitor.y - at.y) > .3) return false
                        source = copyAt(eye)
                        angle = atan2(feet.x - visitor.x, feet.z - visitor.z)
                    }
                } else if (tick <= 13) {
                    // Bound backwards on the descent, giving the visitor room to see their stolen face.
                    val dx = .12 * sin(angle)
                    val dz = .12 * cos(angle)
                    if (hypot(feet.x + dx - at.x, feet.z + dz - at.z) <= RADIUS) feet.add(dx, .0, dz)
                }
                val jump = sin(PI * ((tick - 3) / 10.0).coerceIn(.0, 1.0))
                feet.y = at.y + .625 * jump
                pose = FairGoblinPose(
                    pace = .0, crouch = maxOf(.0, 1 - abs(tick - 2) / 2.0),
                    reach = jump, source = source, transfer = ((tick - GRAB).toDouble() / (WEAR - GRAB)).coerceAtLeast(.0),
                )
                if (tick == WEAR) begin(Beat.CHASE)
            }
            Beat.CHASE -> {
                if (tick == TIMEOUT) begin(Beat.ESCAPED)
                else chase(visitor, sneak)
            }
            Beat.CAUGHT, Beat.ESCAPED -> {
                if (finished) return false
                val recoil = sin(PI * minOf(tick / 11.0, 1.0))
                val caught = beat == Beat.CAUGHT
                turn(visitor)
                pose = FairGoblinPose(
                    pace = .0, startled = if (caught) recoil else .0,
                    crouch = if (caught) .0 else .7 * recoil,
                    turn = pose.turn * .66, pitch = pose.pitch * .66,
                    source = if (tick <= 10) copyAt(eye) else null, transfer = (1 - tick / 10.0).coerceAtLeast(.0),
                )
            }
        }
        return distance(feet, at) <= RADIUS
    }

    private fun chase(visitor: Location, sneak: Boolean) {
        if (tick % 46 == 7) {
            if (tick > 7) angle += side * 1.84
            goal = at.clone().add(3.12 * sin(angle), .0, 3.12 * cos(angle))
        }
        val moving = tick >= 7 && walk(goal, .193)
        if (!moving) turn(visitor)
        val look = Location.normalizeYaw(visitor.yaw - bearing(visitor, feet))
        val glance = Math.toRadians(look.toDouble()).coerceIn(-.91, .91) + if (moving) side * .53 else .0
        val nod = Math.toRadians(visitor.pitch.toDouble()).coerceIn(-.5, .5) - .12
        pose = FairGoblinPose(
            pace = if (moving) 1.0 else .0,
            crouch = (pose.crouch + if (sneak) .34 else -.34).coerceIn(.0, 1.0),
            turn = pose.turn + .39 * (glance - pose.turn), pitch = pose.pitch + .4 * (nod - pose.pitch),
            swing = sin(PI * ((tick - lastSwing) / 9.0).coerceIn(.0, 1.0)),
        )
    }

    fun frame(skin: (() -> ItemStack)? = null): List<JobPart> {
        val masked = chasing || pose.source != null && pose.transfer >= .87 ||
            tick == 0 && (beat == Beat.CAUGHT || beat == Beat.ESCAPED)
        return fairGoblinFrame(feet, tick, masked, pose, skin)
    }
}
