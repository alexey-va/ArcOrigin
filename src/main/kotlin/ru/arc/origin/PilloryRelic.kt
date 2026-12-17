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

/** An old pair of stocks has collapsed under the skeleton. Local +Z faces the square. */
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

    fun hit(feet: Location, eye: JobPoint, ray: JobPoint, reach: Double, withSkull: Boolean = true): Double? {
        if (!reach.isFinite() || reach <= .0 || ray.dot(ray) !in 1e-12..Double.MAX_VALUE || !eye.dot(eye).isFinite()) return null
        val yaw = Math.toRadians(feet.yaw.toDouble())
        val c = cos(yaw)
        val s = sin(yaw)
        fun local(p: JobPoint) = Vector(p.x * c + p.z * s, p.y, p.z * c - p.x * s)
        val origin = local(eye - feet.jobPoint())
        val direction = local(ray)
        var nearest: Double? = null
        for ((i, box) in bounds.withIndex()) {
            if (i == 0 && !withSkull) continue
            val contact = box.rayTrace(origin, direction, nearest ?: reach) ?: continue
            nearest = contact.hitPosition.distance(origin)
        }
        return nearest
    }

    fun frame(feet: Location, tick: Int, stains: List<PilloryThrow>, withSkull: Boolean = true): List<JobPart> = PilloryModel(feet).apply {
        stocks()
        torso()
        limbs()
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

    private fun PilloryModel.skull(tick: Int, marks: List<PilloryThrow>) {
        val decay = 1.0 - tick.toDouble() / DURATION
        val kick = sin(PI * tick / 5) * decay * decay
        val chatter = abs(sin(PI * tick / 4)) * decay
        face(HEAD_X, HEAD_Y + .078 * kick, HEAD_Z - .09 * kick, PITCH - .316 * kick, chatter, marks.firstOrNull())
    }

    fun detached(pivot: Location, pitch: Double = PITCH, chatter: Double = .0, glow: Int? = null) =
        PilloryModel(pivot).apply { face(.0, .0, .0, pitch, chatter, null, glow) }.parts

    private fun PilloryModel.face(cx: Double, cy: Double, cz: Double, pitch: Double, chatter: Double,
                                  mark: PilloryThrow?, glow: Int? = null) {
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
