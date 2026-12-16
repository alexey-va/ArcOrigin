package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI

/**
 * On the oak floor against the window and the stair post. +Z is the open aisle.
 * The short return runs down the stairs' side, leaving the inside corner for the player.
 * All planes share the same origin, including the copper press and the engraved rail.
 */
internal class OriginCharmsBench(private val origin: JobPoint) {
    companion object {
        const val BOOK_SIZE = .84
        const val INK_SCALE = .48f
        const val BAY_WIDTH = 1.20
        const val MAT_PITCH = -1.03
        private const val BOOK_Y = 1.803
        private const val BOOK_Z = -.440
        private const val RAIL_FRONT = -.346
        private const val DIE_Y = 1.501
        private const val PRESS_X = 1.424
        private const val PRESS_Z = 1.318

        // TextDisplay anchors at the lower edge. Keep the ink flush with the solid wood.
        fun inscription(book: JobPoint) = book.offset(dy = 2.214 - BOOK_Y, dz = RAIL_FRONT + .006 - BOOK_Z)
    }

    private fun at(x: Double, y: Double, z: Double) = origin.offset(x, y, z)
    val bays = List(3) { at(-.108 + (it - 1) * BAY_WIDTH, BOOK_Y, BOOK_Z) }
    val lapis = at(PRESS_X, 1.245, PRESS_Z)
    val left = at(-1.305, 1.196, .252)
    val work = at(-.108, 1.196, .252)
    val output = at(-.108, 1.03, -.145)

    fun facesReader(eye: JobPoint) = eye.z > origin.z + .85 && eye.x in (origin.x - 2.72)..(origin.x + .88)

    /** The carcass is installed once, never once per player or per animation frame. */
    val furniture: List<JobPart> = buildList {
        fun block(key: String, mat: Material, x: Double, y: Double, z: Double,
                  w: Double, h: Double, d: Double, tilt: Double = 0.0) {
            add(JobPart(key, at(x, y, z), mat, w, h, d, pitch = tilt))
        }
        val walnut = Material.DARK_OAK_PLANKS
        val oak = Material.SPRUCE_PLANKS
        val brass = Material.GOLD_BLOCK
        val blue = Material.DARK_PRISMARINE
        val copper = Material.CUT_COPPER

        // 4.20 blocks of worktop run along the window. Keep the centre open for the reader.
        block("counter", oak, .0, .839, -.03, 4.20, .142, 1.50)
        block("trim", walnut, .0, .782, .71, 4.21, .078, .041)
        block("shelves", Material.BOOKSHELF, -1.32, .432, -.058, 1.22, .71, 1.292)
        block("skirt", walnut, -1.32, .06, -.056, 1.372, .12, 1.348)
        block("back", walnut, .622, .388, -.642, 2.62, .776, .132)
        block("brace", oak, .189, .205, -.396, 1.775, .105, .128)
        for (side in listOf(-1, 1)) {
            block("leg$side", walnut, -1.32 + side * .657, .388, -.033, .144, .776, 1.341)
        }

        // The wing steps in just short of the oak screen at x=48.8125. Drawers open into the L.
        block("corner", walnut, PRESS_X, .390, .024, .881, .78, 1.377)
        block("return", oak, PRESS_X, .839, 1.791, .998, .142, 2.142)
        block("bank", walnut, PRESS_X, .390, 1.73, .881, .78, 2.065)
        block("toe", oak, PRESS_X, .06, 1.73, .939, .12, 2.120)
        for (i in 0..1) {
            block("drawer$i", blue, .963, .29 + .32 * i, 1.67, .052, .268, 1.88)
            block("pull$i", brass, .906, .29 + .32 * i, 1.67, .072, .057, .245)
        }
        block("edge", walnut, PRESS_X, .782, 2.85, 1.006, .078, .041)

        // Each book sits on the ledge between two uprights. Lettering shares one flush rail.
        block("case", blue, -.108, 1.611, -.648, 3.678, 1.402, .177)
        block("ledge", oak, -.108, 1.173, -.502, 3.69, .526, .475)
        block("lip", brass, -.108, 1.449, -.292, 3.69, .042, .061)
        for (i in 0..3) {
            val x = -.108 + (i - 1.5) * BAY_WIDTH
            block("rib$i", walnut, x, BOOK_Y, -.493, .078, .734, .313)
        }
        block("rail", walnut, -.108, 2.300, -.541, 3.712, .26, (RAIL_FRONT + .541) * 2)
        block("fillet", brass, -.108, 2.439, -.514, 3.77, .032, .422)
        block("crown", oak, -.108, 2.496, -.514, 3.837, .084, .502)

        // A book and the customer's item lie flat against matching sloped pads.
        for ((key, p) in listOf("reading" to left, "work" to work)) {
            val x = p.x - origin.x
            block("$key-base", walnut, x, .948, .117, .866, .076, .605)
            block("$key-rest", walnut, x, 1.104, -.029, .79, .252, .118)
            block("$key-pad", if (key == "work") Material.CYAN_TERRACOTTA else Material.PURPLE_WOOL,
                x, 1.143, .22, .869, .062, .776, PI / 2 + MAT_PITCH)
            block("$key-rim", copper, x, .968, .581, .888, .116, .062)
        }

        // Copper frame and handle. The die travels over a single lapis stone on the brass plate.
        block("platen", walnut, PRESS_X, .978, PRESS_Z, .861, .136, .917)
        block("anvil", brass, PRESS_X, 1.063, PRESS_Z, .645, .036, .616)
        block("spine", copper, PRESS_X, 1.379, PRESS_Z - .368, .31, .68, .169)
        block("head", blue, PRESS_X, 1.689, PRESS_Z - .125, .499, .123, .66)
        block("handle", copper, PRESS_X, 1.801, PRESS_Z - .125, .152, .113, .147)
        block("bar", brass, PRESS_X, 1.875, PRESS_Z - .125, .753, .058, .078)
        block("knob", Material.RED_TERRACOTTA, PRESS_X + .363, 1.875, PRESS_Z - .125, .13, .14, .147)
    }

    fun ram(travel: Double): List<JobPart> {
        val depth = .350 * travel
        return listOf(
            JobPart("screw", at(PRESS_X, 1.588 - depth / 2, PRESS_Z), Material.IRON_BLOCK, .151, .174 + depth, .151),
            JobPart("die", at(PRESS_X, DIE_Y - depth, PRESS_Z), Material.CUT_COPPER, .584, .092, .491),
        )
    }

    fun crystal(scale: Double = 1.0, active: Boolean = false) =
        JobPart("lapis", lapis.offset(dy = -.164 * (1 - scale)), Material.LAPIS_LAZULI, .438,
            height = .438 * scale, yaw = -.78, target = if (active) CHARM_LAPIS else null, fixed = true,
            glow = if (active) 0x85cbff else null)

    val idle = bays.mapIndexed { slot, pos ->
        JobPart("book$slot", pos, Material.ENCHANTED_BOOK, BOOK_SIZE, fixed = true)
    } + ram(.0) + crystal()
}
