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
import kotlin.math.sqrt

/** The two skeletons share a skull, jaw and recoil. Local +Z faces the square. */
internal object PilloryRelic {
    const val DURATION = 16
    const val REST_Y = .30 // Pivot height with the tilted jaw on the ground.
    private const val HEAD_X = -.86
    private const val HEAD_Y = .747
    private const val HEAD_Z = .04
    const val PITCH = -.207
    private val bone = Material.BONE_BLOCK

    fun pivot(feet: Location): Location {
        val yaw = -Math.toRadians(feet.yaw.toDouble())
        return feet.clone().add(HEAD_X * cos(yaw) + HEAD_Z * sin(yaw), HEAD_Y,
            HEAD_Z * cos(yaw) - HEAD_X * sin(yaw))
    }

    fun head(feet: Location): Location = pivot(feet).add(feet.direction.multiply(.278 * cos(PITCH)))
        .add(.0, -.278 * sin(PITCH), .0)

    // Keep the space over the shins, between the legs and above the fallen board clear.
    private val bounds = listOf(
        BoundingBox(-1.16, .40, -.28, -.56, 1.106, .357),
        BoundingBox(-1.33, .0, -.40, -.54, .494, .39),
        BoundingBox(-.575, .102, -.412, -.174, .749, .433),
        BoundingBox(-.20, .018, -.365, .247, .512, .335),
        BoundingBox(-.43, .012, .328, .123, .24, .557),
        BoundingBox(.203, .01, -.354, .853, .422, -.065),
        BoundingBox(.219, .01, .081, .902, .308, .39),
        BoundingBox(.84, .0, -.362, 1.22, .299, -.142),
        BoundingBox(.886, .0, .204, 1.32, .254, .468),
    )

    fun hit(feet: Location, eye: JobPoint, ray: JobPoint, reach: Double, withSkull: Boolean = true) =
        hit(feet, eye, ray, reach, bounds, withSkull)

    // Hands sit inside the real cuffs. Leave the space under the yoke and between the legs open.
    private val standingBounds = listOf(
        BoundingBox(-.29, 1.46, -.14, .29, 2.102, .47),
        BoundingBox(-.28, .65, -.19, .28, 1.46, .265),
        BoundingBox(-.48, .625, -.16, -.28, 1.37, .19),
        BoundingBox(.28, .625, -.16, .48, 1.37, .19),
        BoundingBox(-.32, .0, -.13, -.09, .69, .31),
        BoundingBox(.095, .0, -.225, .335, .69, .17),
    )
    private val festiveBounds = standingBounds + listOf(
        BoundingBox(-.32, 2.01, -.185, .32, 2.354, .46),
        BoundingBox(-.17, 2.354, -.02, .356, 2.498, .39),
        BoundingBox(.28, 2.16, .08, .482, 2.46, .297),
    )

    fun hitStocks(feet: Location, eye: JobPoint, ray: JobPoint, reach: Double, winter: Boolean) =
        hit(feet, eye, ray, reach, if (winter) festiveBounds else standingBounds, true)

    private fun hit(feet: Location, eye: JobPoint, ray: JobPoint, reach: Double,
                    boxes: List<BoundingBox>, withSkull: Boolean): Double? {
        if (!reach.isFinite() || reach <= .0 || ray.dot(ray) !in 1e-12..Double.MAX_VALUE || !eye.dot(eye).isFinite()) return null
        val yaw = Math.toRadians(feet.yaw.toDouble())
        val c = cos(yaw)
        val s = sin(yaw)
        fun local(p: JobPoint) = Vector(p.x * c + p.z * s, p.y, p.z * c - p.x * s)
        val origin = local(eye - feet.jobPoint())
        val direction = local(ray)
        var nearest: Double? = null
        for ((i, box) in boxes.withIndex()) {
            if (i == 0 && !withSkull) continue
            val contact = box.rayTrace(origin, direction, nearest ?: reach) ?: continue
            nearest = contact.hitPosition.distance(origin)
        }
        return nearest
    }

