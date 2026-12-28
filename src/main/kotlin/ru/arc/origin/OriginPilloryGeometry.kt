package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun PilloryKind.chairPosition(at: Location, tick: Int) = when (this) {
    PilloryKind.DUNK -> PilloryDunk.seat(at, tick)
    PilloryKind.SPIN -> PillorySpin.seat(at, tick)
    PilloryKind.HANGING -> at.clone().add(.0, 1.65, .0)
    else -> error("No chair for $this")
}

/** Local +Z is the front. Rotate both centres and cuboids around the prisoner's feet. */
internal class PilloryModel(private val feet: Location, var worldLight: Boolean = false) {
    val parts = mutableListOf<JobPart>()
    private val yaw = -Math.toRadians(feet.yaw.toDouble())
    private val c = cos(yaw)
    private val s = sin(yaw)
    val timber = Material.STRIPPED_DARK_OAK_WOOD
    val board = Material.STRIPPED_SPRUCE_WOOD
    val band = Material.POLISHED_BLACKSTONE
    val steel = Material.POLISHED_ANDESITE
    fun box(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
            turn: Double = .0, tilt: Double = .0, glow: Int? = null) {
        val at = JobPoint(feet.x + c * x + s * z, feet.y + y, feet.z - s * x + c * z)
        parts.add(JobPart(key, at, mat, w, h, d, yaw + turn, pitch = tilt, glow = glow, worldLight = worldLight))
    }
    // A solid one-texel bar stays visible without the multipart block's neighbour states.
    fun bar(key: String, x: Double, y: Double, z: Double, height: Double) =
        box(key, steel, x, y, z, .0625, height, .0625)

    fun lock(x: Double, y: Double, z: Double) {
        for (side in listOf(-1, 1)) box("hook$side", steel, x + side * .073, y + .14, z, .044, .125, .045)
        box("loop", steel, x, y + .22, z, .19, .035, .045)
        box("brass", Material.GOLD_BLOCK, x, y, z, .256, .19, .106)
        box("keyhole", band, x, y + .018, z + .057, .065, .061, .016)
        box("slot", band, x, y - .033, z + .057, .031, .041, .016)
    }
}

internal fun originPilloryFrame(kind: PilloryKind, feet: Location, tick: Int = 0): List<JobPart> = when (kind) {
    PilloryKind.DUNK -> PilloryDunk.frame(feet, tick)
    PilloryKind.SPIN -> PillorySpin.frame(feet, tick)
    else -> fixedPilloryFrame(kind, feet)
}

