package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** One quiet shift at the left barrel. The two customer mugs stay on their own coasters. */
internal class FairKeeperPour(private val at: Location, private val age: Int) {
    companion object {
        const val END = 198
        private const val STAND = -1.636
        private const val STAND_Z = -.09
        private const val TAP = -.909
        private const val AXLE = .892
        private const val SPOUT = .102
        private const val LIP = .718
    }

    private fun phase(from: Int, to: Int) = ((age - from).toDouble() / (to - from)).coerceIn(.0, 1.0)
    private fun ease(from: Int, to: Int) = phase(from, to).let { it * it * (3 - 2 * it) }
    private val approach = ease(6, 24)
    private val depart = ease(174, 194)
    private val walk = approach - depart
    private val turn = 152 * ease(0, 12) - 62 * ease(14, 26) - 90 * ease(168, END)
    private val axis = -Math.toRadians(at.yaw.toDouble())
    val feet = at.clone().apply {
        val x = -1.5 + (STAND + 1.5) * walk
        val z = .93 + (STAND_Z - .93) * walk
        add(cos(axis) * x + sin(axis) * z, -1.0,
            cos(axis) * z - sin(axis) * x)
        yaw = Location.normalizeYaw(at.yaw - turn.toFloat())
    }
    val lean = .052 * (ease(24, 34) - ease(86, 100)) + .075 * (ease(100, 110) - ease(130, 140))

    // The empty comes forward on the shelf. After wiping up, the far hand puts the full
    // tankard behind the shutter. Swap the contents only while the cupboard is closed.
    private val carry = ease(36, 46) - ease(88, 100)
    private val lift = .09 * (ease(32, 38) - ease(98, 106)) + .039 * (ease(146, 150) - ease(156, 160))
    private val shutter = ease(16, 24) - ease(166, 174)
    private val store = 1 - ease(24, 32) + ease(148, 158)
    private val mug = JobPoint(TAP, FairTavernModel.MUG_Y + lift,
        -.215 + (SPOUT + .215) * carry - .161 * store)
    private val twist = (.48 - .4 * carry) * (1 - store)
    private val grip = mug.offset(dx = -.269 * cos(twist), dz = .269 * sin(twist))
    private val lever = .84 * (ease(46, 54) - ease(78, 86))
    private val knob = JobPoint(-1.178, AXLE - .149 * cos(lever), -.44 + .149 * sin(lever))
    private val fill = if (age >= 180) .0 else phase(50, 86)
    private val surface = mug.offset(dy = -.124 + .28 * fill)
    private val wipe = ease(116, 122) - ease(122, 128) + ease(128, 132) - ease(132, 138)
    private val cloth = JobPoint(-1.059 + (TAP + 1.059) * wipe, .085, .234 + (SPOUT - .234) * wipe)

    fun keeper() = FairTavernModel.keeper(feet, 2 * PI * (approach + depart), pour = this)

    val attention = ease(14, 28) - ease(158, 174)

    // Watch the spout open, the rising liquid, then the wet ring and the cloth moving over it.
    fun focus(): JobPoint? {
        if (attention == .0) return null
        val rim = mug.offset(dy = .133)
        val spout = JobPoint(TAP, LIP, SPOUT)
        val ring = JobPoint(TAP, .065, SPOUT)
        val target = when {
            age < 48 -> blend(rim, spout, ease(34, 46))
            age < 86 -> blend(spout, surface, ease(48, 62))
            age < 108 -> blend(surface, ring, ease(96, 108))
            age < 116 -> blend(ring, cloth, ease(108, 116))
            else -> blend(cloth, rim, ease(138, 150))
        }
        return at.jobPoint().offset(cos(axis) * target.x + sin(axis) * target.z, target.y,
            cos(axis) * target.z - sin(axis) * target.x)
    }

    /** Both hands are keyed to the tools, in the keeper's quarter-turned frame at the barrel. */
    fun arm(model: PilloryModel, side: Int, x: Double, y: Double): Boolean {
        val reach = when {
            side < 0 -> ease(22, 32) - ease(138, 150)
            age < 132 -> ease(34, 46) - ease(88, 100)
            else -> ease(136, 146) - ease(160, 166)
        }
        if (reach <= .0) return false
        val target = when {
            side < 0 -> blend(grip, cloth.offset(dy = .112), ease(108, 116))
            age < 132 -> knob
            else -> grip
        }
        val shoulder = JobPoint(x, y, .0)
        val rest = shoulder.offset(dy = -.48 * cos(.18), dz = .48 * sin(.18))
        val hand = blend(rest, JobPoint(STAND_Z - target.z, 1 + target.y, target.x - STAND), reach)
        val elbow = blend(shoulder, hand, .48).offset(side * .044 * reach, -.10 * reach, -.04 * reach)
        fun sleeve(key: String, a: JobPoint, b: JobPoint, width: Double) {
            val d = b - a
            val mid = blend(a, b, .5)
            model.box("$key$side", Material.SMOOTH_SANDSTONE, mid.x, mid.y, mid.z, width, sqrt(d.dot(d)) + .04,
                width, atan2(d.x, d.z), -atan2(hypot(d.x, d.z), -d.y))
        }
        sleeve("sleeve", shoulder, elbow, .224)
        sleeve("cuff", elbow, blend(elbow, hand, .76), .196)
        model.box("fist$side", Material.WHITE_TERRACOTTA, hand.x, hand.y, hand.z, .19, .192, .182)
        return true
    }