    fun frame(feet: Location, tick: Int, stains: List<PilloryThrow>, withSkull: Boolean = true,
              winter: Boolean = false): List<JobPart> = PilloryModel(feet).apply {
        stocks()
        worldLight = true
        torso()
        limbs()
        if (winter) scarf()
        val marks = stains.takeLast(8)
        if (withSkull) skull(tick.coerceIn(0, DURATION), marks)
        for (i in 1 until marks.size) {
            val mat = marks[i].stain()
            when (i) {
                1 -> box("stain1", mat, -.366, .708, .166, .139, .051, .112, PI / 2, .54)
                2 -> box("stain2", mat, .629, .278, .266, .121, .062, .128, -.21)
                3 -> box("stain3", mat, -.865, .269, .362, .142, .121, .049)
                4 -> box("stain4", mat, .144, .243, .158, .124, .085, .141, -.27)
                5 -> box("stain5", mat, -.102, .549, -.151, .114, .064, .127, PI / 2, .54)
                6 -> box("stain6", mat, -.387, .176, .408, .112, .071, .109, .182)
                7 -> box("stain7", mat, .604, .382, -.228, .128, .06, .117, .37)
            }
        }
    }.parts

    private fun PilloryThrow.stain() = if (this == PilloryThrow.TOMATO) Material.RED_WOOL else Material.SOUL_SOIL

    // This is tied around the collarbone, so the goose still borrows exactly one bare skull.
    private fun PilloryModel.scarf() {
        box("scarf", Material.RED_WOOL, -.57, .587, -.012, .624, .162, .158, PI / 2, .54)
        box("knot", Material.RED_WOOL, -.55, .536, .307, .19, .166, .16, .18)
        box("tassel", Material.RED_WOOL, -.542, .353, .404, .157, .336, .078, .085, -.32)
        box("stripe", Material.WHITE_WOOL, -.534, .255, .437, .161, .057, .082, .085, -.32)
        box("fringe", Material.WHITE_WOOL, -.531, .174, .465, .165, .047, .084, .085, -.32)
    }

    /** Static shoulder board, chain, bound wrists and a slightly bent, uneven stance. */
    fun stocksBody(feet: Location): List<JobPart> = originPilloryFrame(PilloryKind.STOCKS, feet) + PilloryModel(feet, worldLight = true).apply {
        rod("neck", JobPoint(.0, 1.24, -.03), JobPoint(.0, 1.747, .092), .125)
        rod("spine", JobPoint(.0, .658, -.072), JobPoint(.0, 1.25, -.03), .098)
        box("clavicle", bone, .0, 1.206, -.021, .786, .102, .113)
        for (i in 0..2) {
            val span = .51 - i * .052
            val y = 1.109 - i * .111
            box("rib$i", bone, .0, y, .125, span, .063, .071)
            for (side in listOf(-1, 1)) {
                box("arc$i-$side", bone, side * (span / 2 - .034), y, .022, .069, .067, .209)
            }
        }
        box("sternum", bone, .0, 1.01, .145, .067, .312, .068)
        box("pelvis", bone, .0, .683, -.067, .386, .126, .18, .10)
        for (side in listOf(-1, 1)) {
            val x = .369 * side
            rod("arm$side", JobPoint(.331 * side, 1.21, -.02), JobPoint(x, .92, .0), .101)
            box("wrist$side", bone, x, .832, .0, .101, .195, .108)
            box("hand$side", bone, x, .7, .04, .129, .16, .167, side * .14, -.37)
            box("thumb$side", bone, .30 * side, .735, .106, .066, .091, .096, side * .24)
            val knee = if (side < 0) JobPoint(-.202, .389, .128) else JobPoint(.212, .35, -.037)
            val ankle = if (side < 0) JobPoint(-.242, .079, .066) else JobPoint(.234, .079, -.145)
            rod("thigh$side", JobPoint(.151 * side, .655, -.064), knee, .112)
            box("knee$side", bone, knee.x, knee.y, knee.z, .143, .12, .142)
            rod("shin$side", knee, ankle, .087)
            box("toe$side", bone, ankle.x, .054, ankle.z + .069, .153, .108, .309, side * .192)
        }
    }.parts

