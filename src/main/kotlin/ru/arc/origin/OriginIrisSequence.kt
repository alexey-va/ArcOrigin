package ru.arc.origin

import org.bukkit.Material
import ru.arc.config.Config
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val IRIS_TICKS = 320

/** Offsets are relative to the lectern, so moving the hall moves the complete scene. */
internal class IrisSettings(source: Config, table: JobPoint) {
    val enabled = source.bool("iris.enabled", false)
    val range = source.real("iris.viewer-radius", 10.0).coerceIn(3.0, 12.0)
    val duration = source.int("iris.duration-ticks", IRIS_TICKS).coerceIn(260, 560)
    val cooldown = source.int("iris.cooldown-ticks", 600).coerceIn(100, 7200)
    val home = table.offset(source.real("iris.home-x", -2.95), .0, source.real("iris.home-z", .29))
    val yaw = source.real("iris.home-yaw", -23.0)
    val aisle = table.offset(source.real("iris.aisle-x", -3.48), .0, source.real("iris.aisle-z", 1.77))
    val stand = table.offset(source.real("iris.stand-x", -4.13), .0, source.real("iris.stand-z", 1.085))
    init {
        require(range.isFinite() && yaw.isFinite() && home.near(table, 4.0) &&
            aisle.near(table.offset(-3.48, .0, 1.77), .32) &&
            stand.near(table.offset(-4.13, .0, 1.085), .15)) { "Check iris offsets at the west lectern" }
    }
}

internal data class IrisDeskPose(
    val turn: Double, val leftLift: Double, val rightLift: Double, val sweep: Double,
    val nib: JobPoint, val lean: Double, val tilt: Double, val drawer: Double, val weight: List<JobPart>?,
)

internal data class OriginIrisFrame(val pose: ScribePose, val parts: List<JobPart>)

/** One shared clock drives the loose leaves, writing tip and hands. There are no independent prop flights. */
internal class OriginIrisSequence(private val desk: OriginScribeDesk, private val settings: IrisSettings) {
    private val order = CharmOrder.COURIER // Feather Falling
    private val penAside = desk.center.offset(.767, 1.375, .635)
    private val penEntry = desk.center.offset(.643, 1.577, .116)
    private val leftRest = desk.pagePoint(0, .307, -.480, .126)
    private val apron = desk.center.offset(-.359, 1.038, .875)
    private val nearEdge = desk.center.offset(-.647, .950, .690)
    private val raised = desk.center.offset(.432, .973, .715)

    private fun JobPoint.towards(to: JobPoint, t: Double, lift: Double = .0): JobPoint {
        if (t <= .0) return this
        if (t >= 1.0) return to
        val d = (to - this) * t
        return offset(d.x, d.y + sin(PI * t) * lift, d.z)
    }

