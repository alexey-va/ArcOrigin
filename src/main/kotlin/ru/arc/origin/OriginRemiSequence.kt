package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Remi unhooks a tankard from his belt, polishes it, checks the rim and gives a satisfied nod. */
internal class OriginRemiSequence(val stand: JobPoint, val facing: Double) : ArtisanSequence {
    override val duration = 200
    private val heading = -Math.toRadians(facing)
    private val room = Prop(stand, heading)
    override val cues = listOf(
        ArtisanCue(62, room.point(.10, 1.08, .52), .87f) { Sound.BLOCK_WOOL_HIT },
        ArtisanCue(138, stand.offset(dy = 1.62), .89f) { Sound.ENTITY_VILLAGER_YES },
    )

    // The hanging mug rolls up under the wrist. Convert Y-Z-X to JobPart's X-Y-X once per
    // rigid assembly, so its handle, contact points and all four walls use the same axes.
    private class Prop(val at: JobPoint, yaw: Double, pitch: Double = .0, roll: Double = .0) {
        private val base = if (roll == .0) .0 else atan2(sin(roll), sin(yaw) * cos(roll))
        private val turn = if (roll == .0) yaw else acos((cos(yaw) * cos(roll)).coerceIn(-1.0, 1.0))
        private val tilt = if (roll == .0) pitch else pitch + atan2(-cos(yaw) * sin(roll), sin(yaw))
        private val rotation = Quaterniond().rotateX(base).rotateY(turn).rotateX(tilt)

        fun point(x: Double, y: Double, z: Double): JobPoint {
            val v = rotation.transform(Vector3d(x, y, z))
            return at.offset(v.x, v.y, v.z)
        }

        fun block(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) =
            JobPart(key, point(x, y, z), mat, w, h, d, turn, pitch = tilt, basePitch = base)
    }

    private fun JobPoint.towards(to: JobPoint, fraction: Double): JobPoint {
        if (fraction <= .0) return this
        if (fraction >= 1.0) return to
        val d = (to - this) * fraction
        return offset(d.x, d.y, d.z)
    }

    private fun MutableList<JobPart>.tankard(mug: Prop) {
        val oak = Material.DARK_OAK_PLANKS
        val copper = Material.WAXED_CUT_COPPER
        // A hollow mouth remains visible as he rolls the empty cup towards the light.
        for (s in intArrayOf(-1, 1)) {
            add(mug.block("stave-$s", oak, s * .106, .0, .0, .026, .230, .186))
            add(mug.block("wall-$s", oak, .0, .0, s * .106, .238, .230, .026))
            add(mug.block("rim-side-$s", copper, s * .108, .133, .0, .038, .036, .178))
            add(mug.block("rim-$s", copper, .0, .133, s * .108, .254, .036, .038))
            add(mug.block("lug-$s", copper, -.207, s * .096, .0, .176, .038, .057))
        }
        add(mug.block("hoop", copper, .0, -.129, .0, .254, .028, .254))
        add(mug.block("foot", oak, .0, -.150, .0, .222, .014, .222))
        add(mug.block("handle", copper, -.274, .0, .0, .042, .154, .054))
    }

    override fun frame(tick: Int): ArtisanFrame {
        val t = tick.coerceIn(0, duration)
        fun ease(a: Int, b: Int, age: Int = t): Double {
            val u = ((age - a).toDouble() / (b - a)).coerceIn(.0, 1.0)
            return u * u * (3 - 2 * u)
        }
        fun hold(a: Int, b: Int, c: Int, d: Int) = ease(a, b) - ease(c, d)
        // Reverse the same arc around the hip on the way back. The feet never turn or step.
        val age = minOf(t, duration - t)
        val draw = ease(14, 28, age)
        val around = ease(22, 44, age)
        val front = ease(32, 50, age)
        val upright = ease(32, 48, age)
        val out = hold(104, 120, 144, 160)
        val lift = hold(110, 128, 142, 158)
        val wipe = hold(54, 62, 94, 102)
        val phase = (t - 54) * PI / 8
        val twist = sin(phase) * wipe
        val stroke = cos(phase) * wipe

        val center = room.point(-.230 - .266 * draw + .461 * front, .683 + .085 * draw + .264 * upright + .005 * stroke,
            -.327 + .844 * around).towards(room.point(-.370, 1.032, .634), out).offset(dy = .584 * lift)
        val turn = heading - .020 * front + .32 * twist - .741 * out + .208 * hold(122, 134, 141, 152)
        val tilt = .068 * front - .177 * stroke - .176 * hold(118, 134, 142, 155)
        val mug = Prop(center, turn, tilt, -1.40 * (1 - upright))
        val grip = mug.point(-.274, .0, .0)

        val face = facing + 14 * (ease(0, 14, age) - ease(20, 35, age)) -
            7 * (ease(26, 38, age) - ease(37, 50, age)) - 6 * twist
        val lean = .051 * draw + .046 * hold(45, 55, 102, 112) - .069 * lift
        val ahead = room.point(.0, 1.65, 1.12)
        val watch = room.point(-.55, 1.05, .51).towards(mug.point(.023, .152, .108), ease(30, 46, age))
        val look = ahead.towards(watch, ease(4, 20, age)).offset(dy = -.326 * hold(132, 139, 139, 146))
        val pose = ScribePose(stand, face, look, lean = lean)

        // Unfold the towel from the bib pocket. During each pass its inner face slides along
        // the oak between the two hoops. Let the outside corner hang over the curled fingers.
        val press = hold(40, 54, 100, 116)
        val bodyYaw = -Math.toRadians(face)
        val pocket = Prop(stand.offset(dy = .735), bodyYaw, lean).point(.078, .233, .219)
        val contact = mug.point(.136, -.052 * stroke, .015 * twist)
        val arc = sin(PI * press)
        val pad = pocket.towards(contact, press).offset(.158 * arc * cos(heading), .107 * arc, -.158 * arc * sin(heading))
        val clothYaw = (bodyYaw - .58) * (1 - press) + turn * press
        val cloth = Prop(pad, clothYaw, tilt * press)
        val angle = clothYaw - bodyYaw
        val knuckles = .0945 * abs(cos(angle)) + .0955 * abs(sin(angle))
        val palm = cloth.point(.012 + knuckles, .0, .0)
        val parts = buildList {
            if (age >= 14) tankard(mug)
            if (t in 40..116) {
                val drop = .035 + .206 * press
                val edge = .044 + .068 * press
                add(cloth.block("pad", Material.WHITE_WOOL, .0, .0, .0, .034, .105, .064 + .136 * press))
                add(cloth.block("towel", Material.WHITE_WOOL, .073, .036 - drop / 2, edge, .151, drop, .024))
                add(cloth.block("hem", Material.CYAN_WOOL, .073, .058 - drop, edge, .152, .022, .026))
            }
        }
        return ArtisanFrame(pose.copy(
            right = scribeRestHand(pose, true).towards(grip, ease(2, 14, age)),
            left = scribeRestHand(pose, false).towards(palm, hold(26, 40, 116, 130)),
        ), parts)
    }
}
