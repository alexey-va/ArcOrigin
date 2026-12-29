package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.joml.Quaterniond
import org.joml.Vector3d
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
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

    fun tray(at: Location, left: Boolean = true, right: Boolean = true) =
        tray(at, if (left) REFILL else 0, if (right) REFILL else 0)

    const val REFILL = 24

    // Two independent serving hatches keep the game moving during a chase.
    fun tray(at: Location, left: Int, right: Int) = PilloryModel(at).apply {
        box("tray", timber, .0, .031, -.11, 1.56, .062, .917)
        box("edge", board, .0, .074, .324, 1.545, .058, .047)
        box("grip", Material.GOLD_BLOCK, .782, .076, .0, .074, .093, .264)
        box("hood", timber, .021, .634, -.375, 1.447, .04, .388)
        for (i in -1..1) box("jamb$i", timber, i * .708, .338, -.38, .032, .552, .374)
        for (side in listOf(-1, 1)) {
            val age = if (side < 0) left else right
            val open = minOf((age - 4.0) / 4, (REFILL - age) / 4.0, 1.0).coerceIn(.0, 1.0)
            tavernHatch("hatch$side", .354 * side, .68, open)
            val travel = ((age - 8.0) / 12).coerceIn(.0, 1.0)
            val z = -.376 * (1 - travel * travel * (3 - 2 * travel))
            val mat = if (age < 4) -.376 * age / 4 else z
            box("mat$side", Material.CYAN_TERRACOTTA, MUG_X * side, .068, mat, .401, .012, .36)
            if (age < 4) continue
            for (p in cup) {
                box("mug$side-${p.key}", p.material,
                    side * (MUG_X + p.at.x), MUG_Y + p.at.y, z + p.at.z, p.width, p.height, p.depth,
                    glow = if (age >= REFILL && (p.key == "clay" || p.key == "handle")) OriginJobFocus.NEXT else null)
            }
        }
    }.parts

    const val RELEASE = 22
    const val SETTLED = 32
    private const val EYE_HEIGHT = .037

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
               replyAge: Int = -1, pour: FairKeeperPour? = null, eyes: JobPoint? = null, previousHead: JobPart? = null) =
        PilloryModel(feet, worldLight = true).apply {
            val skin = Material.WHITE_TERRACOTTA
            val linen = Material.SMOOTH_SANDSTONE
            val step = sin(stride)
            val bob = .038 * abs(step) + .043 * anger
            val recoil = if (replyAge in 0..8) sin(PI * replyAge / 8) else .0
            val lean = .052 * anger + .079 * sweep - .158 * recoil + (pour?.lean ?: .0)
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
                if (pour?.arm(this, i, armX, shoulderY) == true) continue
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
            val head = parts.size
            val face = 1.479 + bob - (pour?.lean ?: .0) * .46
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
                box("eye$i", Material.BLACK_CONCRETE, i * .129, face + EYE_HEIGHT, lean + .246, .068, .072, .023)
                box("brow$i", timber, i * .128, face + .109 - .031 * anger, lean + .261,
                    .038, .041, .149, PI / 2, -i * (.05 + .32 * anger))
                box("whisker$i", Material.BROWN_WOOL, i * .098, face - .098, lean + .272,
                    .102, .084, .209, PI / 2, i * (.223 - .14 * anger))
            }
            box("nose", Material.TERRACOTTA, .0, face - .02, lean + .274, .134, .146, .161)
            look(parts, head, pour?.focus() ?: eyes, pour?.attention ?: 1.0, previousHead)
        }.parts

    private fun look(parts: MutableList<JobPart>, first: Int, target: JobPoint?, weight: Double, previous: JobPart?) {
        if (target == null && previous == null) return
        val head = parts[first]
        fun relative(yaw: Double) = atan2(sin(yaw - head.yaw), cos(yaw - head.yaw))
        var turn = .0
        var pitch = .0
        if (target != null) {
            val d = target - head.at
            val horizontal = hypot(d.x, d.z)
            val distance = hypot(horizontal, d.y)
            if (horizontal > .001) turn = relative(atan2(d.x, d.z)).coerceIn(-1.05, 1.05) * weight
            // The eye line sits above the pivot. Its forward offset is already on the sight ray.
            if (distance > EYE_HEIGHT) {
                pitch = (atan2(-d.y, horizontal) + asin(EYE_HEIGHT / distance)).coerceIn(-.49, .85) * weight
            }
        }
        // A guest may change or walk away mid-pour. Continue from the last displayed two-tick pose.
        if (previous != null) {
            val last = relative(previous.yaw)
            turn = turn.coerceIn(last - .48, last + .48).coerceIn(-1.05, 1.05)
            pitch = pitch.coerceIn(previous.pitch - .16, previous.pitch + .16)
        }
        if (turn == .0 && pitch == .0) return
        val yaw = head.yaw + turn
        val rotation = Quaterniond().rotationY(yaw).rotateX(pitch).rotateY(-head.yaw)
        val offset = Vector3d()
        for (i in first until parts.size) {
            val p = parts[i]
            val d = p.at - head.at
            rotation.transform(offset.set(d.x, d.y, d.z))
            val center = head.at.offset(offset.x, offset.y, offset.z)
            parts[i] = if (p.yaw == head.yaw) {
                p.copy(at = center, yaw = yaw, pitch = pitch + p.pitch)
            } else {
                // Brows and whiskers run across the face. Factor their rotated axes into JobPart's X-Y-X order.
                val q = Quaterniond(rotation).rotateY(p.yaw)
                val sum = atan2(q.x, q.w)
                val difference = atan2(q.z, q.y)
                p.copy(at = center, basePitch = sum + difference, yaw = 2 * atan2(hypot(q.y, q.z), hypot(q.w, q.x)),
                    pitch = sum - difference + p.pitch)
            }
        }
    }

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
    /** The cap is authored about the native neck, 0.18 below the centre of a half-block head. */
    fun seatedFoam(head: JobPart) = foam.map { part ->
        part.copy(at = head.localPoint(part.at.x, part.at.y - .18, part.at.z),
            yaw = head.yaw, pitch = head.pitch, basePitch = head.basePitch)
    }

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
    private var surface: BlockFace? = null, loft: Double = .0,
) {
    // Keep the last complete mug and its fragments on the exposed side of the block.
    private fun exposed(at: JobPoint) = surface?.let { at.offset(it.modX * .17, it.modY * .17, it.modZ * .17) } ?: at

    var impact = exposed(landing)
        private set
    private val delta = impact - from
    private val distance = sqrt(delta.dot(delta))
    private val yaw = if (returning) atan2(delta.x, delta.z) else atan2(-delta.x, -delta.z)
    // Speed up the player's toss without shortening the window for dodging the keeper's reply.
    private val ticks = if (returning) (distance * 1.65 + loft * 2.5).roundToInt().coerceIn(11, 30)
        else (distance * 1.4 + loft * 2.1).roundToInt().coerceIn(4, 26)
    private val lift = .22 + .069 * distance + loft
    private var overshoot: JobPoint? = null
    var hitTick = ticks + 1
        private set
    var blocked = false
        private set

    fun stop(age: Int, at: JobPoint, face: BlockFace? = null) {
        hitTick = age + 1
        surface = face
        impact = exposed(at)
        blocked = true
    }

    /** A dodged shot keeps its forward momentum for a short fall, with no second launch. */
    fun fall(floor: Double, bounds: BoundingBox): Boolean {
        if (blocked || impact.y <= floor + .17) return false
        val past = impact
        val forward = past - center(ticks - 1)
        val ray = Vector(forward.x, .0, forward.z)
        val origin = Vector(past.x, past.y, past.z)
        val run = if (ray.lengthSquared() < 1e-8) .0 else {
            val edge = bounds.rayTrace(origin, ray, ray.length() * 3)
            edge?.hitPosition?.distance(origin)?.div(ray.length()) ?: 3.0
        }
        overshoot = past
        stop(ticks + 6, JobPoint(past.x + forward.x * run, floor, past.z + forward.z * run), BlockFace.UP)
        return true
    }

    fun center(age: Int): JobPoint {
        if (age >= hitTick - 1) return impact
        val past = overshoot
        if (past != null && age >= ticks) {
            val t = (age - ticks) / 6.0
            val run = t * (2 - t)
            return past.offset((impact.x - past.x) * run, (impact.y - past.y) * t * t, (impact.z - past.z) * run)
        }
        val t = (age.toDouble() / ticks).coerceIn(.0, 1.0)
        return from.offset(delta.x * t, delta.y * t + 4 * t * (1 - t) * lift, delta.z * t)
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
        val splash = if (surface == null) (1 - age / 4.0).coerceAtLeast(.0) else .0
        return List(9) { i ->
            val froth = i % 2 == 0
            val turn = i * 2 * PI / 9
            val spread = (.61 + .078 * (i % 3)) * t * (1 + .48 * splash)
            val y = (.53 + .15 * (i % 3)) * t - (if (froth) .82 else 1.57) * t * t
            val x = spread * cos(turn)
            val z = spread * sin(turn)
            val p = surface?.let {
                val inward = (x * it.modX + y * it.modY + z * it.modZ).coerceAtMost(.0)
                impact.offset(x - it.modX * inward * 1.5, y - it.modY * inward * 1.5, z - it.modZ * inward * 1.5)
            } ?: impact.offset(x, y, z)
            val size = (.106 + (if (froth) .036 else .017) * splash) * (1 - .83 * t)
            JobPart("chip$i", p, if (froth) Material.SNOW_BLOCK else Material.ORANGE_TERRACOTTA,
                size, if (froth) size else size * 1.51, if (froth) size else size * .46, turn, pitch = t * PI * 2)
        }
    }
}
