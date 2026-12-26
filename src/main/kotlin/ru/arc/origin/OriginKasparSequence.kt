package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val KASPAR_TICKS = 400
internal data class OriginKasparFrame(val pose: ScribePose, val parts: List<JobPart>)

private fun ramp(t: Int, from: Int, until: Int): Double {
    val n = ((t - from).toDouble() / (until - from)).coerceIn(.0, 1.0)
    return n * n * (3 - 2 * n)
}

private fun JobPoint.towards(to: JobPoint, n: Double) = offset((to.x - x) * n, (to.y - y) * n, (to.z - z) * n)

/** Coordinates in a book's tilted plane. Positive Z is out of the page, X starts at the binding. */
private data class Binding(val at: JobPoint, val tilt: Double, val turn: Double = .0) {
    fun point(x: Double, y: Double, z: Double): JobPoint {
        val depth = z * cos(turn) - x * sin(turn)
        return at.offset(x * cos(turn) + z * sin(turn), y * cos(tilt) - depth * sin(tilt),
            y * sin(tilt) + depth * cos(tilt))
    }

    fun hinge(angle: Double) = Binding(point(.0, .0, .060), tilt, turn - angle)

    fun block(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) =
        JobPart(key, point(x, y, z), mat, w, h, d, turn, basePitch = tilt)
}

/** The same red volume comes off the shelf, opens, closes and goes back into its own gap. */
internal class OriginKasparSequence(private val layout: KasparSettings) {
    private val edge = layout.edge
    private val left = Binding(edge.offset(-.455, .991, layout.padZ), -1.08)
    private val right = Binding(edge.offset(.455, .991, layout.padZ), -1.08)
    private val shelf = edge.offset(-.584, layout.ledge + .23, .365)
    private val holder = edge.offset(.0, 1.035, layout.padZ + .14)
    private val furniture = buildList {
        add(JobPart("ledge", edge.offset(-.455, layout.ledge - .034, .18), Material.DARK_OAK_PLANKS, 1.045, .068, .37))
        add(JobPart("niche", edge.offset(-.455, layout.ledge + .22, .009), Material.BROWN_TERRACOTTA, 1.02, .44, .016))
        val leather = listOf(Material.WARPED_PLANKS, Material.BLUE_TERRACOTTA, Material.BROWN_WOOL, Material.GREEN_TERRACOTTA)
        for (i in 0..7) {
            // Gap at slot 3 is wide enough for the bound volume, even with its two gold bands.
            val x = -.914 + i * .13
            if (i == 3) continue
            val h = .387 + .031 * (i % 3)
            add(JobPart("row-$i", edge.offset(x, layout.ledge + h / 2, .173), leather[i % 4], .118, h, .301))
            add(JobPart("stamp-$i", edge.offset(x, layout.ledge + h * .71, .327), Material.OCHRE_FROGLIGHT, .065, .027, .011))
        }
        for ((key, plane) in listOf("master" to left, "copy" to right)) {
            add(plane.block("$key-pad", Material.SPRUCE_PLANKS, .0, .0, -.044, .912, .601, .085))
            add(plane.block("$key-stop", Material.DARK_OAK_PLANKS, .0, -.258, .018, .918, .054, .095))
            for (s in listOf(-1, 1)) {
                add(JobPart("$key-bracket-$s", plane.at.offset(s * .303, -.153, -.133),
                    Material.DARK_OAK_PLANKS, .077, .114, .36))
            }
        }
        add(JobPart("pen-socket", holder.offset(dy = -.044), Material.WAXED_CUT_COPPER, .112, .135, .12))
    }

