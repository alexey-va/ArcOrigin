package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** +Z is the way out. The back sill stays on the ground as the cabin falls away from the rider. */
internal object FairPrivyModel {
    const val RELEASE = 6
    const val LAND = 17
    const val THUD = 19
    const val RESET = 60
    const val EXIT = 1.86
    const val RIDING_OFFSET = .60
    const val KNOB = 1.255
    private const val BACK = -.765
    private const val HINGE = -.60
    private const val FRONT = .79

    // The marker is .60 above a riding player's feet. From LAND on the avatar stands on the floor.
    fun rider(tip: Int): JobPoint {
        if (tip >= LAND) return JobPoint(.0, .0, EXIT)
        val t = ((tip - RELEASE).toDouble() / (LAND - RELEASE)).coerceIn(.0, 1.0)
        return JobPoint(.0, RIDING_OFFSET + (.065 + 1.28 * t) * (1 - t), -.18 + (EXIT + .18) * t)
    }

    private fun ease(value: Double): Double {
        val t = value.coerceIn(.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    private fun tilt(tip: Int): Double {
        val fall = ((tip - RELEASE).toDouble() / (THUD - RELEASE)).coerceIn(.0, 1.0)
        val rebound = .113 * (ease((tip - THUD) / 2.0) - ease((tip - THUD - 2) / 4.0))
        val settle = .039 * (ease((tip - 49) / 2.0) - ease((tip - 51) / 3.0))
        return -PI / 2 * (fall * fall - ease((tip - 31) / 18.0)) + rebound - settle
    }

    /** Door 1 is open, 0 latched. During a prank the same clock drives the leaf, cabin and passenger. */
    fun frame(at: Location, door: Double, tip: Int): List<JobPart> = PilloryModel(at).apply {
        val free = tip == RESET || tip == 0 && door == 1.0
        val latched = tip == 0 && door == .0
        val pitch = tilt(tip)
        val c = cos(pitch)
        val s = sin(pitch)
        fun part(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
                 turn: Double = .0, lit: Boolean = false) {
            box(key, mat, x, c * y - s * (z - BACK), BACK + s * y + c * (z - BACK),
                w, h, d, turn, pitch, if (lit) OriginJobFocus.NEXT else null)
        }

        part("sill", timber, .0, .068, .0, 1.666, .136, -2 * BACK)
        for (side in listOf(-1, 1)) {
            for (end in listOf(-1, 1)) {
                part("post$side-$end", timber, side * .714, 1.217, end * .637, .196, 2.186, .212)
            }
            part("wall$side", Material.SPRUCE_PLANKS, side * .714, 1.161, .0, .119, 2.066, 1.084)
            part("tie$side", board, side * .731, 2.255, .0, .157, .125, 1.078)
        }
        part("back", Material.SPRUCE_PLANKS, .0, 1.16, -.659, 1.244, 2.054, .115)
        part("lintel", board, .0, 2.242, .641, 1.246, .126, .177)
        // A stepped copper roof. Its rear edge is flush with the skid for the second point of contact.
        part("eaves", timber, .0, 2.359, .084, 1.837, .116, 1.698)
        part("tiles", Material.WEATHERED_CUT_COPPER, .0, 2.47, .071, 1.934, .112, 1.66)
        part("ridge", Material.WEATHERED_CUT_COPPER, .0, 2.587, .077, 1.28, .126, 1.621)
        part("cap", Material.OXIDIZED_CUT_COPPER, .0, 2.691, .08, .594, .095, 1.566)

        part("box", board, .0, .394, -.261, 1.176, .525, .667)
        part("seat", Material.STRIPPED_OAK_WOOD, .0, .707, -.18, 1.196, .116, .734, lit = free)
        part("hole", Material.BLACK_CONCRETE, .0, .771, -.18, .488, .02, .44)
        part("hole-rim", Material.BLACK_CONCRETE, .0, .768, -.18, .601, .021, .264)
        part("roll-pin", steel, .552, 1.267, .179, .251, .072, .072)
        part("paper", Material.WHITE_WOOL, .542, 1.267, .179, .174, .221, .224)
        part("sheet", Material.WHITE_CONCRETE, .542, 1.102, .284, .155, .235, .032)

        // The leaf reaches local Z before the cabin tips. Both then rotate about the same rear edge.
        val wide = 1.89
        val angle = when {
            tip == 0 -> wide * ease(door)
            tip <= RELEASE -> PI / 2 * ease(tip.toDouble() / RELEASE)
            else -> PI / 2 + (wide - PI / 2) * ease((tip - 54) / 6.0)
        }
        fun leaf(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            val across = x - HINGE
            part(key, mat, HINGE + cos(angle) * across - sin(angle) * z, y,
                FRONT + sin(angle) * across + cos(angle) * z, d, h, w, PI / 2 - angle)
        }

        val oak = Material.STRIPPED_OAK_WOOD
        leaf("door", oak, .0, .841, .0, 1.188, 1.342, .095)
        leaf("brow", oak, .0, 2.055, .0, 1.188, .194, .095)
        // Leave the heart open so the seated player can see out.
        for (side in listOf(-1, 1)) {
            fun jamb(key: String, gap: Double, low: Double, high: Double) {
                leaf("heart-$key$side", oak, side * (.594 + gap) / 2, (low + high) / 2,
                    .0, .594 - gap, high - low, .095)
            }
            jamb("tip", .059, 1.512, 1.601)
            jamb("step", .161, 1.601, 1.69)
            jamb("bow", .265, 1.69, 1.874)
            jamb("crown", .218, 1.874, 1.958)
        }
        leaf("heart-cleft", oak, .0, 1.916, .0, .105, .084, .095)
        for (y in listOf(.375, 1.378)) {
            part("hinge$y", band, HINGE, y, FRONT, .112, .241, .123)
            leaf("strap$y", band, -.364, y, .064, .458, .113, .056)
            leaf("stud$y", steel, -.19, y, .102, .059, .061, .031)
        }
        leaf("spindle", band, .383, KNOB, .0, .092, .114, .239)
        leaf("handle", Material.GOLD_BLOCK, .383, KNOB, .13, .179, .162, .086)
        leaf("knob", Material.GOLD_BLOCK, .383, KNOB, -.13, .179, .162, .086)

        // The red plunger lives on the fixed jamb, clear of the moving handle.
        part("socket", band, .757, 1.16, .761, .304, .388, .114)
        part("bezel", if (latched) Material.GOLD_BLOCK else steel, .757, 1.16, .836, .27, .315, .064)
        val push = if (latched) .085 else .0
        part("plunger", if (latched || tip in 1 until RESET) Material.RED_CONCRETE else board,
            .757, 1.16, .872 + push, .228, .24, .182, lit = latched)
    }.parts

    fun flies(eye: Location, tick: Int, key: String): List<JobPart> =
        PilloryModel(eye.clone().apply { yaw = 0f }).apply {
            repeat(3) { i ->
                val a = i * 2 * PI / 3 + tick * .144 + .28 * sin(tick * .29 + i)
                val r = .55 + .07 * sin(2 * a + i)
                val y = .34 + .145 * sin(3 * a + i)
                val x = r * cos(a)
                val z = r * sin(a)
                box("fly-$key-$i", Material.BLACK_CONCRETE, x, y, z, .058, .057, .094, -a)
                box("wings-$key-$i", Material.LIGHT_GRAY_CONCRETE, x, y + .031, z,
                    .144, .018, .046, -a, .38 * sin(tick * .92 + i))
            }
        }.parts
}
