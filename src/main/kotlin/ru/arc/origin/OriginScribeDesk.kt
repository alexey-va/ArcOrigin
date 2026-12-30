package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** West window. The book, its ink and the nib share the tilted writing plane of the lectern. */
internal class OriginScribeDesk(table: JobPoint) {
    companion object {
        const val TILT = -.50
        const val OPEN = .070
        const val SPINE = -.194
        const val HALF = .337
        const val WELL = .727
        const val WELL_Z = .313
    }

    val center = table.offset(dx = -4.78)
    private fun at(x: Double, y: Double, z: Double) = center.offset(x, y, z)
    private val hinge = at(SPINE, 1.470, .102)
    private val wood = Material.DARK_OAK_PLANKS
    private val oak = Material.SPRUCE_PLANKS
    private val brass = Material.GOLD_BLOCK
    private val teal = Material.DARK_PRISMARINE

    // U runs along a line of script, V up the spine, N out of the paper toward the reader.
    private fun plane(u: Double, v: Double, n: Double, yaw: Double = .0, slide: Double = .0): JobPoint {
        val front = n * cos(yaw) - u * sin(yaw)
        return hinge.offset(u * cos(yaw) + n * sin(yaw) - slide,
            v * cos(TILT) - front * sin(TILT), v * sin(TILT) + front * cos(TILT))
    }

    val parkedNib = at(WELL, 1.242, WELL_Z)
    val ink = at(WELL, 1.109, WELL_Z + .176)
    val book = plane(.0, .0, .014)
    val work = plane(-HALF, .0, -.160, PI - OPEN, HALF)
    fun page(index: Int): JobPoint {
        val side = 2 * index - 1
        return plane(side * HALF, .0, -.011, -side * OPEN)
    }

    // Both the travelling hand and the paper use the real, tilted binding as their pivot.
    fun pagePoint(index: Int, x: Double, v: Double, n: Double, lift: Double = .0, turn: Double = .0): JobPoint {
        val side = 2 * index - 1
        val yaw = if (index == 0) OPEN + (PI - 2 * OPEN) * turn + lift else -OPEN - lift
        return plane(side * HALF + x, v, n, yaw, HALF * turn)
    }

    fun drawerPull(open: Double) = at(-.364, .472, .614 + open)
    fun drawerFloor(open: Double) = at(-.364, .425, .338 + open)

    fun facesReader(eye: JobPoint) =
        eye.z > center.z + .84 && eye.x in (center.x - 1.03)..(center.x + 2.26)

    val furniture: List<JobPart> = buildList {
        fun box(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            add(JobPart("scribe-$key", at(x, y, z), mat, w, h, d, worldLight = true))
        }
        // Keep the original plinth, carcass, drawer fronts and brass pulls in this bay.
        box("base", wood, .0, .074, -.005, 1.825, .148, 1.306)
        // The left drawer can slide past the writer standing on the right.
        box("case", oak, .0, .405, -.286, 1.70, .57, .660)
        box("cabinet", oak, .415, .405, .280, .870, .57, .472)
        box("sill", oak, -.367, .170, .280, .70, .10, .472)
        box("lintel", oak, -.367, .670, .280, .70, .04, .472)
        box("panel1", teal, .364, .420, .55, .689, .45, .083)
        box("pull1", brass, .364, .472, .614, .161, .059, .055)
        for (i in listOf(-1, 1)) {
            box("leg$i", wood, i * .817, .425, -.01, .147, .60, 1.241)
            box("prop$i", oak, SPINE + i * .49, 1.293, -.323, .116, .700, .191)
        }
        box("cap", oak, .0, .770, -.013, 1.936, .174, 1.416)
        box("trim", wood, .0, .773, .692, 1.898, .082, .045)
        box("plinth", wood, SPINE, .902, -.041, 1.456, .090, .820)
        box("coaster", wood, WELL, .893, WELL_Z, .418, .072, .418)

        fun rest(key: String, mat: Material, v: Double, n: Double, w: Double, h: Double, d: Double) {
            add(JobPart("scribe-$key", plane(.0, v, n), mat, w, h, d, pitch = TILT, worldLight = true))
        }
        rest("easel", wood, .0, -.185, 1.459, 1.111, .088)
        rest("felt", Material.STRIPPED_DARK_OAK_WOOD, .0, -.134, 1.394, 1.050, .018)
        rest("ledge", oak, -.535, -.050, 1.491, .076, .314)
        rest("lip", brass, -.516, .111, 1.433, .038, .028)
    }

