package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.paper.scene.PaperSpatialSpace
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sign

private const val EPS = .00001
private const val GRID = 8
internal const val CHALK_WIDTH = 1f / GRID
internal const val CHALK_STEPS = 8

/** A chalk square lies wholly on one tread. The same X/Z under a bridge is a different square. */
internal data class ChalkCell(val x: Int, val y: Double, val z: Int) {
    val blockX get() = Math.floorDiv(x, GRID)
    val blockY get() = floor(y - EPS).toInt()
    val blockZ get() = Math.floorDiv(z, GRID)

    fun center(world: World) = Location(world, (x + .5) / GRID, y, (z + .5) / GRID)

    /** Visit edge-connected squares in travel order. A flick is a new dot, never a long straight slash. */
    inline fun lineTo(end: ChalkCell, visit: (ChalkCell, Double) -> Unit) {
        val dx = abs(end.x - x)
        val dz = abs(end.z - z)
        if (dx + dz in 2..CHALK_STEPS && abs(end.y - y) <= .5) {
            var ix = 0
            var iz = 0
            while (ix + iz < dx + dz - 1) {
                if ((2 * ix + 1) * dz <= (2 * iz + 1) * dx) ix++ else iz++
                visit(ChalkCell(x + ix * (end.x - x).sign, y, z + iz * (end.z - z).sign), end.y)
            }
        }
        visit(end, end.y)
    }
}

/** Main thread only. Trace the visible outline (including thin snow) before accepting the support. */
internal class OriginChalkSurface(private val world: World) {
    private val space = PaperSpatialSpace()
    var walls: Collection<SnowFort> = emptyList()

    fun aim(player: Player, eye: Location, reach: Double): ChalkCell? =
        trace(player, eye, eye.direction, reach)

    fun visible(player: Player, eye: Location, reach: Double, cell: ChalkCell): Boolean {
        val ray = cell.center(world).subtract(eye).toVector()
        val distance = ray.length()
        if (distance <= EPS || distance > reach) return false
        return trace(player, eye, ray.multiply(1.0 / distance), distance + EPS) == cell
    }

    private fun trace(player: Player, eye: Location, ray: Vector, reach: Double): ChalkCell? {
        if (ray.y >= 0.0 || reach <= 0.0) return null
        val from = eye.toVector()
        val end = from.clone().add(ray.clone().multiply(reach))
        if (!space.known(world, BoundingBox.of(from, end).expand(.001), player)) return null
        val hit = world.rayTraceBlocks(eye, ray, reach, FluidCollisionMode.ALWAYS, false) ?: return null
        if (hit.hitBlockFace != BlockFace.UP) return null
        val block = hit.hitBlock ?: return null
        val at = hit.hitPosition
        if (at.distanceSquared(from) > (reach + EPS) * (reach + EPS)) return null
        if (walls.isNotEmpty() && walls.fortHit(from, ray, at.distance(from)) != null) return null
        val x = floor(at.x * GRID).toInt().coerceIn(block.x * GRID, block.x * GRID + GRID - 1)
        val z = floor(at.z * GRID).toInt().coerceIn(block.z * GRID, block.z * GRID + GRID - 1)
        val y = height(block, x, z) ?: return null
        return if (abs(y - at.y) < EPS) ChalkCell(x, y, z) else null
    }

    /** The collision surface of snow is one layer below the visible surface. */
    private fun height(block: Block, x: Int, z: Int): Double? {
        val type = block.type
        if (type.isAir || type == Material.POWDER_SNOW || type == Material.BARRIER || block.isLiquid) return null
        val data = block.blockData
        if (data is Snow) return block.y + data.layers / 8.0
        if (data is Waterlogged && data.isWaterlogged) return null
        val left = x.toDouble() / GRID - block.x
        val back = z.toDouble() / GRID - block.z
        var top = .0
        for (box in block.collisionShape.boundingBoxes) {
            if (box.minX <= left + EPS && box.maxX >= left + CHALK_WIDTH - EPS &&
                box.minZ <= back + EPS && box.maxZ >= back + CHALK_WIDTH - EPS) {
                top = maxOf(top, box.maxY)
            }
        }
        return if (top > .0 && top <= 1.0) block.y + top else null
    }

    fun supported(cell: ChalkCell): Boolean {
        if (!world.isChunkLoaded(cell.blockX shr 4, cell.blockZ shr 4)) return false
        val block = world.getBlockAt(cell.blockX, cell.blockY, cell.blockZ)
        if (height(block, cell.x, cell.z) != cell.y) return false
        return cell.y < cell.blockY + 1.0 || cell.blockY + 1 >= world.maxHeight ||
            world.getBlockAt(cell.blockX, cell.blockY + 1, cell.blockZ).type.isAir
    }
}