    private fun blend(a: JobPoint, b: JobPoint, t: Double) =
        a.offset((b.x - a.x) * t, (b.y - a.y) * t, (b.z - a.z) * t)

    fun tray(left: Int = FairTavernModel.REFILL, right: Int = FairTavernModel.REFILL) = PilloryModel(at).apply {
        parts += FairTavernModel.tray(at, left, right)
        // Brass tap screwed into the existing barrel face at z = -.57.
        box("boss", band, TAP, AXLE, -.553, .227, .21, .055)
        box("collar", Material.GOLD_BLOCK, TAP, AXLE, -.505, .165, .165, .082)
        box("tap", Material.COPPER_BLOCK, TAP, AXLE, (SPOUT - .46) / 2, .099, .102, SPOUT + .56)
        box("nozzle", Material.GOLD_BLOCK, TAP, (LIP + AXLE) / 2, SPOUT, .126, AXLE - LIP, .126)
        box("spindle", Material.GOLD_BLOCK, -1.034, AXLE, -.44, .329, .071, .074)
        box("valve", band, knob.x, (AXLE + knob.y) / 2, (-.44 + knob.z) / 2, .058, .149, .058, tilt = -lever)
        box("knob", Material.RED_TERRACOTTA, knob.x, knob.y, knob.z, .109, .112, .109)
        box("shelf", timber, -1.02, .031, -.11, .48, .062, .917)
        box("skirt", board, -1.13, -.099, -.213, .26, .198, .46)
        // The side and its top retract together to leave room for the raised sleeve.
        val hood = .558 - .25 * shutter
        box("work-hood", timber, -.702 - hood / 2, .634, -.375, hood, .04, .388)
        val side = .55 - .54 * shutter
        box("side", timber, -.685 - hood, .614 - side / 2, -.375, .034, side, .388)
        tavernHatch("work-hatch", -.97, .527, shutter)
        box("pad", band, TAP, .068, -.215 - .161 * store, .359, .012, .369)
        workingMug()
        if (age in 50..84) {
            val top = surface.y
            val thickness = .061 * minOf(1.0, lever / .65)
            box("stream", Material.YELLOW_CONCRETE, TAP, (LIP + top) / 2, SPOUT, thickness, LIP - top, thickness)
        }
        if (age in 96..104) {
            val fall = phase(98, 104)
            box("drop", Material.YELLOW_CONCRETE, TAP, LIP - .023 - .609 * fall * fall, SPOUT, .051, .067, .052)
        }
        if (age in 106..128) {
            val size = 1 - .86 * ease(118, 128)
            box("wet", Material.YELLOW_TERRACOTTA, TAP, .065, SPOUT, .192 * size, .006, .129 * size)
        }
        box("cloth", Material.LIGHT_BLUE_WOOL, cloth.x, cloth.y, cloth.z, .187, .038, .179, .36 * wipe)
    }.parts

    private fun PilloryModel.workingMug() {
        val (x, y, z) = mug
        val c = cos(twist)
        val s = sin(twist)
        fun piece(key: String, mat: Material, dx: Double, dy: Double, dz: Double, w: Double, h: Double, d: Double) =
            box(key, mat, x + dx * c + dz * s, y + dy, z + dz * c - dx * s, w, h, d, turn = twist)
        // Leave the mouth open and a narrow sight glass between the clay cheeks.
        val clay = Material.ORANGE_TERRACOTTA
        piece("back", clay, .0, .0, -.123, .287, .312, .041)
        piece("window", Material.GLASS, .0, -.008, .135, .125, .249, .016)
        for (i in listOf(-1, 1)) {
            piece("wall$i", clay, .122 * i, .0, .0, .043, .312, .248)
            piece("cheek$i", clay, .103 * i, .0, .123, .081, .312, .041)
            piece("lip$i", Material.GOLD_BLOCK, .134 * i, .133, .0, .041, .042, .309)
            piece("rim$i", Material.GOLD_BLOCK, .0, .133, .134 * i, .23, .042, .041)
        }
        val foam = if (fill == .0) .0 else ease(68, 86)
        for (p in FairTavernModel.mug()) {
            when (p.key) {
                "clay", "lip" -> continue
                "froth", "crest", "spill" -> {
                    if (foam <= .0) continue
                    piece("work-${p.key}", p.material, -p.at.x, p.at.y - .102 * (1 - foam),
                        p.at.z, p.width * foam, p.height * foam, p.depth * foam)
                }
                else -> piece("work-${p.key}", p.material, -p.at.x, p.at.y, p.at.z, p.width, p.height, p.depth)
            }
        }
        if (fill > .0) {
            val h = .28 * fill
            piece("ale", Material.ORANGE_CONCRETE, .0, -.124 + h / 2, .0, .205, h, .215)
            piece("foam-line", Material.WHITE_WOOL, .0, -.123 + h, .0, .212, .022, .219)
        }
    }
}

/** A roll-up shutter leaves the serving board and its sliding coaster at a constant height. */
internal fun PilloryModel.tavernHatch(key: String, x: Double, width: Double, open: Double) {
    val h = .548 - .536 * open
    box(key, board, x, .614 - h / 2, -.181, width, h, .024)
    box("$key-rail", band, x, .614 - h, -.181, width, .022, .028)
}