    private fun MutableList<JobPart>.drawer(open: Double) {
        add(JobPart("scribe-panel-1", at(-.364, .420, .55 + open), teal, .689, .45, .083, worldLight = true))
        add(JobPart("scribe-pull-1", drawerPull(open), brass, .161, .059, .055, worldLight = true))
        if (open <= .0) return
        val floor = drawerFloor(open)
        add(JobPart("scribe-tray", floor.offset(dy = -.024, dz = -.093), wood, .635, .048, .534, worldLight = true))
        for (i in listOf(-1, 1)) add(JobPart("scribe-rail$i", floor.offset(.299 * i, .06, -.093), oak, .037, .120, .528, worldLight = true))
    }

    private data class Binding(val leather: Material, val dye: Material)
    private fun binding(order: CharmOrder) = when (order) {
        CharmOrder.FISHER -> Binding(Material.WARPED_PLANKS, Material.BLUE_CONCRETE)
        CharmOrder.MINER -> Binding(Material.BROWN_TERRACOTTA, Material.RED_TERRACOTTA)
        CharmOrder.SHEPHERD -> Binding(Material.PURPLE_TERRACOTTA, Material.PURPLE_CONCRETE)
        CharmOrder.DIVER -> Binding(Material.BLUE_TERRACOTTA, Material.CYAN_CONCRETE)
        CharmOrder.COURIER -> Binding(Material.RED_TERRACOTTA, Material.BLUE_TERRACOTTA)
        CharmOrder.FARMER -> Binding(Material.GREEN_TERRACOTTA, Material.GREEN_CONCRETE)
    }

    private fun MutableList<JobPart>.well(dye: Material, active: Boolean) {
        val group = CHARM_INK.takeIf { active }
        fun glass(key: String, mat: Material, y: Double, w: Double, h: Double, z: Double = .0, d: Double = w) {
            add(JobPart("scribe-$key", at(WELL, y, WELL_Z + z), mat, w, h, d,
                glow = OriginJobFocus.NEXT.takeIf { active }, focusTarget = group, target = group.takeIf { key == "flask" }, worldLight = true))
        }
        glass("foot", brass, .954, .306, .050)
        glass("flask", Material.BLUE_TERRACOTTA, 1.096, .348, .236)
        glass("enamel", dye, 1.086, .236, .136, .175, .016)
        glass("seal", brass, 1.086, .076, .077, .191, .020)
        glass("shoulder", Material.POLISHED_BLACKSTONE, 1.231, .274, .048)
        glass("rim", brass, 1.284, .213, .060)
        glass("pool", dye, 1.315, .147, .009)
    }

