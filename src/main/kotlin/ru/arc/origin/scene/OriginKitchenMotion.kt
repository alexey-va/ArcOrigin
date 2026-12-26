package ru.arc.origin.scene

import org.bukkit.Material
import ru.arc.origin.ArtisanFrame
import ru.arc.origin.JobPart
import ru.arc.origin.JobPoint
import ru.arc.origin.ScribePose
import ru.arc.origin.offset
import ru.arc.origin.scribeRestHand
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal data class KitchenFrame(val yaw: Double, val pitch: Double, val grip: JobPoint, val parts: List<JobPart>)

/** South-facing counter. Points are the actual top of the andesite and smoker, in world space. */
internal class OriginKitchenMotion(
    val board: JobPoint,
    val pot: JobPoint,
    val feet: JobPoint,
    val chop: Int,
    val scrape: Int,
    val change: Int,
    val stir: Int,
    val taste: Int,
) {
    val cuts = (1..4).map { it * chop }
    val push = cuts.last() + chop / 2
    val swept = push + scrape
    val pickedUp = swept + change
    val scoop = pickedUp + stir
    val sip = scoop + taste / 2
    val end = scoop + taste
    private val deck = board.y + .188
    private val stock = pot.y + .141
    private val cutPitch = 20 + Math.toDegrees(asin((feet.y + 1.29 - deck - .084) / .48))

    // Vanilla's raised right arm pivots at (-5,2,0) model pixels. With the empty
    // spyglass model the wrist follows head pitch (110°) and turns inwards by 15°.
    private fun grip(yaw: Double, pitch: Double): JobPoint {
        val angle = Math.toRadians(110 - pitch)
        val side = -.35 + .48 * sin(angle) * sin(PI / 12)
        val forward = .015 + .48 * sin(angle) * cos(PI / 12)
        return feet.offset(side * cos(yaw) - forward * sin(yaw), 1.29 - .48 * cos(angle),
            side * sin(yaw) + forward * cos(yaw))
    }

    private fun cutYaw(x: Double, pitch: Double): Double {
        val dx = x - feet.x
        val dz = board.z - feet.z
        val side = grip(.0, pitch).x - feet.x
        return atan2(-dx, dz) + asin(side / hypot(dx, dz))
    }

    /** The right wrist follows the utensil. Brace the board with the other hand, then cup the spoon
     * on the way up. Keep fingers on the near corner, clear of the knife while it sweeps the slices. */
    fun cook(tick: Int, frame: KitchenFrame = frame(tick)): ArtisanFrame {
        fun ease(a: Int, b: Int) = ((tick - a).toDouble() / (b - a)).coerceIn(.0, 1.0).let { it * it * (3 - 2 * it) }
        fun mix(a: JobPoint, b: JobPoint, w: Double) = a - (a - b) * w
        val brace = ease(0, chop) - ease(push, swept)
        val tasteLift = ease(scoop, sip - 4) - ease(sip + 4, end)
        val changeHands = ease(swept + change / 2, pickedUp)
        val blade = frame.parts.first { it.key == "edge" }.at
        val spoon = frame.parts.first { it.key == "spoon" }.at
        val focus = mix(blade, spoon, changeHands)
        val angle = Math.toRadians(frame.yaw)
        val horizon = feet.offset(-sin(angle), 1.56, cos(angle))
        val pose = ScribePose(feet, frame.yaw * .64, mix(focus, horizon, tasteLift),
            right = frame.grip, lean = .08 * brace + .055 * (changeHands - tasteLift),
            crouch = .037 * brace + .042 * tasteLift)
        val hand = mix(scribeRestHand(pose, false), board.offset(.32, .276, -.225), brace)
        return ArtisanFrame(pose.copy(left = mix(hand, spoon.offset(.155, -.139, .069), tasteLift)), frame.parts)
    }

    fun frame(tick: Int): KitchenFrame {
        fun phase(from: Int, to: Int) = ((tick - from).toDouble() / (to - from)).coerceIn(.0, 1.0)
        fun ease(from: Int, to: Int) = phase(from, to).let { it * it * (3 - 2 * it) }
        fun mix(a: Double, b: Double, t: Double) = a + (b - a) * t
        val stroke = (tick / chop).coerceAtMost(3)
        val start = stroke * chop
        val next = start + chop
        val raised = if (tick >= cuts.last()) .0 else
            ease(start, start + chop / 2) - ease(next - chop / 3, next)
        val bladeAt = board.x - .111 + .111 * (maxOf(0, stroke - 1) + if (stroke == 0) .0 else ease(start, start + chop / 2))
        val scrapeX = mix(board.x + .222, pot.x + .203, ease(push, swept))
        val retract = ease(swept, swept + change / 2)
        val reach = ease(swept + change / 2, pickedUp)
        val park = board.x - .080
        val knifeX = if (tick < cuts.last()) bladeAt else mix(scrapeX, park, retract)
        val lift = raised + sin(PI * retract)
        val laidFlat = ease(swept + change / 4, swept + change / 2)
        val restPitch = 20 + Math.toDegrees(asin((feet.y + 1.29 - deck - .032) / .48))
        val knifePitch = mix(cutPitch, restPitch, laidFlat) - 13 * lift
        val knifeYaw = cutYaw(knifeX, knifePitch)
        val knifeGrip = grip(knifeYaw, knifePitch)
        val turn = PI / 2 + 4 * PI * phase(pickedUp, scoop)
        val sipWeight = ease(scoop, scoop + taste * 2 / 5) - ease(scoop + taste * 3 / 5, end)
        val spoonYaw = Math.toRadians(mix(33 + 13 * sin(turn) - 8 * cos(turn), -28.0, sipWeight))
        val spoonPitch = mix(16 - 4 * sin(turn), 8.0, sipWeight)
        val yaw = mix(knifeYaw, spoonYaw, reach)
        val pitch = mix(knifePitch, spoonPitch, reach) - 8 * sin(PI * reach)
        val wrist = grip(yaw, pitch)
        val parts = buildList {
            // The lip of the butcher block projects just over the pot rim. No uphill jump.
            add(JobPart("base", board.offset(.012, .062, .0), Material.STRIPPED_SPRUCE_WOOD, .82, .124, .556))
            add(JobPart("board", board.offset(.0, .156, .0), Material.STRIPPED_BIRCH_WOOD, .94, .064, .606))
            add(JobPart("pot", pot.offset(dy = .09), Material.CAULDRON, .56, .18, .56))
            add(JobPart("broth", pot.offset(dy = .119), Material.YELLOW_TERRACOTTA, .423, .044, .423))
            for (i in listOf(-1, 1)) {
                add(JobPart("ear-$i", pot.offset(.0, .144, .293 * i), Material.POLISHED_DEEPSLATE, .19, .053, .083))
            }
            // One tapered root. Each cut opens a new gap without replacing an earlier slice.
            for (i in cuts.indices) {
                val diameter = .068 + i * .021
                val gaps = (i..3).sumOf { ease(cuts[it], cuts[it] + chop / 3) }
                val unpushed = board.x - .1665 + i * .111 - .041 * gaps
                val front = scrapeX - .013 - (3.5 - i) * .111
                val x = if (tick < push) unpushed else minOf(unpushed, front)
                val spill = ((pot.x + .209 - x) / .071).coerceIn(.0, 1.0)
                val sink = ease(swept, pickedUp)
                val spring = sin(PI * ease(cuts[i], cuts[i] + chop / 3))
                val flank = if (i % 2 == 0) -1 else 1
                val centre = JobPoint(maxOf(x, pot.x - .137 + .073 * i),
                    mix(deck + diameter / 2 + .024 * spring, stock - .008 - .064 * sink, spill * spill),
                    board.z + flank * (.012 * gaps + .048 * spill))
                add(JobPart("carrot-$i", centre, Material.ORANGE_CONCRETE, .111, diameter, diameter,
                    yaw = flank * (.025 * gaps + .53 * spill)))
            }
            // The green top stays on the board after the last cut.
            val detached = ease(cuts.last(), push)
            for (i in listOf(-1, 1)) {
                add(JobPart("leaf-$i", JobPoint(board.x + .298 + .043 * detached, deck + .029,
                    board.z + i * .033), if (i == 1) Material.GREEN_WOOL else Material.LIME_TERRACOTTA,
                    .154, .058, .042, i * .35))
            }
            // All blade pieces rotate about the same wrist. At impact the lower edge is exactly on the board.
            val tilt = -.19 * lift
            fun knife(key: String, mat: Material, z: Double, h: Double, w: Double, height: Double, d: Double) {
                // Local X runs along the blade, so the final quarter turn lays it flat on the wood.
                val roll = laidFlat * PI / 2
                val side = h * sin(roll)
                val up = h * cos(roll)
                val forward = z * cos(knifeYaw) + side * sin(knifeYaw)
                val at = knifeGrip.offset(-z * sin(knifeYaw) + side * cos(knifeYaw),
                    up * cos(tilt) - forward * sin(tilt), up * sin(tilt) + forward * cos(tilt))
                add(JobPart(key, at, mat, d, height, w, PI / 2 - knifeYaw, pitch = roll, basePitch = tilt))
            }
            knife("grip", Material.DARK_OAK_PLANKS, .054, .0, .057, .055, .266)
            knife("bolster", Material.CUT_COPPER, .187, .0, .066, .063, .032)
            knife("blade", Material.IRON_BLOCK, .402, -.016, .029, .094, .398)
            knife("edge", Material.SMOOTH_QUARTZ, .402, -.0735, .020, .021, .398)

            // The spoon rests inside the pot until the hand reaches its shaft. The bowl clears the rim
            // on both passes and travels around the wrist, keeping the handle out of the chef's face.
            val spoonGrip = grip(spoonYaw, spoonPitch)
            val mouth = feet.offset(-.262 * sin(spoonYaw), 1.482, .262 * cos(spoonYaw))
            val inPot = pot.offset(.106 * sin(turn), stock - pot.y - .012, .103 * cos(turn))
            val arc = sin(PI * sipWeight)
            val bowl = inPot - (inPot - mouth) * sipWeight
            val cup = bowl.offset(-.15 * arc, .197 * arc, -.071 * arc)
            val axis = spoonGrip - cup
            val unit = axis * (1.0 / sqrt(axis.dot(axis)))
            val heading = atan2(unit.x, unit.z)
            val angle = -asin(unit.y)
            add(JobPart("shaft", cup - unit * -.414, Material.STRIPPED_DARK_OAK_WOOD,
                .037, .037, .772, heading, pitch = angle))
            add(JobPart("spoon", cup, Material.STRIPPED_OAK_WOOD, .113, .046, .146, heading))
            if (tick < sip) {
                val level = 1 - ease(sip - 4, sip)
                add(JobPart("sip", cup.offset(dy = .022 + .006 * level), Material.YELLOW_TERRACOTTA,
                    .084 * level, .013 * level, .106 * level, heading))
            }
        }
        return KitchenFrame(Math.toDegrees(yaw), pitch, wrist, parts)
    }
}
