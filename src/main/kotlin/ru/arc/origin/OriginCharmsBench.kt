package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * On the oak floor against the window and the stair post. +Z is the open aisle.
 * The short return runs down the stairs' side, leaving the inside corner for the player.
 * All planes share the same origin, including the copper press and the engraved rail.
 */
internal class OriginCharmsBench(private val origin: JobPoint) {
    companion object {
        const val BOOK_SIZE = .515
        const val INK_SCALE = .48f
        const val BAY_WIDTH = 1.20
        const val MAT_PITCH = -1.03
        private const val BOOK_Y = 1.803
        private const val BOOK_Z = -.440
        private const val RAIL_FRONT = -.346
        private const val DIE_Y = 1.435
        private const val PRESS_X = 1.424
        private const val PRESS_Z = 1.161

        // TextDisplay anchors at the lower edge. Keep the ink flush with the solid wood.
        fun inscription(book: JobPoint) = book.offset(dy = 2.214 - BOOK_Y, dz = RAIL_FRONT + .006 - BOOK_Z)
    }

    private fun at(x: Double, y: Double, z: Double) = origin.offset(x, y, z)
    val bays = List(3) { at(-.108 + (it - 1) * BAY_WIDTH, BOOK_Y, BOOK_Z) }
    val lapis = at(PRESS_X, 1.196, PRESS_Z)
    val work = at(-.108, 1.196, .252)

    fun facesReader(eye: JobPoint) = eye.z > origin.z + .85 && eye.x in (origin.x - 2.72)..(origin.x + .88)