    fun frame(tick: Int, reopen: Boolean = false): OriginIrisFrame {
        val age = (IRIS_TICKS.toDouble() * tick / settings.duration).coerceIn(.0, IRIS_TICKS.toDouble())
        fun ramp(start: Int, end: Int) = ((age - start) / (end - start)).coerceIn(.0, 1.0)
        fun ease(start: Int, end: Int) = ramp(start, end).let { it * it * (3 - 2 * it) }
        fun hold(start: Int, inEnd: Int, outStart: Int, end: Int) = ease(start, inEnd) - ease(outStart, end)

        val approach = hold(4, 36, 291, 317)
        val corner = settings.aisle
        // Round the corner in front of the projecting brass pull, then settle at the writing edge.
        val feet = settings.home.towards(corner, approach).towards(corner.towards(settings.stand, approach), approach)
        val low = hold(100, 120, 144, 164)
        val putBack = hold(250, 264, 280, 294)
        val stepBack = hold(241, 260, 273, 293)
        val open = if (reopen) hold(22, 38, 54, 70) else .0
        val press = hold(55, 74, 148, 166)
        val dip = hold(28, 42, 54, 63) + hold(216, 223, 227, 234)
        val close = hold(214, 230, 282, 298)
        val stance = feet.offset(-.30 * (open + close) - .246 * press - .56 * putBack,
            .0, .224 * low + .456 * stepBack + .120 * dip + .132 * hold(145, 161, 168, 182))
        val turn = (if (reopen) 1.0 - ease(38, 54) else .0) + ease(230, 250)
        val leftLift = .875 * hold(66, 82, 84, 96)
        val flutter = .040 * sin(PI * (age - 114) / 12) * hold(114, 122, 154, 166)
        val rightLift = .762 * hold(96, 114, 166, 178) + flutter
        val drawer = .515 * hold(120, 132, 272, 282)
        val pull = desk.drawerPull(drawer).offset(dz = .079)
        val sweep = if (reopen && age <= 38) 3.0 else .77 * ramp(66, 84) + 2.23 * ramp(184, 214)

        // The hand pulls the nib clear before the second leaf rises, keeping the pen in view.
        val line = desk.tipAt(order, 1, sweep)
        val aside = penAside.offset(dy = -.20 * low, dz = .094 * low)
        val nib = when {
            age < 84 -> desk.parkedNib.towards(line, ease(52, 66), .135)
            age < 114 -> line.towards(aside, ease(84, 96), .128)
            age < 184 -> aside.towards(penEntry, ease(172, 179), .036).towards(line, ease(176, 184), .048)
            else -> line.towards(desk.parkedNib, ease(214, 224), .174)
        }
        val writing = hold(52, 66, 214, 224)
        val lastLine = hold(193, 205, 215, 222)
        val tilt = writing * (.795 - .54 * hold(84, 96, 172, 184) - .215 * lastLine)
        val lean = .166 + writing * (-.057 + .088 * cos(sweep * PI) - .202 * lastLine)

        // Take the weight straight up through the opening, rotate its flat foot onto the page,
        // then let the paper and the hand descend together. Never lift it through the desktop.
        val seated = desk.pagePoint(1, .132, -.334, -.0025, rightLift)
        val floor = desk.drawerFloor(drawer)
        val weight = when {
            age < 154 -> floor.towards(apron, ease(142, 154))
            age < 220 -> apron.towards(seated, ease(154, 166), .102)
            age < 242 -> seated.towards(raised, ease(230, 240), .073)
            age < 254 -> raised.towards(apron, ease(242, 254), .026)
            else -> apron.towards(floor, ease(254, 264))
        }
        val onPaper = hold(154, 166, 230, 240)
        val pitch = -PI / 2 + (PI / 2 + OriginScribeDesk.TILT) * onPaper
        val yaw = -(OriginScribeDesk.OPEN + rightLift) * onPaper
        fun above(distance: Double) = weight.offset(distance * sin(yaw), -distance * sin(pitch) * cos(yaw),
            distance * cos(pitch) * cos(yaw))
        val knob = above(.173)
        val weightParts = if (drawer > .0) listOf(
            JobPart("iris-foot", above(.027), Material.GOLD_BLOCK, .238, .184, .054, yaw = yaw, basePitch = pitch),
            JobPart("iris-weight", above(.097), Material.DARK_PRISMARINE, .187, .147, .086, yaw = yaw, basePitch = pitch),
            JobPart("iris-grip", knob, Material.GOLD_BLOCK, .106, .089, .066, yaw = yaw, basePitch = pitch),
        ) else null
        val props = IrisDeskPose(turn, leftLift, rightLift, sweep, nib, lean, tilt, drawer, weightParts)
        val parts = desk.parts(order, CharmStage.DELIVERED, 0, 1, .0, props)

        val pen = parts.first { it.key == "scribe-ferrule" }.at
        // Curl the fingers around the bottom edge instead of passing through the closing board.
        val cover = desk.pagePoint(0, -.095, -.480 - .083 * sin(PI * turn), .096 - .298 * turn, turn = turn)
        val firstLeaf = desk.pagePoint(0, -.063, -.309, .087, leftLift)
        val left = when {
            age < 54 && reopen -> cover
            age < 70 -> if (reopen) cover.towards(leftRest, ease(54, 68)) else leftRest
            age < 96 -> leftRest.towards(firstLeaf, ease(70, 82))
            age < 106 -> firstLeaf.towards(apron, ease(96, 106))
            age < 132 -> apron.offset(dy = -.419 * ease(106, 115)).towards(pull, ease(114, 120))
            age < 142 -> pull.towards(knob, ease(132, 142), .324)
            age < 178 -> knob
            age < 222 -> knob.towards(leftRest, ease(178, 188), .097)
            age < 250 -> leftRest.towards(cover, ease(222, 230))
            else -> cover.towards(nearEdge, ease(250, 264))
        }
        val right = when {
            age < 224 -> pen
            age < 230 -> pen.towards(knob, ease(224, 230), .074)
            age < 264 -> knob
            else -> knob.towards(pull, ease(264, 272), .317)
        }
        val face = settings.yaw + (135.0 - settings.yaw) * ease(0, 38) +
            27 * (open + close) + 15 * press + 130 * ease(283, 298) -
            38 * ease(298, 307) + (133 + settings.yaw) * ease(307, 320)
        val forward = Math.toRadians(face)
        val leanBody = .237 * hold(30, 58, 248, 284) + .180 * low + .268 * putBack - .131 * hold(234, 243, 247, 254)
        val watch = when {
            reopen && age < 54 -> cover.towards(nib, ease(46, 54))
            age < 50 -> desk.book.towards(desk.parkedNib, ease(36, 50))
            age < 96 -> nib.towards(firstLeaf, ease(68, 84))
            age < 144 -> firstLeaf.towards(pull, ease(96, 116)).towards(knob, ease(132, 142))
            age < 218 -> knob.towards(nib, ease(172, 184))
            age < 250 -> nib.towards(cover, ease(218, 228))
            else -> cover.towards(right, ease(250, 261))
        }
        val ahead = stance.offset(-sin(forward), 1.55, cos(forward))
        val pose = ScribePose(stance, face, ahead.towards(watch, hold(18, 38, 282, 303)),
            lean = leanBody, crouch = .263 * (low + putBack), stride = approach * 4 * PI)
        fun hand(point: JobPoint, rightHand: Boolean): JobPoint? {
            val reach = when {
                rightHand -> hold(32, 52, 282, 292)
                reopen -> hold(24, 38, 282, 292)
                else -> hold(42, 66, 282, 292)
            }
            if (reach == .0) return null
            val lift = if (rightHand && age < 52) .235 else .0
            return scribeRestHand(pose, rightHand).towards(point, reach, lift)
        }
        return OriginIrisFrame(pose.copy(right = hand(right, true), left = hand(left, false)), parts)
    }
}
