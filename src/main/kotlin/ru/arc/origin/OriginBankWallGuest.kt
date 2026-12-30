package ru.arc.origin

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class BankWallRhythm(val first: Int = 38, val second: Int = 52, val third: Int = 68, val hold: Int = 26) {
    init {
        require(first in 38..80 && second - first in 12..36 && third - second in 12..36 && hold in 12..60) {
            "Blokbank wall reaction needs time to plant the hands, recoil between knocks and rest"
        }
    }

    val release = third + hold
    val duration = release + 42
}

/** One silent spectator. The queue marks the offending line once, the existing cast samples its age. */
internal class OriginBankWallGuest @JvmOverloads constructor(
    val feet: JobPoint, wall: JobPoint, counter: JobPoint, private val rhythm: BankWallRhythm = BankWallRhythm(),
) {
    private val distance = hypot(wall.x - feet.x, wall.z - feet.z)
    private val heading = atan2(wall.x - feet.x, wall.z - feet.z)
    private val listen = Math.IEEEremainder(atan2(counter.x - feet.x, counter.z - feet.z) - heading, 2 * PI)
        .coerceIn(-2.2, 2.2)
    private val stance = heading + listen * .14
    private val mark = ScribePose(feet, -Math.toDegrees(heading), counter, braced = true)
    private val rest by lazy(LazyThreadSafetyMode.NONE) { scribeWallFrame(pose(0), stance) }
    private var started: Int? = null

    init {
        require(feet.y == wall.y && (wall.x == feet.x || wall.z == feet.z) && distance in .60.. .68) {
            "Blokbank wall-contact must be .60 to .68 blocks straight ahead of wall-guest at carpet height"
        }
    }

    fun react(now: Int) { started = now }

    fun sample(now: Int): List<JobPart> {
        val age = now - (started ?: return rest)
        if (age >= rhythm.duration) started = null
        return frame(age)
    }

    fun frame(tick: Int): List<JobPart> =
        if (tick <= 0 || tick >= rhythm.duration) rest else scribeWallFrame(pose(tick), stance)

    fun pose(tick: Int): ScribePose = with(ScribeGesture(mark, tick)) {
        val end = rhythm.release
        val turn = hold(10, 26, end + 23, end + 42)
        val glance = hold(6, 24, end + 18, end + 39)
        val flinch = hold(0, 5, 7, 16)
        val brace = hold(18, 30, end + 7, end + 22)
        // Hold the impact for two ticks so the interpolating head reaches the wall before recoil.
        fun knock(hit: Int, leave: Int, recoil: Int): Double {
            val swing = ease(hit - 6, hit)
            return swing * swing - ease(leave, leave + recoil)
        }
        val strike = knock(rhythm.first, rhythm.first + 1, 7) + knock(rhythm.second, rhythm.second + 1, 8) +
            knock(rhythm.third, end, 10)
        val sag = hold(rhythm.third + 1, rhythm.third + 12, end, end + 18)
        val inhale = hold(rhythm.first - 13, rhythm.first - 6, rhythm.first - 6, rhythm.first)
        val body = heading + listen * .45 * (1 - turn)
        val gaze = heading + listen * (1 - glance)
        val pitch = .10 + .29 * hold(7, 15, 17, 26) - .16 * flinch - .17 * inhale +
            .32 * strike + .25 * hold(end, end + 10, end + 18, end + 39)
        val crouch = .025 - .023 * flinch + .026 * brace + .043 * strike + .054 * sag
        // The upper front edge of the cuboid, including the nod around the neck, meets the wall.
        val contactLean = asin((distance - (.201 + .237) * sin(pitch) - .241 * cos(pitch)) / .720)
        val relaxed = .046 + .062 * brace - .077 * flinch - .085 * inhale + .044 * sag
        val lean = relaxed + (contactLean - relaxed) * strike
        val neck = mark.feet.offset(sin(body) * .720 * sin(lean), .735 - crouch + .720 * cos(lean),
            cos(body) * .720 * sin(lean))
        val look = neck.offset(sin(gaze) * cos(pitch), .195 - sin(pitch), cos(gaze) * cos(pitch))
        val pose = mark.copy(yaw = -Math.toDegrees(body), look = look, lean = lean, crouch = crouch)
        // The closer palm plants lower and later. Both stay flat as the elbows fold and the knees give.
        val right = mix(scribeRestHand(pose, true), point(.383, 1.30, distance - .191 / 2),
            hold(17, 29, end + 10, end + 24))
        val left = mix(scribeRestHand(pose, false), point(-.387, 1.119, distance - .191 / 2),
            hold(20, 32, end + 6, end + 20))
        pose.copy(right = right, left = left)
    }
}
