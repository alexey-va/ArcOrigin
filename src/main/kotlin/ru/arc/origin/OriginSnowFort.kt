package ru.arc.origin

import org.bukkit.Material
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal fun Material.isSnowShovel() = when (this) {
    Material.WOODEN_SHOVEL, Material.STONE_SHOVEL, Material.COPPER_SHOVEL, Material.IRON_SHOVEL,
    Material.GOLDEN_SHOVEL, Material.DIAMOND_SHOVEL, Material.NETHERITE_SHOVEL -> true
    else -> false
}

internal data class SnowFortHit(val wall: SnowFort, val index: Int, val distance: Double)

/** Each column is a block wide. A hole has the same boundaries as the brick that filled it. */
internal class SnowFort private constructor(
    val owner: UUID, val columns: Int, val bricks: List<JobPart>, val floors: List<JobPoint>,
) {
    private val cells = bricks.map { it.snowBounds() }
    val bounds = cells.drop(1).fold(cells.first().clone(), BoundingBox::union)
    private val shotEnvelope = bounds.clone().expand(OriginSantaPose.SNOWBALL_RADIUS)
    private val shotBounds = cells.map { it.clone().expand(OriginSantaPose.SNOWBALL_RADIUS) }
    private val intact = BooleanArray(cells.size) { true }
    var expires = 0L

    fun missing(index: Int) = !intact[index]
    val damaged get() = intact.any { !it }
    val gone get() = intact.none { it }

    fun frame(): List<JobPart> = buildList {
        for ((i, part) in bricks.withIndex()) {
            if (!intact[i]) continue
            if (i >= columns) add(part) else {
                // The ice foot and the snow above form one solid, removable brick.
                val rim = .16
                add(part.copy(key = "ice-$i", material = Material.PACKED_ICE,
                    at = part.at.offset(dy = (rim - part.height) / 2), height = rim))
                add(part.copy(at = part.at.offset(dy = rim / 2), height = part.height - rim))
            }
        }
    }

    fun hit(from: Vector, ray: Vector, reach: Double, projectile: Boolean, holes: Boolean): SnowFortHit? {
        val envelope = if (projectile) shotEnvelope else bounds
        if (!envelope.contains(from) && envelope.rayTrace(from, ray, reach) == null) return null
        val boxes = if (projectile) shotBounds else cells
        var nearest: SnowFortHit? = null
        for (i in boxes.indices) {
            if (!holes && !intact[i]) continue
            val box = boxes[i]
            val limit = nearest?.distance ?: reach
            val d = if (box.contains(from)) .0 else box.rayTrace(from, ray, limit)?.hitPosition?.distance(from) ?: continue
            if (d <= limit && (d < limit || nearest == null || intact[i])) nearest = SnowFortHit(this, i, d)
        }
        return nearest
    }

    private inline fun neighbours(i: Int, visit: (Int) -> Unit) {
        if (i >= columns) visit(i - columns)
        if (i + columns < intact.size) visit(i + columns)
        if (i % columns > 0) visit(i - 1)
        if (i % columns < columns - 1) visit(i + 1)
    }

    /** A slit keeps its lintel. Only pieces cut off from every supported foot fall away with the hit. */
    fun breakAt(i: Int) {
        intact[i] = false
        val connected = BooleanArray(intact.size)
        val queue = ArrayDeque<Int>()
        fun support(index: Int) {
            if (!intact[index] || connected[index]) return
            connected[index] = true
            queue.addLast(index)
        }
        for (foot in 0 until columns) support(foot)
        while (queue.isNotEmpty()) neighbours(queue.removeFirst(), ::support)
        connected.copyInto(intact)
    }

    fun patch(i: Int): Boolean {
        if (intact[i]) return false
        var supported = i < columns
        neighbours(i) { if (intact[it]) supported = true }
        if (supported) intact[i] = true
        return supported
    }

    companion object {
        /** Align to the paving so separately prepared walls can meet end to end or at right angles. */
        fun shape(owner: UUID, base: JobPoint, diameter: Double, look: Vector,
            support: (JobPoint, Double) -> JobPoint?): SnowFort? {
            val acrossX = abs(look.z) >= abs(look.x)
            val half = 1 + (diameter / 2 + 1e-8).roundToInt()
            val columns = half * 2 + 1
            val center = JobPoint(floor(base.x) + .5, base.y, floor(base.z) + .5)
            val top = base.y + 2.14 + diameter * .32
            // A standing player can fire through the same eye-level course on every size of wall.
            val sill = base.y + .94
            val lintel = base.y + 2.04
            val courses = ceil(top - lintel).toInt()
            val feet = (-half..half).map { offset ->
                val at = if (acrossX) center.offset(dx = offset.toDouble()) else center.offset(dz = offset.toDouble())
                val height = top - base.y + if ((offset + half) % 2 == 0) .45 else .0
                support(at, height) ?: return null
            }
            val parts = buildList {
                for (row in 0 until 2 + courses) for ((column, foot) in feet.withIndex()) {
                    val low = when (row) {
                        0 -> foot.y
                        1 -> sill
                        else -> lintel + (top - lintel) * (row - 2) / courses
                    }
                    val high = when (row) {
                        0 -> sill
                        1 -> lintel
                        else -> lintel + (top - lintel) * (row - 1) / courses +
                            if (row == 1 + courses && column % 2 == 0) .45 else .0
                    }
                    val thickness = (if (row == 0) .91 else .79) + .065 * ((row + column) % 2)
                    add(JobPart("brick-$column-$row", foot.copy(y = (low + high) / 2), Material.SNOW_BLOCK,
                        if (acrossX) 1.0 else thickness, high - low, if (acrossX) thickness else 1.0, worldLight = true))
                }
            }
            return SnowFort(owner, columns, parts, feet)
        }
    }
}

internal fun Collection<SnowFort>.fortHit(
    from: Vector, ray: Vector, reach: Double, projectile: Boolean = false, repairFor: UUID? = null,
): SnowFortHit? {
    var nearest: SnowFortHit? = null
    for (wall in this) {
        val limit = nearest?.distance ?: reach
        val p = limit + OriginSantaPose.SNOWBALL_RADIUS
        val box = wall.bounds
        if (from.x < box.minX - p || from.x > box.maxX + p || from.z < box.minZ - p || from.z > box.maxZ + p ||
            from.y < box.minY - p || from.y > box.maxY + p) continue
        nearest = wall.hit(from, ray, limit, projectile, repairFor == wall.owner) ?: nearest
    }
    return nearest
}
