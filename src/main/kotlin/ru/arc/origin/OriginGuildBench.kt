package ru.arc.origin

import org.bukkit.Material
import ru.arc.config.Config
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

internal enum class GuildStation(val key: String, val master: JobPoint, val frame: Int) {
    PACKING("packing", JobPoint(48.5, 72.0, 19.213), GUILD_FRAME),
    MINTING("minting", JobPoint(66.5, 72.0, 22.5), 1),
}

/** The order owns the clock, the workpiece and its targets. Only a final gesture completes it. */
internal sealed interface GuildWork {
    val id: UUID
    val progress: Float
    val done: Boolean
    val elapsed: Int
    val animating: Boolean
    val prompt: String
    val wrong: String
    fun tap(slot: Int): Boolean
    fun advance()
    fun parts(): List<JobPart>
}

/** Local Y=0 is the worktop. Local +Z points into the aisle. Bukkit's yaw increases towards -X. */
internal class GuildBench(val station: GuildStation, val floor: JobPoint, yaw: Double) {
    private val rotation = -Math.toRadians(yaw)
    private val front = JobPoint(sin(rotation), 0.0, cos(rotation))
    private val right = JobPoint(front.z, 0.0, -front.x)
    val table = floor.offset(dy = .94)
    private val packing = station == GuildStation.PACKING

    constructor(source: Config, station: GuildStation) : this(
        station, point(source.string("${station.key}.table")), source.real("${station.key}.yaw", .0),
    )

    init {
        require(yaw.isFinite() && floor.near(station.master, 12.0) && floor.y in 71.8..72.6) {
            "Check the ${station.key} workbench and its floor in the Spawn guild"
        }
    }

    fun place(local: JobPoint) = table.offset(
        right.x * local.x + front.x * local.z, local.y, right.z * local.x + front.z * local.z,
    )

    fun frame(parts: List<JobPart>) = parts.map { part ->
        part.copy(at = place(part.at), yaw = part.yaw + rotation, worldLight = true)
    }

    fun directionHint(feet: JobPoint, look: JobPoint): String? {
        val delta = feet - table
        val ahead = delta.dot(front)
        return when {
            kotlin.math.abs(delta.dot(right)) > 1.65 || ahead !in .45..3.25 -> if (packing) "front" else "mint-front"
            ahead < .95 -> "back"
            look.dot(front) > -.1 -> if (packing) "look" else "mint-front"
            else -> null
        }
    }

    /** One shared trestle, two drawer banks and a clear knee space. No per-player copies of the cabinetry. */
    val furniture = frame(buildList {
        val oak = Material.SPRUCE_PLANKS
        val walnut = Material.DARK_OAK_PLANKS
        val brass = Material.GOLD_BLOCK
        val trim = if (packing) Material.DARK_PRISMARINE else Material.OXIDIZED_COPPER
        val span = if (packing) 3.38 else 2.84
        fun plank(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            add(JobPart(key, JobPoint(x, y, z), mat, w, h, d))
        }
        plank("counter", oak, .0, -.08, .0, span, .16, 1.16)
        plank("edge", walnut, .0, -.123, .574, span + .012, .086, .045)
        plank("brace", walnut, .0, -.73, -.39, span - .62, .13, .14)
        for (side in listOf(-1, 1)) {
            val x = side * (span / 2 - .476)
            plank("bank$side", Material.STRIPPED_DARK_OAK_WOOD, x, -.55, .0, .74, .78, .97)
            plank("foot$side", walnut, x, -.886, .0, .836, .108, 1.044)
            for (row in 0..1) {
                val y = -.665 + row * .302
                plank("drawer$side-$row", trim, x, y, .507, .634, .248, .044)
                plank("pull$side-$row", brass, x, y, .552, .217, .054, .046)
            }
        }
        if (packing) {
            plank("shelf", walnut, .0, .141, -.35, 3.296, .282, .412)
            plank("backboard", Material.STRIPPED_DARK_OAK_WOOD, .0, .556, -.528, 3.286, .548, .076)
            plank("cornice", oak, .0, .862, -.465, 3.334, .064, .214)
            plank("rail", brass, .0, .24, -.139, 3.284, .032, .014)
            for (side in listOf(-1, 1)) {
                plank("cheek$side", walnut, 1.607 * side, .556, -.349, .068, .548, .376)
            }
            SAMPLE_X.forEachIndexed { i, x ->
                plank("pad$i", trim, x, PAD_Y - .023, SAMPLE_Z, .474, .046, .321)
            }
            plank("packing-mat", trim, .0, .012, BOX_Z, 1.096, .024, .632)
        } else addAll(stellaPress())
    })

    val idle = frame(when (station) {
        GuildStation.PACKING -> OriginGuildCase(GuildOrder.BAKER, listOf(Material.WHEAT, Material.EGG, Material.HONEY_BOTTLE,
            Material.FEATHER, Material.CARROT, Material.EMERALD), GuildRibbon.RED).parts()
        GuildStation.MINTING -> OriginStellaCase(StellaDie.MINER, StellaDie.entries.take(3)).parts()
    }.map { it.copy(target = null, glow = null, focusTarget = null) })

    companion object {
        private fun point(value: String): JobPoint {
            val xyz = value.split(',').map { it.trim().toDouble() }
            require(xyz.size == 3 && xyz.all(Double::isFinite)) { "Invalid guild table position: $value" }
            return JobPoint(xyz[0], xyz[1], xyz[2])
        }
    }
}
