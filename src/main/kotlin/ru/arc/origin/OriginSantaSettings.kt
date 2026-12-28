package ru.arc.origin

import org.bukkit.Location
import org.bukkit.World
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.warn
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class OriginSantaSettings(
    val actor: OriginPlazaProp,
    val presents: OriginPlazaProp,
    val greetRange: Double,
    val waveCooldownTicks: Int,
    val reach: Double,
) {
    companion object {
        fun read(source: Config, props: List<OriginPlazaProp>): OriginSantaSettings? {
            val winter = source.map<Any?>("plaza-decor.new-year", emptyMap())
            val cfg = winter["santa"] as? Map<*, *> ?: return null
            if (winter["enabled"] != true || cfg["enabled"] != true) return null
            val actor = props.singleOrNull { !it.repair && it.item == "arc_frost:ded_moroz" }
            val boxes = props.singleOrNull { it.dailyGift }
            val range = (cfg["greet-range"] ?: 6.5).toString().toDoubleOrNull()
            val cooldown = (cfg["wave-cooldown-ticks"] ?: 360).toString().toIntOrNull()
            val reach = (cfg["reach"] ?: 4.25).toString().toDoubleOrNull()
            if (actor == null || boxes == null || actor.scale != actor.scaleX || actor.scale != actor.scaleY ||
                hypot(actor.x - boxes.x, actor.z - boxes.z) !in .8..4.0 || abs(actor.y - boxes.y) > 1 ||
                range == null || range !in 2.0..12.0 || cooldown == null || cooldown !in 80..2400 ||
                reach == null || reach !in 1.5..4.5
            ) {
                warn("Skipping Santa interaction: expected one actor and one nearby gift with valid range and cooldown")
                return null
            }
            return OriginSantaSettings(actor, boxes, range, cooldown, reach)
        }
    }
}

/** Match the three separate parcels, including their bows. Gaps between them belong to the path. */
internal class OriginSantaParcels(private val prop: OriginPlazaProp) {
    private val angle = Math.toRadians(prop.yaw.toDouble())
    private val c = cos(angle)
    private val s = sin(angle)
    private val floor = prop.y - prop.scaleY * .5

    private fun center(x: Double, z: Double): JobPoint {
        val dx = (8 - x) * prop.scaleX / 16
        val dz = (8 - z) * prop.scale / 16
        return JobPoint(prop.x + c * dx - s * dz, floor, prop.z + s * dx + c * dz)
    }

    private fun box(x: Double, z: Double, w: Double, d: Double, h: Double): OriginWorkshopAabb {
        val base = center(x, z)
        val rx = (abs(c) * w * prop.scaleX + abs(s) * d * prop.scale) / 32
        val rz = (abs(s) * w * prop.scaleX + abs(c) * d * prop.scale) / 32
        return OriginWorkshopAabb(base.x - rx, floor, base.z - rz, base.x + rx,
            floor + h * prop.scaleY / 16, base.z + rz)
    }

    // From the lid extents in arc_frost/models.py. The tall teal parcel anchors the two text rows.
    val boxes = listOf(
        box(1.10, 3.90, 14.2, 13.3, 13.5),
        box(15.40, 3.83, 13.2, 12.51, 16.55),
        box(10.08, 14.78, 9.57, 8.45, 9.1),
    )
    val controls = boxes.withIndex().associate { (index, box) -> "santa-$index" to box }

    fun label(world: World?): Location {
        val gift = center(15.40, 3.83)
        return Location(world, gift.x, boxes[1].maxY + .17, gift.z)
    }

    fun distance(from: JobPoint, direction: JobPoint, reach: Double): Double? =
        boxes.mapNotNull { originWorkshopRayAabbHit(from, direction, it, reach) }.minOrNull()
}