private fun fixedPilloryFrame(kind: PilloryKind, feet: Location): List<JobPart> = PilloryModel(feet).apply {
    if (kind == PilloryKind.STOCKS) {
        // A two-sided yoke straddles the shoulders. The stepped opening stays below the eyes.
        for (face in listOf(-1, 1)) {
            val z = face * .198
            box("yoke$face", board, .0, 1.271, z, 1.94, .194, .128)
            for (side in listOf(-1, 1)) {
                box("step$face$side", board, side * .617, 1.407, z, .706, .078, .128)
                box("jaw$face$side", board, side * .653, 1.498, z, .634, .104, .128)
                box("strap$face$side", band, side * .906, 1.362, face * .273, .116, .394, .048)
                for (y in listOf(1.236, 1.484)) {
                    box("bolt$face$side-$y", steel, side * .906, y, face * .308, .057, .057, .028)
                }
            }
        }
        for (side in listOf(-1, 1)) {
            val x = side * .913
            box("foot$side", timber, x, .094, .0, .364, .188, 1.116)
            box("post$side", timber, x, .968, .0, .23, 1.56, .312)
            box("shoe$side", band, x, .249, .0, .265, .122, .356)
            box("cap$side", band, x, 1.758, .0, .276, .105, .354)
            box("bridge$side", board, side * .63, 1.362, .0, .368, .351, .282)

            // Upright player arms hang down against the torso. Cuffs leave both hands free below them.
            for (face in listOf(-1, 1)) {
                box("cuff$side$face", band, side * .369, .902, face * .145, .292, .139, .051)
                box("stud$side$face", steel, side * .367, .902, face * .176, .061, .061, .024)
            }
            box("hinge$side", band, side * .509, .902, .0, .046, .124, .314)
            box("anchor$side", band, x, .972, .0, .275, .144, .354)
            box("chain$side", Material.IRON_CHAIN, side * .65, .936, .0, .426, .328, .426,
                side * PI / 2, 1.32)
        }
        box("hasp", band, .654, 1.382, .286, .141, .169, .062)
        lock(.654, 1.18, .337)
    } else if (kind == PilloryKind.CAGE) {
        for (side in listOf(-1, 1)) {
            val edge = side * .85
            for (end in listOf(-1, 1)) {
                val z = end * .85
                box("post$side$end", timber, edge, 1.185, z, .189, 2.03, .189)
                box("foot$side$end", band, edge, .092, z, .256, .184, .256)
                box("collar$side$end", band, edge, .972, z, .215, .144, .215)
                box("cap$side$end", band, edge, 2.188, z, .25, .156, .25)
            }
            box("sill$side", board, .0, .077, edge, 1.5, .138, .17)
            box("side-sill$side", board, edge, .077, .0, .17, .138, 1.5)
            box("rail$side", band, .0, .974, edge, 1.52, .083, .118)
            box("side-rail$side", band, edge, .974, .0, .118, .083, 1.52)
            // Equal gaps up to each post, with a wider opening in front of the face.
            for (x in listOf(.366, .577)) bar("gate$side-$x", side * x, 1.165, .85, 2.05)
            for (i in -2..2) bar("bar$side-$i", edge, 1.165, i * .262, 2.05)
        }
        for (i in -2..2) bar("back$i", i * .262, 1.165, -.85, 2.05)
        box("lintel", board, .0, 2.233, .0, 1.866, .132, 1.866)
        box("cornice", timber, .0, 2.337, .0, 2.012, .076, 2.012)
        box("hasp", band, .0, .954, .928, .16, .156, .075)
        lock(.0, .755, .985)
    } else {
        // A braced cantilever. The two chains meet under the iron band, clear of the occupant.
        val post = 1.34
        box("stone", Material.STONE_BRICKS, post, .119, .0, .714, .238, 1.44)
        box("plinth", steel, post, .296, .0, .621, .116, 1.321)
        box("mast", timber, post, 2.118, .0, .316, 3.528, .342)
        box("boot", band, post, .438, .0, .394, .168, .421)
        box("band", band, post, 3.18, .0, .355, .155, .384)
        box("brace", board, .979, 3.555, .0, .178, 1.033, .178, -PI / 2, PI / 4)
        box("arm", timber, .688, 4.015, .0, 2.026, .292, .355)
        for (x in listOf(.0, post)) {
            box("strap$x", band, x, 4.018, .0, .231, .361, .419)
            box("pin$x", steel, x, 4.018, .0, .094, .094, .464)
        }
        box("hanger", Material.IRON_CHAIN, .0, 3.746, .0, .855, .294, .855)
        box("eye", band, .0, 3.639, .0, .164, .118, .166)

        box("deck", timber, .0, 1.173, .063, 1.468, .144, 1.728)
        box("rim", band, .0, 1.114, .063, 1.514, .091, 1.772)
        box("seat-base", timber, .0, 1.421, -.105, .463, .352, .369)
        box("seat", board, .0, 1.588, -.085, 1.092, .124, .533)
        box("roof", board, .0, 3.053, .063, 1.468, .126, 1.728)
        box("crown", band, .0, 3.135, .063, 1.516, .074, 1.774)
        for (side in listOf(-1, 1)) {
            val x = side * .658
            box("spur$side", board, post, .66, side * .312, .161, .784, .159, tilt = -side * .609)
            box("lug$side", band, side * .538, 3.205, .0, .146, .105, .189)
            box("sling$side", Material.IRON_CHAIN, side * .284, 3.423, .0, .582, .704, .582,
                -side * PI / 2, .884)
            for (end in listOf(-1, 1)) {
                box("stile$side$end", band, x, 2.117, .063 + end * .783, .099, 1.764, .108)
            }
            bar("gate$side", side * .354, 2.117, .846, 1.77)
            box("waist$side", band, .0, 1.981, .063 + side * .783, 1.352, .076, .081)
            box("rail$side", band, x, 1.981, .063, .082, .076, 1.573)
            for (i in -2..2) bar("bar$side-$i", x, 2.117, .063 + .254 * i, 1.77)
        }
        for (i in -1..1) bar("back$i", .321 * i, 2.117, -.72, 1.77)
        box("hasp", band, .0, 1.953, .902, .149, .151, .076)
        lock(.0, 1.755, .957)
    }
}.parts

