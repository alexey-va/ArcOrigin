package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** One lap starts and ends with the bill on the brow. All coordinates follow the relic's yaw. */
internal class FairGoosePose(at: Location, private val phase: Int, hitAge: Int = 100) {
    companion object {
        const val LAP = 360
        private data class Stop(val time: Int, val across: Double, val forward: Double)
        // The narrow southern leg keeps the webbed feet off the bank steps.
        private val path = listOf(
            Stop(24, -.86, 1.08), Stop(45, -.86, 3.06), Stop(120, -8.55, 3.06),
            Stop(136, -8.55, 1.65), Stop(256, 4.65, 1.65), Stop(278, 4.65, 4.15),
            Stop(318, -.86, 4.15), Stop(346, -.86, 1.08),
        )

        private fun sample(t: Int): JobPoint {
            val i = path.indexOfFirst { it.time >= t }.let { if (it < 0) path.lastIndex else maxOf(1, it) }
            val a = path[i - 1]
            val b = path[i]
            val f = ((t - a.time).toDouble() / (b.time - a.time)).coerceIn(.0, 1.0)
            return JobPoint(a.across + f * (b.across - a.across), .0, a.forward + f * (b.forward - a.forward))
        }

        private fun ease(t: Int, from: Int, to: Int): Double {
            val f = ((t - from).toDouble() / (to - from)).coerceIn(.0, 1.0)
            return f * f * (3 - 2 * f)
        }
    }

    private val start = sample(phase - 5)
    private val end = sample(phase + 5)
    private val turn = ease(phase, 8, 24)
    private val dip = 1 - ease(phase, 0, 8) + ease(phase, 350, LAP)
    private val stride = ease(phase, 19, 28) - ease(phase, 341, 351)
    private val step = phase * PI / 5
    private val recoil = (ease(hitAge, 0, 3) - ease(hitAge, 3, 12))
    private val sway = .049 * sin(step) * stride
    private val bob = .044 * abs(sin(step)) * stride
    val feet = at.shift((start.x + end.x) / 2, .0, (start.z + end.z) / 2).apply {
        yaw += when {
            phase < 24 -> (180 * (1 - turn)).toFloat()
            phase >= 346 -> 180f
            else -> Math.toDegrees(atan2(start.x - end.x, end.z - start.z)).toFloat()
        }
    }
    private val h = .747 + .223 * (1 - dip) + bob - .17 * recoil
    private val z = .88 + .16 * dip - .23 * recoil
    val grip = feet.shift(sway, h, z).apply {
        if (phase <= 24) yaw = at.yaw
        if (phase >= 327) yaw += Location.normalizeYaw(at.yaw - yaw) * ease(phase, 327, 346).toFloat()
    }

    // At the plinth a straight drop would bury the head inside the old stocks.
    fun landing(at: Location): Location = if (phase <= 18 || phase >= 335) at.shift(-1.68, PilloryRelic.REST_Y, 1.10)
        else grip.clone().add(feet.direction.multiply(.22)).apply { y = at.y + PilloryRelic.REST_Y }

    fun skull() = PilloryRelic.detached(grip,
        PilloryRelic.PITCH + .105 * sin(step) * stride,
        if (phase in 6..52) .72 * abs(sin(phase * PI / 4)) else .0)

    fun frame(): List<JobPart> = PilloryModel(feet, worldLight = true).apply {
        val white = Material.SNOW_BLOCK
        val orange = Material.ORANGE_CONCRETE
        val up = bob - .052 * recoil
        val wing = .47 * recoil + .28 * sin(PI * turn)
        box("belly", Material.WHITE_WOOL, sway, .446 + up, -.056, .474, .417, .756, tilt = -.066)
        box("breast", white, sway, .524 + up, .212, .399, .394, .319, tilt = .10)
        box("tail", white, sway, .573 + up, -.451, .356, .144, .32, tilt = .39 + wing)
        for (side in listOf(-1, 1)) {
            val lift = maxOf(.0, -side * sin(step)) * stride * .11
            val toe = side * cos(step) * stride * .142
            val x = side * .124
            box("leg$side", orange, x, .185 + lift, toe * .55, .082, .30, .085, tilt = -.46 * side * cos(step) * stride)
            box("web$side", orange, x, .033 + lift, toe + .054, .165, .064, .242, turn = side * .125)
            box("wing$side", Material.SMOOTH_QUARTZ, sway + side * (.24 + wing * .27),
                .507 + up + wing * .35, -.114, .127, .296, .559, -side * wing, .126 + wing)
            box("tip$side", white, sway + side * (.231 + wing * .41),
                .522 + up + wing * .51, -.371, .125, .173, .228, -side * wing, .227 + wing)
        }
        // A hinged neck reaches down without separating the collar from the feathers.
        val head = h + .389
        val crown = z - .449
        val dy = head - .59 - up
        val dz = crown - .265
        val pitch = atan2(dz, dy)
        box("neck", white, sway, .59 + up + dy * .5, .234 + dz * .5, .191, hypot(dy, dz), .199, tilt = pitch)
        box("scarf", Material.RED_WOOL, sway, .59 + up + dy * .386, .234 + dz * .386,
            .224, .104, .224, tilt = pitch)
        box("knot", Material.RED_CONCRETE, sway - .092, .56 + up + dy * .386,
            .122 + dz * .386, .118, .145, .153, tilt = -.47)
        box("crown", white, sway, head, crown, .329, .299, .376)
        for (side in listOf(-1, 1)) {
            box("pupil$side", Material.BLACK_CONCRETE, sway + .154 * side,
                head + .036, crown + .10, .044, .079, .079)
        }
        box("bill", orange, sway, head - .026, z - .148, .235, .09, .308)
        box("chin", Material.YELLOW_TERRACOTTA, sway, head - .097 - .055 * recoil, z - .155,
            .211, .071, .279, tilt = .31 * recoil)
    }.parts

    private fun Location.shift(x: Double, y: Double, z: Double): Location {
        val a = -Math.toRadians(yaw.toDouble())
        return clone().add(cos(a) * x + sin(a) * z, y, cos(a) * z - sin(a) * x)
    }
}

/** Enclose the last two sent poses, including the intervening client interpolation and tomato radius. */
internal fun fairGooseHit(parts: List<JobPart>, previous: List<JobPart>, eye: JobPoint, ray: JobPoint, reach: Double): Double? {
    if (!reach.isFinite() || reach <= .0 || ray.dot(ray) !in 1e-12..Double.MAX_VALUE || !eye.dot(eye).isFinite()) return null
    fun JobPart.bounds(): BoundingBox {
        val d = abs(cos(pitch)) * depth + abs(sin(pitch)) * height
        val x = abs(cos(yaw)) * width + abs(sin(yaw)) * d
        val y = abs(cos(pitch)) * height + abs(sin(pitch)) * depth
        val z = abs(cos(yaw)) * d + abs(sin(yaw)) * width
        return BoundingBox.of(Vector(at.x, at.y, at.z), x / 2, y / 2, z / 2)
    }
    val start = Vector(eye.x, eye.y, eye.z)
    val direction = Vector(ray.x, ray.y, ray.z)
    var nearest: Double? = null
    for ((i, part) in parts.withIndex()) {
        val box = part.bounds()
        previous.getOrNull(i)?.takeIf { it.key == part.key }?.let { box.union(it.bounds()) }
        val touch = box.expand(.09).rayTrace(start, direction, nearest ?: reach) ?: continue
        nearest = touch.hitPosition.distance(start)
    }
    return nearest
}