    fun stocksFace(feet: Location, tick: Int, stains: List<PilloryThrow>, winter: Boolean) = PilloryModel(feet, worldLight = true).apply {
        val marks = stains.takeLast(8)
        skull(tick.coerceIn(0, DURATION), marks, upright = true, winter = winter)
        // Keep the lock and both eye sockets clear as the board accumulates stains.
        for (i in 1 until marks.size) {
            val x = when (i) {
                1 -> .451
                2 -> -.602
                3 -> -.236
                4 -> .211
                5 -> -.407
                6 -> .774
                else -> .0
            }
            val y = if (i == 1 || i == 2 || i == 5 || i == 6) 1.46 else 1.26
            box("stain$i", marks[i].stain(), x, y, .27, .142, .096, .034, .065 * i)
        }
    }.parts

    private fun PilloryModel.stocks() {
        box("stump", timber, -1.05, .189, -.038, .496, .378, .751)
        box("yoke", board, -.769, .308, -.044, .655, .15, 1.128, PI / 2, .421)
        box("splinter", Material.STRIPPED_OAK_WOOD, -.263, .075, -.209, .376, .09, .182, .124)
        box("strap", band, -1.143, .475, -.039, .746, .199, .16, PI / 2, .421)
        box("pin", steel, -1.143, .475, .35, .087, .087, .043)
        box("moss", Material.MOSS_BLOCK, -1.231, .069, .327, .221, .13, .172, .13)
        box("rag", Material.CYAN_WOOL, -.783, .263, .288, .13, .273, .413, PI / 2, .421)
        box("hem", Material.CYAN_TERRACOTTA, -.718, .116, .299, .131, .154, .183, PI / 2, .421)
    }

    private fun PilloryModel.skull(tick: Int, marks: List<PilloryThrow>, upright: Boolean = false, winter: Boolean = false) {
        val decay = 1.0 - tick.toDouble() / DURATION
        val kick = sin(PI * tick / 5) * decay * decay
        val chatter = abs(sin(PI * tick / 4)) * decay
        val x = if (upright) .0 else HEAD_X
        val y = if (upright) 1.804 else HEAD_Y
        val z = if (upright) .135 else HEAD_Z
        val pitch = if (upright) .135 else PITCH
        face(x, y + .078 * kick, z - .09 * kick, pitch - .316 * kick, chatter, marks.firstOrNull(), winter = winter)
    }

    fun detached(pivot: Location, pitch: Double = PITCH, chatter: Double = .0, glow: Int? = null) =
        PilloryModel(pivot, worldLight = true).apply { face(.0, .0, .0, pitch, chatter, null, glow) }.parts

