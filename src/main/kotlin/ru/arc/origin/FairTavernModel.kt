package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** +Z faces the room. The tray sits on the two existing barrels, clear of the aisle. */
internal object FairTavernModel {
    const val MUG_X = .36
    const val MUG_Y = .252
    private val cup = PilloryModel(Location(null, .0, .0, .0)).apply {
        box("clay", Material.ORANGE_TERRACOTTA, .0, .0, .0, .287, .312, .287)
        box("foot", band, .0, -.151, .0, .306, .054, .306)
        box("lip", Material.GOLD_BLOCK, .0, .133, .0, .309, .042, .309)
        // A brass loop stays legible against the dark grain of the stacked barrels.
        for (i in listOf(-1, 1)) box("lug$i", Material.GOLD_BLOCK, .198, i * .093, .0, .122, .051, .068)
        box("handle", Material.GOLD_BLOCK, .269, .0, .0, .055, .238, .074)
        box("froth", Material.WHITE_WOOL, .0, .178, .0, .317, .062, .312)
        box("crest", Material.SNOW_BLOCK, -.035, .218, -.014, .173, .074, .174)
        box("spill", Material.SNOW_BLOCK, -.081, .134, .155, .069, .124, .041)
    }.parts

    fun mug(): List<JobPart> = cup

    // Same camera-space centre as PilloryCarry's personal view, even when looking up or down.
    // Pull it back for a point-blank throw so it cannot start on the far side of the target.
    fun release(eye: Location, rightHand: Boolean, distance: Double): JobPoint {
        val yaw = Math.toRadians(eye.yaw.toDouble())
        val pitch = Math.toRadians(eye.pitch.toDouble())
        val right = if (rightHand) .43 else -.43
        val ahead = .94 * cos(pitch) - .30 * sin(pitch)
        val scale = (distance * .65 / .94).coerceIn(.0, 1.0)
        return eye.jobPoint().offset(
            (-ahead * sin(yaw) - right * cos(yaw)) * scale,
            (-.94 * sin(pitch) - .30 * cos(pitch)) * scale,
            (ahead * cos(yaw) - right * sin(yaw)) * scale,
        )
    }

    /** Intersect the actual rotated sleeves, cap, face and body in the last displayed pose. */
    fun hit(parts: List<JobPart>, eye: Location, reach: Double): Double? {
        val start = eye.toVector()
        val ray = eye.direction
        var nearest: Double? = null
        for (p in parts) {
            val inverse = p.rotation().conjugate()
            val origin = inverse.transform(start.clone().subtract(Vector(p.at.x, p.at.y, p.at.z)).toVector3f())
            val direction = inverse.transform(ray.toVector3f())
            val box = BoundingBox(-p.width / 2, -p.height / 2, -p.depth / 2, p.width / 2, p.height / 2, p.depth / 2)
            val local = Vector.fromJOML(origin)
            val result = box.rayTrace(local, Vector.fromJOML(direction), nearest ?: reach) ?: continue
            nearest = local.distance(result.hitPosition)
        }
        return nearest
    }

    fun touches(parts: List<JobPart>, at: JobPoint) = parts.any { p ->
        val d = at - p.at
        val local = p.rotation().conjugate().transform(Vector3f(d.x.toFloat(), d.y.toFloat(), d.z.toFloat()))
        abs(local.x) <= p.width / 2 + .15 && abs(local.y) <= p.height / 2 + .15 && abs(local.z) <= p.depth / 2 + .15
    }

    fun tray(at: Location, left: Boolean = true, right: Boolean = true) = PilloryModel(at).apply {
        box("tray", timber, .0, .031, .0, 1.56, .062, .697)
        for (side in listOf(-1, 1)) {
            box("edge$side", board, .0, .074, .324 * side, 1.545, .058, .047)
            box("grip$side", Material.GOLD_BLOCK, .782 * side, .076, .0, .074, .093, .264)
            box("mat$side", Material.CYAN_TERRACOTTA, MUG_X * side, .068, .0, .401, .012, .4)
            if (side < 0 && !left || side > 0 && !right) continue
            for (p in cup) {
                box("mug$side-${p.key}", p.material,
                    side * (MUG_X + p.at.x), MUG_Y + p.at.y, p.at.z, p.width, p.height, p.depth,
                    glow = if (p.key == "clay" || p.key == "handle") OriginJobFocus.NEXT else null)
            }
        }
    }.parts

