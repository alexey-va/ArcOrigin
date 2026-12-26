package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Emma pulls leather over a wooden tree, passes the awl across the pommel and fits the two irons.
 * The last pose is the mount-yard cycle's carry-* assembly, including its bottom-centre offsets. */
internal class OriginSaddlerSequence(
    val stand: JobPoint,
    val bench: JobPoint,
    private val facing: Double = -Math.toDegrees(atan2(bench.x - stand.x, bench.z - stand.z)),
) : ArtisanSequence {
    companion object {
        const val STITCH_LINE_TICK = 214
        const val READY_TICK = 302
    }

    override val duration = 380
    private val yaw = -Math.toRadians(facing)
    private val c = cos(yaw)
    private val s = sin(yaw)

    // Positive X is the actor's left, positive Z points forward, exactly as in actorAnchor.
    private fun JobPoint.local(x: Double, y: Double, z: Double) = offset(c * x + s * z, y, c * z - s * x)

    private fun JobPoint.towards(to: JobPoint, progress: Double, rise: Double = .0): JobPoint {
        val delta = (to - this) * progress
        return offset(delta.x, delta.y + rise * sin(PI * progress), delta.z)
    }

    // The bottom of each iron is 0.012 above the assembly origin. Keep the work on the near half
    // of the spruce block, with a clear path for the wrists on both sides of the raised bows.
    private val work = bench.local(.0, -.012, -.105)
    private val carry = stand.local(.0, 1.030, .600)
    private val strokes = intArrayOf(100, 114, 126, 144, 162, 174, 190, 204)
    private fun holeZ(i: Int) = .180 - .120 * minOf(i, 7 - i)
    private fun hole(i: Int) = work.local(if (i < 4) -.188 else .188, .176, holeZ(i))

    override val cues = buildList {
        add(ArtisanCue(30, work.local(.158, .227, .102), .89f) { Sound.ITEM_ARMOR_EQUIP_LEATHER })
        add(ArtisanCue(62, work.local(.158, .176, -.095), .76f) { Sound.BLOCK_WOOL_HIT })
        for (i in strokes.indices) {
            add(ArtisanCue(strokes[i], hole(i), .94f + (i % 3) * .14f) { Sound.BLOCK_WOOL_HIT })
        }
        add(ArtisanCue(252, work.local(-.312, .172, .0), 1.14f) { Sound.BLOCK_COPPER_HIT })
        add(ArtisanCue(274, work.local(.312, .172, .0), 1.33f) { Sound.BLOCK_CHAIN_HIT })
        add(ArtisanCue(344, work.local(.0, .176, .0), .88f) { Sound.ENTITY_HORSE_SADDLE })
    }

    override fun frame(tick: Int): ArtisanFrame {
        val t = tick.coerceIn(0, duration)
        fun ease(a: Int, b: Int): Double {
            val n = ((t - a).toDouble() / (b - a)).coerceIn(.0, 1.0)
            return n * n * (3 - 2 * n)
        }
        fun hold(a: Int, b: Int, c: Int, d: Int) = ease(a, b) - ease(c, d)

        val unroll = ease(30, 62)
        val raise = ease(344, 376)
        val saddle = work.towards(carry, raise, .138)
        val approach = hold(0, 27, 345, 376)
        val inspect = hold(281, 302, 316, 338)
        val stance = bench.local(.0, stand.y - bench.y, -.850 - .071 * inspect)
        val feet = stand.towards(stance, approach)
        val bend = hold(4, 28, 282, 307) + hold(316, 338, 346, 376)
        val stride = .53 * sin(2 * PI * approach)

        // A short recovery after each piercing lets the leather take the stitch. The wider,
        // higher fourth recovery is the transfer between hands rather than a crosswise seam.
        val lastStroke = strokes.indexOfLast { it <= t }
        val i = lastStroke.coerceIn(0, strokes.size - 2)
        val travel = ease(strokes[i] + 1, strokes[i + 1] - 1)
        val pull = sin(PI * travel)
        val pass = if (i == 3) pull else .0
        val dip = hold(87, 100, 204, 219) * (1 - pull)
        val crouch = .009 * bend + .011 * dip
        val lean = .120 * bend + .013 * dip + .011 * pass +
            .036 * hold(14, 26, 38, 53) - .046 * hold(204, 222, 276, 289)
        val belt = feet.offset(dy = .796 - crouch)
        fun loop(side: Int) = belt.local(side * .327, .0, .051)
        val draw = ease(80, 100)
        val stow = ease(204, 228)
        val tip = loop(-1).towards(hole(i).towards(hole(i + 1), travel,
            if (i == 3) .207 else .109 + .024 * (i % 2)).local(.0, .0, .051 * pass), draw, .369)
            .towards(loop(1), stow, .369)
            .local(.219 * (sin(PI * stow) - sin(PI * draw)), .0, .0)
        val angle = -4.1 * (holeZ(i) + (holeZ(i + 1) - holeZ(i)) * travel) * (draw - stow)
        fun awl(y: Double) = tip.local(.0, y * cos(angle), y * sin(angle))
        val grip = awl(.195)
        val roll = work.local(.0, .176 + .051 * (1 - unroll), .102 - .239 * unroll)

        val parts = ArrayList<JobPart>(27)
        fun block(key: String, mat: Material, at: JobPoint, w: Double, h: Double, d: Double, pitch: Double = .0) {
            parts.add(JobPart(key, at, mat, w, h, d, yaw, pitch = pitch))
        }
        val wood = Material.DARK_OAK_PLANKS
        val leather = Material.BROWN_TERRACOTTA
        val iron = Material.IRON_BLOCK
        // The pad grows from the back bow towards the horn, progressively hiding the tree.
        val depth = .146 + .366 * unroll
        if (unroll < 1.0) {
            block("tree", wood, work.local(.0, .127, .0), .401, .091, .500)
            val diameter = .087 * (1 - unroll)
            block("hide-roll", Material.ORANGE_TERRACOTTA, roll, .392, diameter, diameter, -2.7 * unroll)
        }
        block("saddle-seat", leather, saddle.local(.0, .128, .256 - depth / 2), .416, .096, depth)
        block("saddle-front", wood, saddle.local(.0, .232, -.240), .448, .144, .096)
        block("saddle-back", wood, saddle.local(.0, .248, .240), .464, .176, .112)
        block("saddle-horn", wood, saddle.local(.0, .360, -.240), .064, .112, .064)
        block("saddle-horn-cap", leather, saddle.local(.0, .414, -.240), .112, .028, .096)
        block("awl-point", iron, awl(.054), .024, .108, .024, angle)
        block("awl-handle", Material.RED_TERRACOTTA, grip, .063, .199, .063, angle)
        block("awl-ferrule", Material.CUT_COPPER, awl(.113), .076, .042, .076, angle)
        // The brass butt remains visible above the closed fist, even with the iron buried in the hide.
        block("awl-butt", Material.GOLD_BLOCK, awl(.325), .084, .068, .084, angle)

        // The loose thread connects the last hole to the tip until the next stroke draws it flat.
        if (t in strokes.first() until strokes.last() && i != 3 && pull > .001) {
            val start = hole(i)
            val delta = tip - start
            val dz = delta.x * s + delta.z * c
            block("thread-$i", Material.YELLOW_TERRACOTTA, start.towards(tip, .5),
                .013, hypot(delta.y, dz), .013, atan2(dz, delta.y))
        }

        // Each iron starts lying flat beside the pad. Pivot around the actual bottom corner of
        // the tread, so neither the rail nor its toe ever cuts into the tabletop while lifted.
        fun side(sign: Int): JobPoint {
            val right = sign < 0
            val name = if (right) "left" else "right" // Legacy carry-* keys use local X, not anatomy.
            val key = if (right) "l" else "r"
            block("belt-loop-$key", wood, loop(sign).offset(dy = .041), .111, .078, .105)
            block("saddle-skirt-$name", leather, saddle.local(.248 * sign, .052, .024), .128, .072, .608)
            val first = if (right) 0 else 4
            val punched = (lastStroke - first + 1).coerceIn(0, 4)
            if (punched > 0) {
                val seam = maxOf(.014, .12 * (punched - 1))
                block("saddle-stitch-$name", Material.YELLOW_TERRACOTTA,
                    saddle.local(.188 * sign, .1808, sign * (seam / 2 - .18)), .0144, .008, seam)
            }
            val fitted = if (right) ease(226, 252) else ease(242, 274)
            val tilt = -.5 * PI * (1 - fitted)
            val flat = -sin(tilt)
            fun ironAt(x: Double, y: Double, z: Double) = saddle.local(
                (x + .083 * flat) * sign, .012 + .058 * flat + (y - .012) * cos(tilt) + z * flat,
                z * cos(tilt) - (y - .012) * flat)
            block("saddle-strap-$name", wood, ironAt(.288, .200, .0), .044, .24, .064, tilt)
            block("saddle-buckle-$name", Material.CUT_COPPER, ironAt(.312, .172, .0), .028, .056, .096, tilt)
            block("saddle-stirrup-$key-front", iron, ironAt(.352, .076, -.044), .028, .128, .028, tilt)
            block("saddle-stirrup-$key-back", iron, ironAt(.352, .076, .044), .028, .128, .028, tilt)
            block("saddle-stirrup-$key-base", iron, ironAt(.352, .026, .0), .028, .028, .116, tilt)
            return ironAt(.354, .223, .063).towards(saddle.local(.382 * sign, .175, .0),
                if (right) ease(246, 252) else ease(268, 274))
        }
        val rightIron = side(-1)
        val leftIron = side(1)
        val look = work.local(.0, .172, .0).towards(roll, hold(3, 21, 61, 80))
            .towards(tip, hold(84, 98, 204, 217)).towards(rightIron, hold(208, 227, 249, 265))
            .towards(leftIron, hold(249, 265, 274, 292))
            .towards(saddle.local(.0, .415, -.24), ease(282, 299))
            .towards(feet.local(.0, 1.30, 1.38), ease(352, 378))
            .local(.0, .071, .084)
        val pose = ScribePose(feet, facing, look, lean = lean, crouch = crouch, stride = stride)
        fun hand(sign: Int, ironGrip: JobPoint): JobPoint {
            val right = sign < 0
            val rest = scribeRestHand(pose, right)
            val palm = roll.local(.161 * sign, .092 + .025 * (1 - unroll), -.068 + .110 * unroll)
            // Both palms touch opposite sides of the handle at the exchange.
            val lateral = (grip.x - work.x) * c - (grip.z - work.z) * s
            val onAwl = grip.local(sign * maxOf(.0, .094 - sign * lateral), .0, .0)
            val tool = if (right) hold(62, 80, 153, 170) else hold(138, 153, 228, 244)
            val fasten = if (right) ease(210, 226) else ease(228, 242)
            // Go around the bows instead of bringing either hand through the horn or her face.
            val outside = .176 * hold(0, 10, 17, 28) +
                if (right) .204 * hold(60, 68, 72, 80) + .022 * hold(211, 217, 219, 225)
                else .110 * hold(228, 233, 238, 244)
            val clearance = if (right) .131 * hold(58, 63, 65, 75) else .055 * hold(228, 233, 236, 243)
            val support = palm.towards(work.local(.184 * sign, .266, -.015), ease(62, 83))
                .towards(ironGrip, fasten, .083)
            return rest.towards(support, ease(0, 30), .362)
                .towards(onAwl, tool, .174)
                .local(sign * (outside + .060 * inspect), .078 * inspect + clearance, -.135 * inspect)
        }
        return ArtisanFrame(pose.copy(right = hand(-1, rightIron), left = hand(1, leftIron)), parts)
    }
}
