package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Chris checks a waybill, inks his stamp, shows the imprint towards the aisle and files the sheet. */
internal class OriginClerkSequence(val stand: JobPoint, val bench: JobPoint) : ArtisanSequence {
    override val duration = 240
    private val heading = atan2(bench.x - stand.x, bench.z - stand.z)
    private val dx = sin(heading)
    private val dz = cos(heading)

    // At Chris's table +Z faces the customer and -X is the clerk's right hand.
    private fun JobPoint.local(x: Double, y: Double, z: Double) = offset(dz * x + dx * z, y, dz * z - dx * x)

    private val spine = bench.local(.0, .061, -.078)
    private val pad = bench.local(-.421, .045, -.266)
    private val impression = spine.local(-.045, -.016, -.193)
    private val stance = bench.local(.0, stand.y - bench.y, -.895)

    override val cues = listOf(
        ArtisanCue(32, spine, 1.12f) { Sound.ITEM_BOOK_PAGE_TURN },
        ArtisanCue(66, pad, 1.36f) { Sound.BLOCK_WOOD_HIT },
        ArtisanCue(76, pad, 1.21f) { Sound.BLOCK_WOOD_HIT },
        ArtisanCue(96, impression, .80f) { Sound.BLOCK_WOODEN_BUTTON_CLICK_ON },
        ArtisanCue(124, pad, .94f) { Sound.BLOCK_WOOD_HIT },
        ArtisanCue(140, spine, .92f) { Sound.ITEM_BOOK_PAGE_TURN },
        ArtisanCue(214, spine, .84f) { Sound.ITEM_BOOK_PUT },
    )

    private fun JobPoint.towards(to: JobPoint, t: Double, arch: Double = .0): JobPoint {
        if (t <= .0) return this
        if (t >= 1.0) return to
        val d = (to - this) * t
        return offset(d.x, d.y + arch * sin(PI * t), d.z)
    }