    const val RELEASE = 22
    const val SETTLED = 32

    // Lift beside the head, hold the mug high for a beat, snap forward and follow through.
    private fun throwAngle(age: Int) = when {
        age < 8 -> .18
        age < 16 -> .18 + 2.64 * (age - 8) / 8
        age < RELEASE - 2 -> 2.82 - .88 * (age - 16) / 4
        age < RELEASE -> 1.94 // Finish the two-tick display interpolation before release.
        else -> 1.94 - 1.76 * (age - RELEASE) / (SETTLED - RELEASE)
    }

    fun returnFrom(feet: Location): JobPoint {
        val yaw = -Math.toRadians(feet.yaw.toDouble())
        val angle = throwAngle(RELEASE)
        val ahead = .48 * sin(angle)
        return feet.jobPoint().offset(-.652 * cos(yaw) + ahead * sin(yaw), 1.141 - .48 * cos(angle),
            .652 * sin(yaw) + ahead * cos(yaw))
    }

    @JvmOverloads
    fun keeper(feet: Location, stride: Double = .0, anger: Double = .0, broom: Double = .0, sweep: Double = .0,
               replyAge: Int = -1) =
        PilloryModel(feet).apply {
            val skin = Material.WHITE_TERRACOTTA
            val linen = Material.SMOOTH_SANDSTONE
            val step = sin(stride)
            val bob = .038 * abs(step) + .043 * anger
            val recoil = if (replyAge in 0..8) sin(PI * replyAge / 8) else .0
            val lean = .052 * anger + .079 * sweep - .158 * recoil
            box("waistcoat", Material.RED_TERRACOTTA, .0, .923 + bob, .0, .566, .622, .399)
            box("apron", linen, .0, .803 + bob, .213, .447, .687, .048)
            box("belt", timber, .0, .771 + bob, .018, .585, .091, .456)
            box("buckle", Material.GOLD_BLOCK, .0, .771 + bob, .256, .133, .104, .03)
            for (i in listOf(-1, 1)) {
                val kick = step * i
                val up = .109 * maxOf(.0, kick)
                box("leg$i", Material.GRAY_WOOL, i * .137, .382 + up / 2, kick * .113,
                    .224, .519, .224, tilt = -.474 * kick)
                box("boot$i", timber, i * .137, .091 + up, .038 + kick * .226, .244, .182, .319)
                val reach = if (i == 1) broom else .0
                val throwing = i == -1 && replyAge in 0 until SETTLED
                val angle = if (throwing) throwAngle(replyAge)
                    else .18 + (.46 * kick + anger * .97) * (1 - reach) + reach * (.87 + .37 * sweep)
                val armX = .383 * i
                val shoulderY = if (throwing) 1.141 else 1.141 + bob
                box("sleeve$i", linen, armX, shoulderY - .19 * cos(angle), .19 * sin(angle),
                    .22, .442, .244, tilt = -angle)
                val y = shoulderY - .48 * cos(angle)
                val z = .48 * sin(angle)
                box("fist$i", skin, armX, y, z, .198, .206, .202, tilt = -angle)
                if (throwing && replyAge in 8 until RELEASE) {
                    for (p in cup) box("return-${p.key}", p.material, armX - .269 + p.at.x, y + p.at.y,
                        z + p.at.z, p.width, p.height, p.depth)
                }
                if (reach > .0) brush(armX, y, z, reach, sweep)
            }
            val face = 1.479 + bob
            box("head", skin, .0, face, lean, .531, .503, .487)
            box("hair", timber, .0, face + .032, lean - .136, .562, .369, .26)
            box("cap", Material.RED_WOOL, .0, face + .269, lean - .022, .594, .171, .558)
            if (replyAge in 0 until SETTLED) {
                box("suds", Material.WHITE_WOOL, -.064, face + .379, lean + .129, .348, .093, .284)
                box("drip", Material.SNOW_BLOCK, -.15, face + .29, lean + .271, .091, .197, .053)
            }
            box("hatband", Material.RED_TERRACOTTA, .0, face + .18, lean, .612, .084, .568)
            box("mouth", Material.BLACK_TERRACOTTA, .0, face - .169, lean + .247, .152, .039 + .113 * anger, .028)
            for (i in listOf(-1, 1)) {
                box("eye$i", Material.BLACK_CONCRETE, i * .129, face + .037, lean + .246, .068, .072, .023)
                box("brow$i", timber, i * .128, face + .109 - .031 * anger, lean + .261,
                    .038, .041, .149, PI / 2, -i * (.05 + .32 * anger))
                box("whisker$i", Material.BROWN_WOOL, i * .098, face - .098, lean + .272,
                    .102, .084, .209, PI / 2, i * (.223 - .14 * anger))
            }
            box("nose", Material.TERRACOTTA, .0, face - .02, lean + .274, .134, .146, .161)
        }.parts