    /** The shaft runs through a stepped two-tone vane. Rotate every piece about the writing tip. */
    private fun MutableList<JobPart>.quill(tip: JobPoint, lean: Double, active: Boolean, tilt: Double = .0) {
        val group = CHARM_INK.takeIf { active }
        val c = cos(lean)
        val s = sin(lean)
        fun plume(key: String, mat: Material, up: Double, side: Double, forward: Double,
                  length: Double, span: Double, depth: Double, hit: Boolean = false) {
            val y = up * c - side * s
            val p = tip.offset(up * s + side * c, y * cos(tilt) - forward * sin(tilt), y * sin(tilt) + forward * cos(tilt))
            add(JobPart("scribe-$key", p, mat, depth, length, span, yaw = PI / 2, pitch = lean,
                glow = OriginJobFocus.NEXT.takeIf { active }, focusTarget = group, target = group.takeIf { hit }, basePitch = tilt, worldLight = true))
        }
        plume("nib", brass, .079, .0, .0, .158, .040, .038)
        plume("stem", wood, .238, .0, .0, .239, .049, .046, hit = true)
        plume("ferrule", brass, .257, .0, .0, .060, .078, .071)
        plume("vane", teal, .535, .0, -.037, .457, .139, .120, hit = true)
        plume("barb", teal, .529, -.047, .0, .276, .154, .050)
        plume("outline", teal, .536, .076, .0, .345, .094, .048)
        plume("feather", Material.SNOW_BLOCK, .446, -.038, .027, .172, .102, .026)
        plume("fan", Material.SNOW_BLOCK, .613, -.044, .027, .135, .125, .026)
        plume("notch", Material.SNOW_BLOCK, .432, .063, .027, .123, .091, .025)
        plume("blade", Material.SNOW_BLOCK, .605, .056, .027, .165, .085, .025)
        plume("tuft", teal, .776, .031, .0, .109, .075, .050)
        plume("tip", Material.SNOW_BLOCK, .733, .020, .027, .126, .056, .025)
        plume("rib", Material.STRIPPED_BIRCH_WOOD, .502, .004, .048, .408, .024, .023)
    }

    private fun lineWidth(order: CharmOrder, i: Int, row: Int) = when (row) {
        0 -> .348
        1 -> .431
        else -> .245 + (order.ordinal + i) % 3 * .040
    }

    fun tipAt(order: CharmOrder, i: Int, sweep: Double): JobPoint {
        val row = sweep.toInt().coerceAtMost(2)
        val along = ((sweep - row) / .77).coerceIn(.0, 1.0)
        val down = if (row == 2) .0 else ((sweep - row - .77) / .23).coerceIn(.0, 1.0)
        val x = if (row == 1) lineWidth(order, i, row) * (1 - along)
            else lineWidth(order, i, row) * along + if (row == 0) (lineWidth(order, i, 1) - lineWidth(order, i, 0)) * down else .0
        return pagePoint(i, -.211 + x, .192 - (row + down) * .190, .0)
    }

