package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private fun smithEase(t: Int, from: Int, to: Int): Double {
    val n = ((t - from).toDouble() / (to - from)).coerceIn(.0, 1.0)
    return n * n * (3 - 2 * n)
}

private fun JobPoint.blend(to: JobPoint, n: Double, lift: Double = .0): JobPoint {
    if (n <= .0) return this
    if (n >= 1.0) return to
    val diff = (to - this) * n
    return offset(diff.x, diff.y + lift * sin(PI * n), diff.z)
}

/** The local axes are the actual Y-X rotation of the rendered block, not its bounding box. */
private data class SmithPlane(val origin: JobPoint, val yaw: Double, val pitch: Double = .0) {
    fun point(x: Double, y: Double, z: Double): JobPoint {
        val depth = z * cos(pitch) + y * sin(pitch)
        return origin.offset(x * cos(yaw) + depth * sin(yaw), y * cos(pitch) - z * sin(pitch),
            depth * cos(yaw) - x * sin(yaw))
    }
}

// All three jobs draw the fist back to the shoulder. Bow the path out from the cheek
// and let the elbow drive the downswing before the head of the hammer catches up.
internal fun smithHammerGrip(contact: JobPoint, feet: JobPoint, yaw: Double, lift: Double, drive: Double): JobPoint {
    if (lift <= .0) return contact
    val raised = SmithPlane(feet, yaw).point(-.494, 1.862, .027)
    val arc = sin(PI * lift)
    return SmithPlane(contact.blend(raised, lift), yaw).point(-.060 * arc, .090 * arc + .098 * drive * (1 - lift), .055 * arc + .099 * drive)
}

/** X runs along the tongs, Z across the anvil. The fixed jaw is also the pivot of the folded strip. */
private class SmithClasp(val tongs: SmithPlane, t: Int) {
    val strip = tongs.copy(origin = tongs.point(.0, -.056, .0),
        pitch = tongs.pitch - .56 + .30 * smithEase(t, 64, 66) + .26 * smithEase(t, 86, 88))
    val height = .112 - .049 * smithEase(t, 112, 114) - .031 * smithEase(t, 130, 132)
    val diameter = .076 * sqrt(.112 / height)
    val lip = strip.point(.45, .046, .402)
    val stud = strip.point(.45, .046 + height, .198)
    val target = lip.blend(stud, smithEase(t, 91, 104))
}

/** Doran closes a bent clasp with two heavy strokes, peens its copper stud and checks both edges. */
internal class OriginSmithSequence(val stand: JobPoint, val bench: JobPoint) : ArtisanSequence {
    override val duration = 200
    private val direction = atan2(bench.x - stand.x, bench.z - stand.z)
    private val reach = hypot(bench.x - stand.x, bench.z - stand.z)
    private val step = (reach - 1.105).coerceIn(.0, .72)
    // At Edgar's closer stance the handle passes beside his cheek on the way down.
    private val gripYaw = direction + .740 + ((1.105 - reach) * 1.4).coerceIn(.0, .14)
    // The clasp stands high above the anvil. Seat the shaft at an angle in
    // the head so the knuckles stay low and the striking face stays level.
    private val rake = .30
    private val rise = .467 * sin(rake) + .052
    private val run = .467 * cos(rake)
    private val work = SmithPlane(bench, direction)
    private val seated = SmithPlane(work.point(.182, .110, -.498), direction - PI / 2)
    override val cues = listOf(64, 86, 112, 130).mapIndexed { index, tick ->
        val at = SmithClasp(seated, tick).target
        ArtisanCue(tick, at, .76f + .17f * index) {
            if (index < 2) Sound.BLOCK_ANVIL_LAND else Sound.BLOCK_ANVIL_USE
        }
    }

    private val blows = listOf(
        ForgeBlow(46, 56, 64, 1.0), ForgeBlow(66, 78, 86, .84),
        ForgeBlow(88, 104, 112, .70), ForgeBlow(114, 122, 130, .47),
    )