    /** The carcass is installed once, never once per player or per animation frame. */
    val furniture: List<JobPart> = buildList {
        fun block(key: String, mat: Material, x: Double, y: Double, z: Double,
                  w: Double, h: Double, d: Double, tilt: Double = 0.0) {
            add(JobPart(key, at(x, y, z), mat, w, h, d, pitch = tilt, worldLight = true))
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
        block("case", Material.STRIPPED_DARK_OAK_WOOD, -.108, 1.611, -.648, 3.678, 1.402, .177)
        block("ledge", oak, -.108, 1.173, -.502, 3.69, .526, .475)
        block("lip", brass, -.108, 1.449, -.292, 3.69, .042, .061)
        for (i in 0..3) {
            val x = -.108 + (i - 1.5) * BAY_WIDTH
            block("rib$i", walnut, x, BOOK_Y, -.493, .078, .734, .313)
        }
        block("rail", walnut, -.108, 2.300, -.541, 3.712, .26, (RAIL_FRONT + .541) * 2)
        block("fillet", brass, -.108, 2.439, -.514, 3.77, .032, .422)
        block("crown", oak, -.108, 2.496, -.514, 3.837, .084, .502)

        // One sloping pad for the actual client item. The left corner holds the reference books.
        val x = work.x - origin.x
        block("work-base", walnut, x, .948, .117, 1.022, .076, .605)
        block("work-rest", walnut, x, 1.104, -.029, .867, .252, .118)
        block("work-pad", Material.BLUE_TERRACOTTA, x, 1.143, .22, .989, .062, .776, PI / 2 + MAT_PITCH)
        block("work-rim", walnut, x, .968, .581, 1.013, .116, .062)
        for (side in listOf(-1, 1)) {
            block("bead$side", brass, x + side * .465, 1.156, .226, .027, .067, .777, PI / 2 + MAT_PITCH)
        }
        // A pair of closed ledgers. Their page blocks sit directly between their covers.
        for (i in 0..1) {
            val width = .77 - .14 * i
            val mat = if (i == 0) Material.RED_TERRACOTTA else Material.WARPED_PLANKS
            val y = .910 + i * .151
            val dx = -1.485 + .015 * i
            block("binding$i", mat, dx, y + .0755, .300, width, .151, .503)
            block("leaves$i", Material.SMOOTH_SANDSTONE, dx, y + .0755, .554, width - .075, .087, .016)
        }
        // A small oil lamp made out of a froglight, a base, a cap and a bail.
        val lampX = -1.619
        block("foot", walnut, lampX, 1.237, .391, .276, .050, .286)
        block("flame", Material.OCHRE_FROGLIGHT, lampX, 1.38, .391, .212, .236, .212)
        block("hood", walnut, lampX, 1.523, .391, .256, .050, .256)
        block("bail", walnut, lampX, 1.575, .391, .073, .054, .081)
        for (side in listOf(-1, 1)) {
            block("lamp$side", walnut, lampX + .103 * side, 1.38, .494, .027, .236, .027)
        }

        // Two uprights and a fixed crosshead with a captive copper die.
        block("platen", walnut, PRESS_X, .978, PRESS_Z, .861, .136, .866)
        block("anvil", brass, PRESS_X, 1.063, PRESS_Z, .633, .034, .616)
        for (side in listOf(-1, 1)) {
            block("post$side", copper, PRESS_X + .294*side, 1.360, PRESS_Z - .23, .102, .628, .153)
        }
        block("head", blue, PRESS_X, 1.698, PRESS_Z - .065, .738, .133, .566)
        block("cap", copper, PRESS_X, 1.788, PRESS_Z - .058, .658, .047, .484)
        block("bolt", Material.IRON_BLOCK, PRESS_X, 1.866, PRESS_Z, .134, .109, .134)
    }

    private val covers = listOf(Material.RED_TERRACOTTA, Material.BLUE_TERRACOTTA, Material.GREEN_TERRACOTTA)

    fun volumes(books: List<CharmOrder>?, layout: OriginCharmsLayout?, chosen: Int, opening: Double, requested: Int = -1): List<JobPart> = buildList {
        for ((i, at) in bays.withIndex()) {
            val binding = covers[i]
            val active = books != null && chosen < 0
            val title = if (books != null && (active || chosen == i)) checkNotNull(layout).line("label", order = books[i]) else null
            // The page block is both the stable selection target and the origin of the title strip.
            add(JobPart("book$i", at, Material.SMOOTH_SANDSTONE, BOOK_SIZE - .025, .591, .164,
                target = i.takeIf { active }, label = title, worldLight = true))
            add(JobPart("spine$i", at.offset(-.249, 0.0, .003), Material.STRIPPED_DARK_OAK_WOOD, .079, .666, .22, worldLight = true))
            add(JobPart("binding-back$i", at.offset(.006, 0.0, -.096), binding, .55, .666, .028, worldLight = true))
            val yaw = if (i == chosen) -2.452 * opening else .0
            val hinge = at.offset(-.236, .0, .102)
            fun leaf(key: String, mat: Material, right: Double, up: Double, front: Double, w: Double, h: Double, d: Double) {
                val centre = hinge.offset(right * cos(yaw) + front * sin(yaw), up, front * cos(yaw) - right * sin(yaw))
                val guide = active && i == requested && key == "lid"
                add(JobPart("$key$i", centre, mat, w, h, d, yaw, glow = OriginJobFocus.NEXT.takeIf { guide },
                    focusTarget = i.takeIf { guide }, worldLight = true))
            }
            leaf("lid", binding, .256, .0, .0, .512, .666, .036)
            leaf("clasp", Material.GOLD_BLOCK, .434, .0, .027, .147, .076, .018)
            leaf("stripe", Material.STRIPPED_BAMBOO_BLOCK, .062, .0, .022, .027, .614, .010)
            leaf("bookmark", Material.STRIPPED_BAMBOO_BLOCK, .253, .205, .023, .2, .033, .011)
            if (i == chosen && opening > .46) {
                leaf("flyleaf", Material.SMOOTH_SANDSTONE, .259, .0, -.021, .436, .587, .007)
                for (line in 0..1) leaf("marks$line-", Material.STRIPPED_SPRUCE_WOOD,
                    .269, .095 - .083 * line, -.027, if (line == 0) .28 else .22, .022, .007)
                for (line in 0..2) add(JobPart("ink$line", at.offset(-.01, .106 - .083 * line, .085),
                    Material.STRIPPED_SPRUCE_WOOD, if (line==2) .191 else .284, .021, .006, worldLight = true))
            }
        }
    }

    fun mechanism(travel: Double, charge: Double, active: Boolean): List<JobPart> = buildList {
        val depth = .187 * travel
        val stroke = (depth - .077).coerceAtLeast(.0)
        val pressTarget = CHARM_LAPIS.takeIf { active }
        val guide = OriginJobFocus.NEXT.takeIf { active }
        add(JobPart("screw", at(PRESS_X, 1.53325 - depth / 2, PRESS_Z), Material.IRON_BLOCK, .132, .1965 + depth, .132, worldLight = true))
        add(JobPart("die", at(PRESS_X, DIE_Y - depth, PRESS_Z), Material.CUT_COPPER, .473, .092, .442, worldLight = true))
        add(JobPart("lapis", lapis.offset(dy=-stroke), Material.LAPIS_BLOCK, .315, .232, .315, glow = guide, target=pressTarget, worldLight = true))
        // Handle rotates on the right cheek. Attach both the grip and its clickable target to the same axle.
        val a = -.63 + 1.17 * travel
        val pivot = at(PRESS_X + .4, 1.689, PRESS_Z - .046)
        fun handle(z: Double) = pivot.offset(dy=-z * sin(a), dz=z * cos(a))
        add(JobPart("bar", handle(.188), Material.STRIPPED_SPRUCE_WOOD, .079,.07,.430, pitch=a, target=pressTarget, worldLight = true))
        add(JobPart("knob", handle(.392), Material.RED_TERRACOTTA,.124,.139,.166, pitch=a, glow = guide, target=pressTarget, worldLight = true))
        // The channel is inset in the worktop. Light moves by changing block data, never by launching an item.
        for (i in 0..3) {
            val glow = charge >= (i+1)*.25
            val point = if (i==0) at(PRESS_X, .922, .633) else at(1.286 - (i-1)*.354, .922, .545)
            add(JobPart("inlay$i",point, if (glow) Material.SEA_LANTERN else Material.OXIDIZED_COPPER,
                if (i==0) .069 else .354, .024, if (i==0) .212 else .065, worldLight = true))
        }
        add(JobPart("workmark", at(-.108, .976, .62), if(charge>=1.0) Material.SEA_LANTERN else Material.GOLD_BLOCK, .409,.048,.017, worldLight = true))
    }

    val idle = volumes(null,null,-1,.0) + mechanism(.0, .0, false)
}