    fun parts(order: CharmOrder, stage: CharmStage, written: Int, writing: Int, progress: Double,
              iris: IrisDeskPose? = null): List<JobPart> =
        buildList {
            drawer(iris?.drawer ?: .0)
            iris?.weight?.let { addAll(it) }
            val binding = binding(order)
            val deliver = stage == CharmStage.HANDOVER
            val turn = iris?.turn ?: when (stage) {
                CharmStage.BINDING -> (1.0 - cos(PI * progress)) / 2
                CharmStage.HANDOVER -> 1.0
                else -> .0
            }
            // Draw the closed volume to the middle of the ledge as its left board folds over.
            val slide = HALF * turn
            val group = CHARM_ITEM.takeIf { deliver }
            add(JobPart("scribe-spine", plane(.0, .0, -.059 * (1.0 - turn), slide = slide),
                binding.leather, .068, 1.009, .131 + turn * .117, basePitch = TILT,
                glow = OriginJobFocus.NEXT.takeIf { deliver }, target = group, worldLight = true))
            val dipping = stage == CharmStage.INK
            well(binding.dye, dipping)
            val rest = at(WELL, if (dipping) 1.289 else 1.242, WELL_Z)
            var tip = rest
            var lean = if (dipping) .249 else .166
            for (i in 0..1) {
                val side = i * 2 - 1
                val yaw = if (i == 0) OPEN + (PI - 2 * OPEN) * turn else -OPEN
                val complete = written and (1 shl i) != 0
                val blank = stage == CharmStage.PAGE && !complete
                val paperYaw = yaw + if (i == 0) iris?.leftLift ?: .0 else -(iris?.rightLift ?: .0)
                fun leaf(key: String, mat: Material, x: Double, v: Double, n: Double,
                         w: Double, h: Double, d: Double, click: Int? = null, paper: Boolean = false) {
                    val angle = if (paper) paperYaw else yaw
                    val point = plane(side * HALF + x, v, n, angle, slide)
                    add(JobPart("scribe-$key$i", point, mat, w, h, d, yaw = angle, basePitch = TILT,
                        glow = OriginJobFocus.NEXT.takeIf { deliver || click != null }, target = click, focusTarget = group, worldLight = true))
                }

                leaf("cover", binding.leather, .0, .0, -.098, .668, .994, .054, group)
                leaf("edges", Material.STRIPPED_BIRCH_WOOD, .0, .0, -.052, .607, .910, .041)
                leaf("page", Material.SMOOTH_SANDSTONE, .0, .0, -.021, .588, .893, .021,
                    (CHARM_PAGE + i).takeIf { blank }, paper = true)
                for (j in listOf(-1, 1)) {
                    leaf("corner$j-", brass, side * .275, j * .435, -.096, .091, .094, .068)
                    leaf("rule$j-", Material.STRIPPED_BAMBOO_BLOCK, .0, j * .349, -.007, .420, .016, .009, paper = true)
                }
                if (i == 0) {
                    // The gilded boss is on the outside of the moving front board, visible only as it closes.
                    leaf("band", brass, .253, .0, -.129, .028, .913, .015)
                    leaf("boss", brass, -.022, .0, -.132, .212, .212, .021)
                    leaf("star", brass, -.022, .0, -.133, .092, .342, .022)
                    leaf("stone", binding.dye, -.022, .0, -.151, .116, .116, .024)
                    leaf("clasp", brass, -.265, .0, -.132, .098, .109, .035)
                }
                if (!complete && writing != i) continue
                val sweep = if (complete) 3.0 else iris?.sweep ?: ((progress - .20) * 5).coerceIn(.0, 3.0)
                for (r in 0..2) {
                    val fraction = ((sweep - r) / .77).coerceIn(.0, 1.0)
                    if (fraction == .0) continue
                    val length = lineWidth(order, i, r) * fraction
                    // Leave a word space under the moving nib. The first stroke is an illuminated initial.
                    val dir = if (r == 1) -1 else 1
                    val from = -.211 + if (r == 1) lineWidth(order, i, r) else .0
                    val split = when (r) { 0 -> .071; 1 -> .184; else -> .095 }
                    val first = minOf(split, length)
                    val dye = if (r == 1) Material.BLUE_TERRACOTTA else binding.dye
                    val v = .192 - r * .190
                    leaf("ink$r-", if (r == 0) Material.RED_TERRACOTTA else dye, from + dir * first / 2,
                        v, -.008, first, if (r == 0) .092 else .036, .008, paper = true)
                    if (r == 0 && first >= split) leaf("initial", brass, -.176, v, -.003, .027, .041, .004, paper = true)
                    val second = length - split - .029
                    if (second > .0001) leaf("word$r-", dye, from + dir * (length - second / 2),
                        v, -.008, second, if (r == 0) .047 else .032, .008, paper = true)
                }
                if (writing != i || iris != null) continue
                val stroke = tipAt(order, i, sweep)
                val travel = (minOf(progress, 1 - progress) / .20).coerceIn(.0, 1.0)
                val delta = (stroke - rest) * travel
                val lift = sin(PI * travel)
                tip = rest.offset(delta.x, delta.y + .260 * lift, delta.z + .232 * lift)
                lean += travel * (.422 + .073 * cos(sweep * PI))
            }
            quill(iris?.nib ?: tip, iris?.lean ?: lean, dipping, iris?.tilt ?: .0)
        }

    val idle = parts(CharmOrder.COURIER, CharmStage.DELIVERED, 0, -1, .0)
}