    val cues = listOf(
        KasparCue(50, shelf, .95f) { Sound.BLOCK_CHISELED_BOOKSHELF_PICKUP_ENCHANTED },
        KasparCue(98, left.at, .78f) { Sound.ITEM_BOOK_PUT },
        KasparCue(109, left.at, .92f) { Sound.ITEM_BOOK_PAGE_TURN },
        KasparCue(121, right.at, 1.08f) { Sound.ITEM_BOOK_PAGE_TURN },
        KasparCue(154, right.at, 1.27f) { Sound.BLOCK_AMETHYST_BLOCK_CHIME },
        KasparCue(201, left.at, .96f) { Sound.ITEM_BOOK_PAGE_TURN },
        KasparCue(212, right.at, 1.08f) { Sound.ITEM_BOOK_PAGE_TURN },
        KasparCue(236, right.at, 1.32f) { Sound.ITEM_BOOK_PAGE_TURN },
        KasparCue(285, right.at, .75f) { Sound.ITEM_BOOK_PAGE_TURN },
        KasparCue(317, right.at, 1.02f) { Sound.ITEM_BOOK_PUT },
        KasparCue(325, left.at, 1.22f) { Sound.BLOCK_COPPER_HIT },
        KasparCue(375, shelf, .91f) { Sound.BLOCK_CHISELED_BOOKSHELF_INSERT_ENCHANTED },
    )

    val idle by lazy { frame(0).parts }

    private fun volume(t: Int): Binding {
        val slide = ramp(t, 46, 63) - ramp(t, 361, 378)
        val rotate = ramp(t, 63, 81) - ramp(t, 344, 361)
        val lay = ramp(t, 80, 98) - ramp(t, 328, 345)
        val raised = shelf.offset(dz = .348 * slide)
            .towards(edge.offset(-.51, 1.42, .65), rotate)
        val spine = raised.towards(left.at, lay)
        return Binding(spine, left.tilt * lay, PI * .5 * (1 - rotate))
    }

    private fun MutableList<JobPart>.book(
        name: String, b: Binding, color: Material, opened: Double, ink: Double, page: Double, extra: Double = .0,
    ) {
        val lid = b.hinge(PI * opened)
        add(b.block("$name-back", color, .173, .0, .008, .35, .45, .016))
        add(b.block("$name-paper", Material.BONE_BLOCK, .165, .0, .035, .319, .418, .038))
        add(b.block("$name-spine", color, .0, .0, .059, .048, .459, .125))
        for (i in listOf(-1, 1)) {
            add(b.block("$name-band-$i", Material.GOLD_BLOCK, -.003, i * .15, .06, .054, .023, .128))
        }
        add(lid.block("$name-cover", color, .173, .0, .052, .35, .45, .016))
        add(lid.block("$name-verso", Material.SMOOTH_SANDSTONE, .164, .0, .026, .317, .416, .036))
        add(lid.block("$name-seal", Material.GOLD_BLOCK, .186, .0, .062, .115, .145, .009))
        add(lid.block("$name-inlay", Material.CHISELED_POLISHED_BLACKSTONE, .186, .0, .068, .077, .106, .008))
        add(lid.block("$name-clasp", Material.WAXED_CUT_COPPER, .339, .0, .034, .043, .089, .063))
        // Two separate thin leaves can overlap in flight without swapping identity.
        val leaf = b.hinge(PI * page)
        val under = b.hinge(PI * extra)
        add(leaf.block("$name-leaf", Material.SMOOTH_SANDSTONE, .166, .0, .0, .31, .398, .006))
        add(under.block("$name-under", Material.BONE_BLOCK, .163, .0, -.004, .31, .403, .005))
        for (i in 0..3) {
            val y = .123 - i * .076
            if (name == "master") {
                add(lid.block("notes-$i", Material.BROWN_TERRACOTTA, .163, y, .005,
                    .213 - (i % 3) * .046, .016, .006))
            }
            val w = (.222 - (i % 3) * .03) * (ink * 4.0 - i).coerceIn(.0, 1.0)
            if (w > .001) {
                val pigment = if (name == "copy") Material.GOLD_BLOCK else Material.BROWN_TERRACOTTA
                if (name == "copy") add(leaf.block("shadow-$i", Material.ORANGE_TERRACOTTA,
                    .063 + w / 2, y - .005, .004, w + .006, .027, .003))
                add(leaf.block("$name-ink-$i", pigment, .063 + w / 2, y, .005, w, .021, .004))
                if (i == 0) add(leaf.block("$name-rune", Material.AMETHYST_BLOCK, .073, .125, .007, .034, .051, .007))
            }
        }
        // A ribbon attached to the runaway leaf is visible from the side and above.
        if (name == "copy") add(under.block("ribbon", Material.CYAN_WOOL, .228, -.113, -.008, .038, .31, .01))
    }

