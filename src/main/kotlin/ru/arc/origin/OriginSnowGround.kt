package ru.arc.origin

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import ru.arc.paper.scene.PaperSpatialSpace
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Main-thread, read-only terrain query. Guard the whole step before reading any block. */
internal class OriginSnowGround(private val world: World) {
    private val space = PaperSpatialSpace()

    fun roll(player: Player, from: JobPoint, dx: Double, dz: Double, diameter: Double): JobPoint? {
        if (dx !in -0.25..0.25 || dz !in -0.25..0.25) return null
        return place(player, from, from.offset(dx = dx, dz = dz), diameter, diameter, rolling = true)
    }

    fun fits(player: Player, base: JobPoint, diameter: Double, height: Double): Boolean =
        place(player, base, base, diameter, height, rolling = false) != null

    private fun place(player: Player, from: JobPoint, to: JobPoint, diameter: Double, height: Double,
        rolling: Boolean): JobPoint? {
        if (diameter !in .65..1.9 || height !in .1..8.0 ||
            !from.x.isFinite() || !from.y.isFinite() || !from.z.isFinite()) return null
        val probe = SnowGroundProbe(from, to, diameter, height, rolling)
        val area = probe.blocks
        if (!space.known(world, area, player)) return null
        for (x in area.minX.toInt() until area.maxX.toInt())
            for (z in area.minZ.toInt() until area.maxZ.toInt())
                for (y in area.minY.toInt() until area.maxY.toInt()) {
                    val block = world.getBlockAt(x, y, z)
                    val type = block.type
                    if (type.isAir) continue
                    val data = block.blockData
                    when {
                        data is Snow -> probe.snow(x, y, z, data.layers)
                        block.isLiquid || (data is Waterlogged && data.isWaterlogged) ||
                            type == Material.POWDER_SNOW || type == Material.BARRIER ->
                            probe.obstacle(BoundingBox.of(block))
                        else -> for (box in block.collisionShape.boundingBoxes) {
                            probe.solid(box.clone().shift(x.toDouble(), y.toDouble(), z.toDouble()))
                        }
                    }
                }
        return probe.landing()
    }
}

/** Accumulate native boxes once. The leading edge can lift over a slab before the centre reaches it. */
internal class SnowGroundProbe(
    private val from: JobPoint, private val to: JobPoint, diameter: Double, private val height: Double,
    private val rolling: Boolean,
) {
    private val radius = diameter / 2 - EPSILON
    private val highestStep = from.y + if (rolling) STEP else 0.0
    private val sweep = BoundingBox(
        minOf(from.x, to.x) - radius, from.y - STEP - EPSILON, minOf(from.z, to.z) - radius,
        maxOf(from.x, to.x) + radius, highestStep + height, maxOf(from.z, to.z) + radius,
    )
    // Include the block below the lowest possible landing. Fences extend above their own cell.
    val blocks = BoundingBox(
        floor(sweep.minX), floor(sweep.minY) - 1, floor(sweep.minZ),
        ceil(sweep.maxX), ceil(sweep.maxY), ceil(sweep.maxZ),
    )
    private var center = Double.NEGATIVE_INFINITY
    private var floorY = Double.NEGATIVE_INFINITY
    private var ceiling = Double.POSITIVE_INFINITY

    fun snow(x: Int, y: Int, z: Int, layers: Int) {
        // The visible drift includes the first layer, which has no native collision.
        solid(BoundingBox(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + layers / 8.0, z + 1.0))
    }

    fun obstacle(box: BoundingBox) {
        if (sweep.overlaps(box)) ceiling = minOf(ceiling, box.minY)
    }

    fun solid(box: BoundingBox) {
        if (!sweep.overlaps(box)) return
        if (box.maxY > highestStep + EPSILON || box.widthX < .5 || box.widthZ < .5) {
            obstacle(box)
            return
        }
        // A trailing step still intersects the sweep, but must stop lifting the ball once it has passed.
        if (box.minX >= to.x + radius || box.maxX <= to.x - radius ||
            box.minZ >= to.z + radius || box.maxZ <= to.z - radius) return
        floorY = maxOf(floorY, box.maxY)
        if (to.x >= box.minX && to.x < box.maxX && to.z >= box.minZ && to.z < box.maxZ)
            center = maxOf(center, box.maxY)
    }

    fun landing(): JobPoint? {
        if (!center.isFinite() || floorY - center > STEP + EPSILON) return null
        if (!rolling && abs(floorY - from.y) > EPSILON) return null
        if (maxOf(from.y, floorY) + height > ceiling + EPSILON) return null
        return to.copy(y = floorY)
    }

    private companion object {
        const val STEP = .6
        const val EPSILON = .00001
    }
}