    private fun PilloryModel.face(cx: Double, cy: Double, cz: Double, pitch: Double, chatter: Double,
                                  mark: PilloryThrow?, glow: Int? = null, winter: Boolean = false) {
        val c = cos(pitch)
        val s = sin(pitch)
        fun face(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            box(key, mat, cx + x, cy + c * y - s * z, cz + s * y + c * z,
                w, h, d, tilt = pitch, glow = if (key == "skull") glow else null)
        }
        val dark = Material.BLACK_CONCRETE
        face("skull", bone, .0, .051, -.018, .566, .424, .489)
        face("brow", bone, .0, .164, .246, .552, .154, .089)
        for (side in listOf(-1, 1)) {
            face("eye$side", dark, .129 * side, .013, .236, .166, .137, .044)
            face("cheek$side", bone, .194 * side, -.106, .247, .143, .094, .061)
        }
        face("nose", dark, .0, -.087, .241, .07, .086, .048)
        face("mouth", dark, .0, -.195, .177, .356, .104, .122)
        for (i in 0..3) {
            face("tooth$i", bone, (i - 1.5) * .084, -.167, .258, .061, if (i == 1) .043 else .074, .063)
        }
        face("jaw", bone, .0, -.261 - .084 * chatter, .13 - .04 * chatter, .389, .087, .276)
        if (mark != null) face("stain0", mark.stain(), -.123, .17, .299, .161, .098, .04)
        if (winter) {
            face("brim", Material.WHITE_WOOL, .0, .287, -.012, .636, .112, .562)
            face("cap", Material.RED_WOOL, .0, .423, -.019, .548, .173, .483)
            face("fold", Material.RED_WOOL, .056, .557, -.024, .417, .115, .355)
            face("tip", Material.RED_WOOL, .206, .628, -.016, .301, .094, .207)
            face("curl", Material.RED_WOOL, .347, .566, -.012, .107, .157, .153)
            face("pom", Material.WHITE_WOOL, .396, .452, -.003, .164, .164, .164)
        }
    }

    private fun PilloryModel.torso() {
        rod("spine", JobPoint(-.641, .554, -.037), JobPoint(.139, .102, -.012), .113)
        box("clavicle", bone, -.519, .563, -.026, .639, .109, .118, PI / 2, .54)
        // Three open arches run from the spine around to the raised breastbone.
        for (i in 0..2) {
            val x = -.397 + .14 * i
            val y = .668 - .084 * i
            val span = .482 - .04 * i
            box("rib$i", bone, x, y, -.019, span, .072, .077, PI / 2, .54)
            for (side in listOf(-1, 1)) {
                box("arc$i-$side", bone, x - .054, y - .09, -.019 + side * (span / 2 - .044),
                    .071, .253, .068, PI / 2, .54)
            }
        }
        rod("sternum", JobPoint(-.465, .717, -.019), JobPoint(-.087, .49, -.019), .083)
        box("pelvis", bone, .132, .134, .0, .159, .143, .453)
        for (side in listOf(-1, 1)) box("hip$side", bone, .109, .185, side * .184, .194, .136, .148, side * .29)
    }

    private fun PilloryModel.limbs() {
        for (side in listOf(-1, 1)) {
            val front = side > 0
            val elbow = if (front) JobPoint(-.386, .147, .398) else JobPoint(-.19, .228, -.412)
            val wrist = if (front) JobPoint(.013, .073, .493) else JobPoint(.216, .071, -.39)
            rod("arm$side", JobPoint(-.518, .551, -.027 + side * .293), elbow, .098)
            rod("wrist$side", elbow, wrist, .084)
            val knee = if (front) JobPoint(.625, .235, .253) else JobPoint(.605, .343, -.241)
            val ankle = if (front) JobPoint(1.158, .071, .342) else JobPoint(1.06, .079, -.266)
            rod("thigh$side", JobPoint(.157, .142, side * .163), knee, .108)
            box("knee$side", bone, knee.x, knee.y, knee.z, .139, .127, .138, side * .108)
            rod("shin$side", knee, ankle, .087)
            box("foot$side", bone, ankle.x + .042, .126, ankle.z, .131, .234, .163, side * .141, side * .094)
        }
        box("cuff", band, -.059, .091, .476, .121, .158, .171, -.234)
        box("hand", bone, .072, .063, .491, .171, .099, .14, .21)
        val bend = JobPoint(.39, .061, .7)
        rod("chain", JobPoint(-.049, .083, .535), bend, .538, Material.IRON_CHAIN)
        rod("tail", bend, JobPoint(.85, .061, .606), .538, Material.IRON_CHAIN)
    }

    private fun PilloryModel.rod(key: String, a: JobPoint, b: JobPoint, width: Double, mat: Material = bone) {
        val v = b - a
        box(key, mat, (a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2, width, sqrt(v.dot(v)), width,
            atan2(v.x, v.z), atan2(hypot(v.x, v.z), v.y))
    }
}