    fun frame(tick: Int): OriginKasparFrame {
        val t = tick.coerceIn(0, KASPAR_TICKS)
        fun window(a: Int, b: Int, c: Int, d: Int) = ramp(t, a, b) - ramp(t, c, d)
        val master = volume(t)
        val openL = window(100, 120, 302, 322)
        val openR = window(110, 130, 300, 319)
        // The left leaf turns by hand. Its twin follows eleven ticks later and overshoots.
        val turn = ramp(t, 194, 214) * openL
        val echo = ramp(t, 205, 225) * openR
        val extra = window(229, 248, 278, 295)
        val writing = window(133, 149, 183, 197)
        val line = ((t - 148) / 8.0).coerceIn(.0, 3.9999)
        val pass = line.toInt()
        val travel = line - pass
        val trace = if (travel < .75) travel / .75 else 4.0 * (1 - travel)
        val tip = holder.towards(left.point(.063 + trace * (.222 - (pass % 3) * .03), .123 - pass * .076, .071), writing)
            .offset(dy = .11 * sin(PI * writing) + if (travel > .75) .035 * writing * sin(PI * trace) else .0)
        val pen = Binding(tip, .22 + writing * .32)
        val parts = buildList {
            addAll(furniture)
            book("master", master, Material.RED_TERRACOTTA, openL, 1.0, turn)
            book("copy", right, Material.WARPED_PLANKS, openR, window(153, 188, 320, 326), echo, extra)
            add(pen.block("stylus", Material.AMETHYST_BLOCK, .0, .118, .0, .045, .227, .045))
            add(pen.block("ferrule", Material.GOLD_BLOCK, .0, .199, .0, .06, .038, .06))
            add(pen.block("crystal", Material.BUDDING_AMETHYST, .0, .277, .0, .064, .14, .064))
        }
        val step = window(8, 39, 380, 400)
        val bend = window(77, 99, 325, 347)
        val surprise = window(234, 249, 272, 293)
        val read = window(94, 122, 298, 324)
        val stand = edge.offset(.015 - .136 * read + .25 * surprise, .0625, 1.175 - .082 * bend + .12 * surprise)
        val feet = layout.home.towards(stand, step)
        val clasp = master.point(-.038, .0, .062)
        val grip = window(28, 46, 98, 104) + window(319, 328, 379, 391)
        val cover = window(97, 102, 120, 135) + window(290, 302, 320, 327)
        val otherCover = window(97, 110, 128, 138) + window(289, 300, 319, 327)
        val body = window(0, 30, 382, 400)
        val yaw = layout.yaw + (-206.0 - layout.yaw) * body + 20 * bend + 29 * surprise
        val angle = -Math.toRadians(yaw)
        val stride = 2 * PI * (ramp(t, 8, 39) + ramp(t, 378, 400))
        val crouch = .067 * bend - .05 * surprise
        val atShelf = shelf.offset(dx = -.28 * window(15, 24, 25, 41))
        val follow = atShelf.towards(master.at, window(38, 48, 375, 386))
            .towards(tip, window(125, 141, 181, 195))
            .towards(right.hinge(extra * PI).point(.22, .0, .025), window(205, 220, 295, 308))
        val ahead = feet.offset(sin(angle), 1.62, cos(angle))
        val pose = ScribePose(feet, yaw, ahead.towards(follow, window(10, 30, 379, 391)),
            lean = .10 * step + .128 * bend - .19 * surprise, crouch = crouch, stride = stride)
        val l = scribeRestHand(pose, false).towards(clasp, grip)
            .towards(master.hinge(openL * PI).point(.29, -.09, .03).offset(dy = .071), cover)
            .towards(left.hinge(turn * PI).point(.265, -.10, .0).offset(dy = .061), window(181, 194, 214, 226))
        val r = scribeRestHand(pose, true).towards(master.point(.283, -.082, .112), window(60, 76, 96, 106) + window(322, 331, 350, 360))
            .towards(right.hinge(openR * PI).point(.31, -.09, .03).offset(dy = .071), otherCover)
            .towards(pen.point(.0, .158, .0), window(126, 135, 197, 211))
        return OriginKasparFrame(pose.copy(right = r, left = l), parts)
    }
}
