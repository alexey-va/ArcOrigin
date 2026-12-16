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
        const val BOOK_SIZE = .64
        const val MAT_PITCH = -1.03
        private const val BOOK_Y = 1.438
        private const val BOOK_Z = -.346
        private const val RAIL_FRONT = -.267
        private const val SPACING = .746
        private const val DIE_Y = 1.365
        private const val PRESS_X = 1.005
        private const val PRESS_Z = 1.145

        // TextDisplay anchors at the lower edge. Keep the ink flush with the solid wood.
        fun inscription(book: JobPoint) = book.offset(dy = 1.764 - BOOK_Y, dz = RAIL_FRONT + .006 - BOOK_Z)
    }

    private fun at(x: Double, y: Double, z: Double) = origin.offset(x, y, z)
    val bays = List(3) { at(.098 + (it - 1) * SPACING, BOOK_Y, BOOK_Z) }
    val lapis = at(PRESS_X, 1.163, PRESS_Z)
    val left = at(-.6, 1.118, .207)
    val work = at(.137, 1.118, .207)
    val output = at(.137, .98, -.075)

    fun facesReader(eye: JobPoint) = eye.z > origin.z + .68 && eye.x in (origin.x - 2.45)..(origin.x + .59)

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

        // Both wings stand on bare oak, clear of the runner in the middle of the hall.
        block("shelves", Material.BOOKSHELF, .116, .442, -.086, 2.238, .71, .98)
        block("skirt", walnut, .116, .06, -.086, 2.30, .12, 1.036)
        block("counter", oak, .116, .839, -.066, 2.49, .142, 1.19)
        block("trim", walnut, .116, .782, .526, 2.495, .072, .029)
        block("corner", walnut, 1.005, .391, .235, .594, .782, .54)
        block("return", oak, 1.005, .839, 1.288, .712, .142, 1.518)
        block("bank", walnut, 1.005, .390, 1.275, .605, .78, 1.407)
        block("toe", oak, 1.005, .06, 1.275, .657, .12, 1.461)
        for (i in 0..1) {
            block("drawer$i", blue, .686, .29 + .32 * i, 1.275, .044, .272, 1.247)
            block("pull$i", brass, .642, .29 + .32 * i, 1.275, .048, .052, .197)
        }
        for (side in listOf(-1, 1)) {
            val x = .116 + side * 1.128
            block("leg$side", walnut, x, .388, -.076, .152, .776, 1.088)
        }

        // Raised, divided book rests on a dark backing. The top rail is a real label surface.
        block("case", blue, .098, 1.383, -.545, 2.286, .946, .159)
        block("ledge", oak, .098, 1.033, -.412, 2.292, .246, .434)
        block("lip", brass, .098, 1.168, -.221, 2.28, .039, .05)
        for (i in 0..3) {
            val x = .098 + (i - 1.5) * SPACING
            block("rib$i", walnut, x, 1.44, -.41, .048, .568, .275)
        }
        block("rail", walnut, .098, 1.818, -.45, 2.29, .188, (RAIL_FRONT + .45) * 2)
        block("fillet", brass, .098, 1.919, -.436, 2.32, .024, .376)
        block("crown", oak, .098, 1.963, -.436, 2.39, .065, .43)

        // The two sloped pads on the desktop support the chosen volume and the customer's item.
        for ((key, p) in listOf("reading" to left, "work" to work)) {
            val x = p.x - origin.x
            block("$key-base", walnut, x, .943, .093, .608, .066, .37)
            block("$key-rest", walnut, x, 1.053, .003, .561, .166, .076)
            block("$key-pad", if (key == "work") Material.PURPLE_WOOL else Material.CYAN_TERRACOTTA,
                x, 1.071, .179, .596, .044, .542, PI / 2 + MAT_PITCH)
            block("$key-rim", copper, x, .949, .427, .61, .078, .04)
        }

        // A small C-frame press on the return. The ram engages the lapis at the start of the cast.
        block("platen", walnut, PRESS_X, .956, PRESS_Z, .62, .092, .642)
        block("anvil", brass, PRESS_X, 1.014, PRESS_Z, .485, .026, .43)
        block("spine", copper, PRESS_X, 1.255, .891, .222, .516, .134)
        block("head", blue, PRESS_X, 1.512, 1.046, .362, .093, .488)
        block("handle", copper, PRESS_X, 1.603, 1.046, .108, .089, .108)
        block("bar", brass, PRESS_X, 1.659, 1.046, .53, .044, .05)
        block("knob", Material.RED_TERRACOTTA, PRESS_X + .263, 1.659, 1.046, .095, .104, .108)
        block("edge", walnut, PRESS_X, .782, 2.042, .716, .072, .029)
    }

    fun ram(travel: Double): List<JobPart> {
        val depth = .269 * travel
        return listOf(
            JobPart("screw", at(PRESS_X, 1.428 - depth / 2, PRESS_Z), Material.IRON_BLOCK, .104, .14 + depth, .104),
            JobPart("die", at(PRESS_X, DIE_Y - depth, PRESS_Z), Material.CUT_COPPER, .414, .074, .338),
        )
    }

    fun crystal(scale: Double = 1.0, active: Boolean = false) =
        JobPart("lapis", lapis.offset(dy = -.136 * (1 - scale)), Material.LAPIS_LAZULI, .366,
            height = .366 * scale, yaw = -.77, target = if (active) CHARM_LAPIS else null, fixed = true,
            glow = if (active) 0x85cbff else null)

    val idle = bays.mapIndexed { slot, pos ->
        JobPart("book$slot", pos, Material.ENCHANTED_BOOK, BOOK_SIZE, fixed = true)
    } + ram(.0) + crystal()
}