/** The top piece uses the same dimensions, pivot and materials as the held and thrown prop. */
internal fun originPilloryPile(item: PilloryThrow, floor: Location): List<JobPart> = PilloryModel(floor).apply {
    val tomato = item == PilloryThrow.TOMATO
    if (tomato) {
        // The native composter model supplies four slatted sides and a bottom in one display.
        box("crate", Material.COMPOSTER, .0, .151, .0, 1.174, .302, .906)
        box("fill", Material.RED_TERRACOTTA, .0, .181, .0, .891, .239, .686)
        for (row in listOf(-1, 1)) for (i in -1..1) {
            val x = .289 * i
            val z = row * .157
            val y = .323 + .018 * (row - i)
            val red = if (i == row) Material.RED_CONCRETE else Material.RED_WOOL
            box("tomato$row-$i", red, x, y, z, .271, .224, .269, .18 * (row + i))
            box("leaves$row-$i", Material.MOSS_BLOCK, x + row * .026, y + .126, z, .14, .046, .078, i * .92 + row)
        }
        box("ripe", Material.RED_CONCRETE, .159, .482, -.052, .262, .231, .257, -.22)
        box("crown", Material.GREEN_WOOL, .181, .607, -.041, .118, .043, .081, -.67)
    } else {
        box("heap", Material.SOUL_SOIL, .0, .101, .0, .861, .202, .76, -.18)
        for (i in 0..5) {
            val a = PI * i / 3
            val x = .426 * cos(a)
            val z = .383 * sin(a)
            val h = .217 + .053 * (i % 3)
            box("clod$i", if (i % 2 == 0) Material.BROWN_TERRACOTTA else Material.PACKED_MUD,
                x, h / 2 + .004, z, .393, h, .349, .44 + a)
            box("straw$i", Material.HAY_BLOCK, x, h + .013, z, .234, .028, .039, a * .72)
        }
        box("loam", Material.BROWN_CONCRETE_POWDER, -.062, .312, .026, .671, .245, .569, .225)
        box("mound", Material.SOUL_SOIL, .029, .445, .024, .471, .148, .427, -.25)
        box("stalk", Material.HAY_BLOCK, .24, .478, .193, .297, .033, .045, -.63)
    }
    for (p in originPilloryItem(item)) {
        val at = if (tomato) p.at.offset(-.144, .536, .036) else p.at.offset(.0, .607, .0)
        box("top-${p.key}", p.material, at.x, at.y, at.z, p.width, p.height, p.depth)
    }
}.parts.map { it.copy(glow = if (item == PilloryThrow.TOMATO) 0xFF5746 else 0xE2A257) }