    override fun frame(tick: Int): ArtisanFrame {
        val t = tick.coerceIn(0, duration)
        fun hold(a: Int, b: Int, c: Int, d: Int) = smithEase(t, a, b) - smithEase(t, c, d)
        val lift = blows.sumOf { it.lift(t) } + .23 * hold(132, 138, 142, 152)
        val drive = blows.sumOf { it.drive(t) }
        val load = lift - .17 * drive
        val approach = hold(0, 16, 182, 200)
        val feet = SmithPlane(stand, direction).point(.0, .0, step * approach)
        val belt = SmithPlane(feet, direction)
        val working = hold(14, 44, 136, 158)
        val examine = hold(138, 152, 162, 178)
        val lean = .15 * working - .282 * load + .055 * examine
        val body = ScribePose(feet, -Math.toDegrees(direction) + 20 * load - 9 * examine, bench,
            lean = lean, crouch = (.048 * working - .073 * load).coerceAtLeast(.0),
            stride = (step * 2.45).coerceAtMost(1.38) * sin(PI * approach))
        val leftDraw = hold(18, 30, 178, 190)
        val leftTurn = hold(30, 48, 160, 178)
        val leftBelt = belt.point(.385, .91 + .264 * leftDraw, -.086 + .62 * leftDraw)
        val raised = work.point(.182 + .14 * examine, .110 + .282 * examine, -.498 - .04 * examine)
        val left = scribeRestHand(body, false).blend(leftBelt, hold(10, 18, 190, 198))
            .blend(raised, leftTurn, .097)
        val tip = .39 * hold(140, 152, 154, 164) - .26 * hold(154, 164, 166, 176)
        // Draw outwards on either side of the elbows before turning both tools towards the anvil.
        val stock = SmithClasp(SmithPlane(left, seated.yaw + 1.24 * (1 - leftTurn) - .17 * examine, tip), t)

        // At zero lift the centre of the polished striking face coincides with the changing metal surface.
        val aim = gripYaw + .083 * smithEase(t, 91, 104)
        val target = SmithPlane(stock.target, aim).point(.0, .162 - rise, -run)
        val wrist = smithHammerGrip(target, feet, direction, lift, drive)
            .offset(.0, .030 * lift - .087 * drive * (1 - lift), .0)
        val rightDraw = hold(28, 40, 154, 166)
        val rightTurn = hold(40, 56, 136, 154)
        val rightBelt = belt.point(-.398, .93 + .268 * rightDraw, -.087 + .652 * rightDraw)
        val right = scribeRestHand(body, true).blend(rightBelt, hold(20, 28, 166, 176))
            .blend(wrist, rightTurn, .127)
        val angle = .86 * blows.sumOf { it.angle(t) } + .137 * drive + .40 * hold(132, 138, 142, 152)
        val tool = SmithHammer(right, aim + .40 * drive - .68 * (aim - direction) * lift - (1.23 + aim - direction) * (1 - rightTurn),
            -angle * rightTurn - .37 * sin(PI * rightTurn), (.77 - .48 * lift) * rightTurn)
        // Lead the hand as it comes out of the belt.
        val drawPoint = SmithPlane(left, direction).point(-.125, .12, .48)
        val gaze = bench.blend(drawPoint, hold(6, 18, 26, 44) + hold(162, 178, 182, 194))
            .blend(stock.target, hold(30, 46, 162, 180))
        return ArtisanFrame(body.copy(look = gaze, left = left, right = right,
            smith = if (rightTurn > .0) SmithStance(direction, load, rightTurn) else null), buildList {
            if (leftDraw > .0) clasp(stock, leftDraw)
            if (rightDraw > .0) hammer(tool, rightDraw)
            for (cue in cues) {
                val age = t - cue.tick
                if (age !in 1..8) continue
                val f = age / 9.0
                val spark = SmithPlane(cue.at, direction)
                for (i in -1..1) {
                    val point = spark.point(i * f * .38, f * (1 - f) * (1.14 + i * .24), f * (.39 - i * .085))
                    val size = .043 * (1 - f)
                    add(JobPart("spark-$i", point, if (i == 0) Material.OCHRE_FROGLIGHT else Material.ORANGE_CONCRETE,
                        size, size * 1.8, size, direction, pitch = f * PI))
                }
            }
        })
    }

    // Reveal each tool lengthwise from the belt, grip first. Neither the jaws nor the head change thickness.
    private fun MutableList<JobPart>.clasp(stock: SmithClasp, draw: Double) {
        val edge = -.070 + .62 * draw
        fun part(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
                 plane: SmithPlane = stock.tongs) {
            val width = minOf(w, edge - x + w / 2)
            if (width > .001) add(JobPart(key, plane.point(x + (width - w) / 2, y, z), mat,
                width, h, d, plane.yaw, pitch = plane.pitch))
        }
        part("tongs-grip", Material.DARK_OAK_PLANKS, .0, .0, .0, .14, .086, .11)
        part("jaw-left", Material.POLISHED_BLACKSTONE, .237, .0, -.029, .422, .040, .035)
        part("jaw-right", Material.POLISHED_BLACKSTONE, .237, .0, .029, .422, .040, .035)
        part("pivot", Material.COPPER_BLOCK, .282, .0, .0, .063, .064, .101)
        part("heel", Material.COPPER_BLOCK, .45, -.012, .0, .082, .075, .085)
        part("base", Material.POLISHED_DEEPSLATE, .45, -.083, .184, .194, .054, .468)
        part("strap", Material.IRON_BLOCK, .45, .023, .201, .158, .046, .402, stock.strip)
        part("rivet", Material.CUT_COPPER, .45, .046 + stock.height / 2, .198,
            stock.diameter, stock.height, stock.diameter, stock.strip)
    }

    private fun MutableList<JobPart>.hammer(tool: SmithHammer, draw: Double) {
        val edge = -.087 + .652 * draw
        fun part(key: String, mat: Material, y: Double, z: Double, w: Double, h: Double, d: Double,
                 axis: SmithHammer = tool) {
            val depth = minOf(d, edge - z + d / 2)
            if (depth > .001) add(axis.box(key, mat, y, z + (depth - d) / 2, w, h, depth))
        }
        val handle = tool.rakedHandle(rake)
        part("hammer-grip", Material.DARK_OAK_PLANKS, .0, .0, .089, .089, .174, handle)
        part("shaft", Material.SPRUCE_PLANKS, .0, .241, .068, .068, .373, handle)
        part("hammer-collar", Material.CUT_COPPER, .0, .350, .102, .104, .064, handle)
        part("hammer-head", Material.POLISHED_DEEPSLATE, rise, run, .171, .244, .184)
        part("hammer-cap", Material.IRON_BLOCK, rise + .135, run, .141, .033, .143)
        part("hammer-face", Material.IRON_BLOCK, rise - .141, run, .166, .042, .177)
    }
}