    // Pivot every section on the fist. The spread straw lifts and cuts across the runner's path.
    private fun PilloryModel.brush(x: Double, y: Double, z: Double, size: Double, sweep: Double) {
        val turn = .413 - 1.37 * sweep
        val lift = .733 + .752 * sweep
        fun section(key: String, mat: Material, along: Double, w: Double, h: Double, d: Double) {
            val run = along * size * sin(lift)
            box(key, mat, x + run * sin(turn), y - along * size * cos(lift), z + run * cos(turn),
                w * size, h * size, d * size, turn, -lift)
        }
        section("stick", board, .125, .074, 1.304, .074)
        section("broom", Material.HAY_BLOCK, .85, .293, .278, .161)
        section("binding", band, .79, .331, .063, .183)
        section("bristles", Material.HAY_BLOCK, 1.008, .472, .192, .189)
    }

    /** Local to the head joint, leaving a gap over the eyes even with a helmet. */
    val foam = PilloryModel(Location(null, .0, .0, .0)).apply {
        box("lather", Material.WHITE_WOOL, .0, .505, .0, .553, .124, .544)
        box("curl", Material.SNOW_BLOCK, -.091, .584, -.024, .274, .129, .331)
        box("puff", Material.SNOW_BLOCK, .138, .558, .107, .184, .097, .206)
        box("drip", Material.SNOW_BLOCK, -.183, .43, .258, .096, .157, .067)
        box("tail", Material.WHITE_WOOL, .246, .411, -.09, .084, .208, .135)
    }.parts
}

/** The last complete mug gets its interpolation tick before the shards and foam appear. */
internal class FairTavernFlight @JvmOverloads constructor(
    private val from: JobPoint, landing: JobPoint, val returning: Boolean = false,
) {
    var impact = landing
        private set
    private val delta = impact - from
    private val distance = sqrt(delta.dot(delta))
    private val yaw = if (returning) atan2(delta.x, delta.z) else atan2(-delta.x, -delta.z)
    private val ticks = (distance * 1.65).roundToInt().coerceIn(if (returning) 11 else 5, 18)
    var hitTick = ticks + 1
        private set
    var blocked = false
        private set

    fun stop(age: Int, at: JobPoint) {
        hitTick = age + 1
        impact = at
        blocked = true
    }

    fun center(age: Int): JobPoint {
        if (age >= hitTick - 1) return impact
        val t = (age.toDouble() / ticks).coerceIn(.0, 1.0)
        return from.offset(delta.x * t, delta.y * t + 4 * t * (1 - t) * (.22 + .069 * distance), delta.z * t)
    }

    fun frame(age: Int): List<JobPart> {
        if (age >= hitTick) return burst(age - hitTick)
        val pitch = -PI * 1.41 * age / ticks
        val at = center(age)
        val c = cos(yaw)
        val s = sin(yaw)
        return FairTavernModel.mug().map { part ->
            val (x, y, z) = part.at
            val ahead = sin(pitch) * y + cos(pitch) * z
            part.copy(at = at.offset(c * x + s * ahead, cos(pitch) * y - sin(pitch) * z, c * ahead - s * x),
                yaw = yaw, pitch = pitch)
        }
    }

    private fun burst(age: Int): List<JobPart> {
        if (age >= 10) return emptyList()
        val t = (age + 1) / 11.0
        return List(9) { i ->
            val froth = i % 2 == 0
            val turn = i * 2 * PI / 9
            val spread = (.61 + .078 * (i % 3)) * t
            val y = (.53 + .15 * (i % 3)) * t - (if (froth) .82 else 1.57) * t * t
            val p = impact.offset(spread * cos(turn), y, spread * sin(turn))
            val size = .106 * (1 - .83 * t)
            JobPart("chip$i", p, if (froth) Material.SNOW_BLOCK else Material.ORANGE_TERRACOTTA,
                size, if (froth) size else size * 1.51, if (froth) size else size * .46, turn, pitch = t * PI * 2)
        }
    }
}