    override fun frame(tick: Int): ArtisanFrame {
        val t = tick.coerceIn(0, duration)
        fun ease(a: Int, b: Int) = ((t - a).toDouble() / (b - a)).coerceIn(.0, 1.0).let { it * it * (3 - 2 * it) }
        fun hold(a: Int, b: Int, c: Int, d: Int) = ease(a, b) - ease(c, d)

        // The cover turns away from Chris. The other board then lifts towards the customer on the same spine.
        val open = hold(28, 48, 194, 214)
        val show = hold(138, 152, 166, 180)
        val lid = PI * open
        val page = 1.07 * show
        fun hinge(angle: Double, x: Double, y: Double, z: Double) =
            spine.local(x, y * cos(angle) - z * sin(angle), z * cos(angle) + y * sin(angle))

        // Two lighter taps on the ink, a high wind-up, a short firm press and a slower return.
        val lift = .070 * hold(60, 63, 63, 66) + .105 * hold(66, 71, 71, 76) +
            .164 * hold(76, 88, 90, 96) + .154 * hold(100, 110, 110, 124)
        val die = pad.towards(impression, hold(80, 88, 110, 120)).offset(dy = lift)
        val grip = die.offset(dy = .201)
        val parts = buildList {
            fun leaf(key: String, mat: Material, pitch: Double, x: Double, y: Double, z: Double,
                     w: Double, h: Double, d: Double) {
                add(JobPart(key, hinge(pitch, x, y, z), mat, w, h, d, heading, pitch = pitch))
            }
            val brass = Material.GOLD_BLOCK
            val leather = Material.DARK_PRISMARINE
            add(JobPart("spine", spine.local(.115, .0, .0), Material.WARPED_PLANKS, .666, .041, .036, heading))
            leaf("cover", leather, lid, .115, .031, -.193, .658, .024, .354)
            leaf("strap", Material.BROWN_TERRACOTTA, lid, .313, .050, -.193, .078, .014, .351)
            leaf("clasp", brass, lid, .313, .059, -.281, .100, .004, .066)
            leaf("back", leather, page, .115, -.049, -.193, .658, .024, .354)
            leaf("waybill", Material.SMOOTH_SANDSTONE, page, .115, -.0265, -.193, .617, .021, .324)
            for (i in 0..2) {
                val width = .245 - .052 * i
                leaf("ink-$i", Material.BROWN_TERRACOTTA, page, .076 + width / 2, -.012, -.109 - .068 * i,
                    width, .008, .024)
            }
            // Reveal the ink as the die clears it. Retire it only under the fully closed cover.
            if (t in 102 until 214) {
                leaf("seal", Material.RED_CONCRETE, page, -.045, -.012, -.193, .158, .008, .115)
                leaf("seal-edge", Material.RED_CONCRETE, page, -.045, -.011, -.193, .111, .010, .153)
                leaf("crest", brass, page, -.045, -.003, -.193, .057, .006, .056)
            }
            add(JobPart("well", pad.offset(dy = -.029), Material.DARK_OAK_PLANKS, .267, .032, .249, heading))
            add(JobPart("inkpad", pad.offset(dy = -.0065), Material.RED_WOOL, .233, .013, .213, heading))
            add(JobPart("die", die.offset(dy = .012), Material.RED_TERRACOTTA, .202, .024, .187, heading))
            add(JobPart("rim", die.offset(dy = .041), brass, .219, .034, .201, heading))
            add(JobPart("handle", die.offset(dy = .169), Material.DARK_OAK_PLANKS, .095, .222, .095, heading))
            add(JobPart("knob", die.offset(dy = .307), Material.RED_CONCRETE, .176, .068, .162, heading))
        }

        val step = hold(0, 22, 218, 240)
        val turn = hold(30, 40, 48, 62) + hold(180, 194, 202, 212)
        val press = hold(90, 97, 101, 112)
        // Shift over the supporting hand. The stamping arm now comes down beside the face.
        val shift = hold(70, 84, 112, 126)
        val feet = stand.towards(stance, step).local(.270 * shift + .090 * hold(112, 126, 180, 194), .0, .0)
        val yaw = -Math.toDegrees(heading) + 15 * turn - 4 * shift
        val lean = .010 * step + .339 * turn + .025 * press + .047 * hold(52, 60, 120, 128) + .170 * show - .030 * shift
        val lidGrip = hinge(lid, .426, .031, -.219 + .110 * open).offset(dy = .083)
        val print = hinge(page, -.045, -.016, -.193)
        val ahead = feet.local(.0, 1.57, 1.30)
        val watch = lidGrip.towards(hinge(page, .194, -.016, -.15), hold(40, 50, 180, 193))
            .towards(die, hold(50, 60, 76, 88)).towards(print, hold(76, 88, 172, 182))
            .towards(ahead, hold(138, 151, 166, 178))
        val pose = ScribePose(feet, yaw, ahead.towards(watch, hold(8, 24, 212, 232)),
            lean = lean, crouch = .013 * press, stride = 2 * PI * step + .29 * sin(PI * shift))
        // Slide the thumbs to the very edges while lifting so the player sees the entire imprint.
        val leftEdge = hinge(page, .416 + .041 * show, .057, -.220)
        val rightEdge = hinge(page, -.190 - .042 * show, .057, -.232)
        val pin = hinge(page, .372 + .106 * shift, .075, -.179 - .023 * shift)
        val left = lidGrip.towards(pin, hold(48, 62, 180, 194), .127)
            .towards(leftEdge, hold(124, 138, 180, 188))
        // Release the stem below its cap, then pass behind the parked stamp on the way back.
        val withdraw = ease(180, 194)
        val right = grip.towards(rightEdge, ease(124, 138), .048)
            .towards(bench.local(-.638, .309, -.445), withdraw, .214)
            .local(.0, .0, -.220 * 4 * withdraw * (1 - withdraw))
        fun wrist(isRight: Boolean, to: JobPoint, reach: Double, lift: Double, side: Double) =
            scribeRestHand(pose, isRight).towards(to, reach, lift).local(side * sin(PI * reach), .0, .0)
        return ArtisanFrame(pose.copy(
            right = wrist(true, right, hold(40, 60, 194, 214), if (t < 60) .250 else .120, if (t < 60) -.269 else -.093),
            left = wrist(false, left, hold(8, 28, 214, 234), .236, .080),
        ), parts)
    }
}