internal fun originPilloryItem(item: PilloryThrow): List<JobPart> = if (item == PilloryThrow.TOMATO) listOf(
    JobPart("fruit", JobPoint(.0, .0, .0), Material.RED_CONCRETE, .253, .226, .253),
    JobPart("lobe", JobPoint(.0, -.009, .0), Material.RED_WOOL, .314, .161, .211),
    JobPart("skin", JobPoint(.0, -.012, .0), Material.RED_WOOL, .21, .144, .308),
    JobPart("bruise", JobPoint(.101, -.014, .084), Material.BROWN_TERRACOTTA, .087, .079, .095),
    JobPart("leaf", JobPoint(.0, .122, .0), Material.GREEN_WOOL, .18, .034, .065),
    JobPart("stem", JobPoint(.01, .138, .0), Material.MOSS_BLOCK, .051, .067, .144),
) else originStableManurePieces().mapIndexed { i, part ->
    val p = part.center
    val size = part.size
    JobPart("clod$i", JobPoint(p.x, p.y - .1, p.z), part.material,
        size.x.toDouble(), size.y.toDouble(), size.z.toDouble())
}

/** One free flight. The last target pose gets one interpolation tick before the fruit breaks up. */
internal class OriginPilloryMotion(val item: PilloryThrow, val from: JobPoint, private val impact: JobPoint) {
    private val delta = impact - from
    private val distance = sqrt(delta.dot(delta))
    private val yaw = atan2(-delta.x, -delta.z)
    private val c = cos(yaw)
    private val s = sin(yaw)
    private val tomato = item == PilloryThrow.TOMATO
    private val ticks = (distance * 1.65).roundToInt().coerceIn(6, 12)
    val hitTick = ticks + 1

    private val body = originPilloryItem(item)

    fun frame(age: Int, landing: JobPoint = impact): List<JobPart> {
        if (age >= hitTick) return burst(age - hitTick, landing)
        val delta = landing - from
        val t = age.toDouble() / ticks
        val lift = 4 * t * (1 - t) * (.25 + .09 * distance) * if (tomato) 1.0 else .7
        val centre = from.offset(delta.x * t, delta.y * t + lift, delta.z * t)
        val pitch = -t * PI * if (tomato) 1.65 else 1.1
        val cp = cos(pitch)
        val sp = sin(pitch)
        return body.map { part ->
            val (x, y, z) = part.at
            val forward = sp * y + cp * z
            val at = centre.offset(c * x + s * forward, cp * y - sp * z, c * forward - s * x)
            part.copy(at = at, yaw = yaw, pitch = pitch)
        }
    }

    private fun burst(age: Int, impact: JobPoint): List<JobPart> {
        if (age >= 9) return emptyList()
        val t = (age + 1) / 10.0
        return buildList {
            fun drop(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
                val at = impact.offset(c * x + s * z, y, c * z - s * x)
                add(JobPart(key, at, mat, w, h, d, yaw))
            }
            // Tomato pulp fans out. The heavier clods fall while two green wisps drift up.
            val splat = if (tomato) Material.RED_CONCRETE else Material.BROWN_TERRACOTTA
            drop("splat", splat, .0, -.31 * t * t, .018, (.44 - .31 * t), .19 - .13 * t, .048)
            for (i in 0..5) {
                val a = i * PI / 3 + .26
                val wisp = !tomato && i < 2
                val mat = when {
                    wisp -> Material.GREEN_TERRACOTTA
                    tomato && i == 1 -> Material.MOSS_BLOCK
                    tomato -> if (i % 2 == 0) Material.RED_WOOL else Material.RED_CONCRETE
                    else -> if (i % 2 == 0) Material.PACKED_MUD else splat
                }
                val size = (if (tomato || wisp) .095 else .136) * (1 - .86 * t)
                val x = if (wisp) (i - .5) * .54 + .045 * sin(9 * t) else cos(a) * t * if (tomato) .92 else .58
                val y = if (wisp) .54 * t else (sin(a) * .52 + .46) * t - (if (tomato) .88 else 1.33) * t * t
                drop("fragment$i", mat, x, y, .082 + (.19 + .049 * i) * t, size, size * 1.22, size)
            }
        }
    }
}
