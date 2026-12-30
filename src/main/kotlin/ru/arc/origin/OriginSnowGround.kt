package ru.arc.origin

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import ru.arc.paper.scene.PaperSpatialSpace
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

internal data class SnowFall(val velocity: JobPoint)
internal data class SnowStep(
    val base: JobPoint, val fall: SnowFall?, val travel: Double, val spin: Double, val yaw: Double?,
)

/** Main-thread, read-only terrain query. Guard the whole step before reading any block. */
internal class OriginSnowGround(private val world: World) {
    private val space = PaperSpatialSpace()

    fun step(player: Player, from: JobPoint, push: JobPoint?, diameter: Double, fall: SnowFall?): SnowStep? {
        val motion = fall?.velocity ?: push ?: return null
        val distance = hypot(motion.x, motion.z)
        if (diameter !in .65..1.9 || distance !in .0..(.5 + EPSILON) ||
            (fall == null && distance < EPSILON) || (fall != null && motion.y !in -MAX_DROP..0.0)) return null
        val to = from.offset(dx = motion.x, dz = motion.z)
        return terrain(player, from, to, diameter, OriginSnowFigure.rollingHeight(diameter),
            rolling = true, checkLip = fall == null)?.step(fall)
    }

    fun fits(player: Player, base: JobPoint, diameter: Double, height: Double): Boolean =
        terrain(player, base, base, diameter, height, rolling = false)?.landing() != null

    /** Upper balls need clearance without an independent block supporting each one. */
    fun clear(player: Player, base: JobPoint, diameter: Double, height: Double): Boolean =
        terrain(player, base, base, diameter, height, rolling = false)?.clear() == true

    private fun terrain(player: Player, from: JobPoint, to: JobPoint, diameter: Double, height: Double,
        rolling: Boolean, checkLip: Boolean = false): SnowGroundProbe? {
        if (diameter !in .01..1.9 || height !in .01..8.0 ||
            !from.x.isFinite() || !from.y.isFinite() || !from.z.isFinite()) return null
        val probe = SnowGroundProbe(from, to, diameter, height, rolling, checkLip)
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
        return probe
    }
}

private const val STEP = .6
private const val MAX_DROP = .9
private const val EPSILON = .00001

/** A bounded snapshot of the swept step, including the block below for tall fence collisions. */
internal class SnowGroundProbe(
    private val from: JobPoint, private val to: JobPoint, private val diameter: Double, private val height: Double,
    private val rolling: Boolean, checkLip: Boolean = rolling,
) {
    private val radius = diameter / 2 - EPSILON
    private val highestStep = from.y + if (rolling) STEP else 0.0
    // At take-off look one radius farther along the push. A wall beyond this tick's endpoint can
    // still prevent the rear from ever clearing the old platform. Airborne ticks need only their path.
    private val ahead = if (checkLip) {
        val dx = to.x - from.x
        val dz = to.z - from.z
        val stride = maxOf(abs(dx), abs(dz))
        if (stride > EPSILON) to.offset(dx = dx * radius / stride, dz = dz * radius / stride) else to
    } else to
    private val sweep = BoundingBox(
        minOf(from.x, ahead.x) - radius, from.y - MAX_DROP - EPSILON, minOf(from.z, ahead.z) - radius,
        maxOf(from.x, ahead.x) + radius, highestStep + height, maxOf(from.z, ahead.z) + radius,
    )
    val blocks = BoundingBox(
        floor(sweep.minX), floor(sweep.minY) - 1, floor(sweep.minZ),
        ceil(sweep.maxX), ceil(sweep.maxY), ceil(sweep.maxZ),
    )
    private val surfaces = mutableListOf<BoundingBox>()
    private val obstacles = mutableListOf<BoundingBox>()

    fun snow(x: Int, y: Int, z: Int, layers: Int) {
        // The visible drift includes the first layer, which has no native collision.
        solid(BoundingBox(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + layers / 8.0, z + 1.0))
    }

    fun obstacle(box: BoundingBox) {
        if (sweep.overlaps(box)) obstacles += box
    }

    fun solid(box: BoundingBox) {
        if (!sweep.overlaps(box)) return
        if (box.widthX < .5 || box.widthZ < .5 || box.height > 1.0) obstacles += box else surfaces += box
    }

    private fun BoundingBox.under(at: JobPoint) =
        at.x >= minX && at.x < maxX && at.z >= minZ && at.z < maxZ

    private fun BoundingBox.touches(at: JobPoint) =
        minX < at.x + radius && maxX > at.x - radius && minZ < at.z + radius && maxZ > at.z - radius

    private fun BoundingBox.crosses(target: JobPoint) =
        minX < maxOf(from.x, target.x) + radius && maxX > minOf(from.x, target.x) - radius &&
            minZ < maxOf(from.z, target.z) + radius && maxZ > minOf(from.z, target.z) - radius

    private fun support(at: JobPoint, limit: Double): Double = surfaces.maxOfOrNull {
        if (it.maxY <= limit + EPSILON && it.under(at)) it.maxY else Double.NEGATIVE_INFINITY
    } ?: Double.NEGATIVE_INFINITY

    fun clear(): Boolean = surfaces.none { it.maxY > from.y + EPSILON } &&
        obstacles.none { it.maxY > from.y + EPSILON }

    fun landing(): JobPoint? {
        val center = support(to, highestStep)
        if (center < from.y - STEP - EPSILON) return null
        var floorY = center
        var ceiling = Double.POSITIVE_INFINITY
        for (box in surfaces) {
            if (box.maxY > highestStep + EPSILON && box.crosses(to)) ceiling = minOf(ceiling, box.minY)
            else if (box.touches(to)) {
                // A rounded ball that just landed against the rear edge must not climb back up it.
                if (rolling && box.maxY > from.y + EPSILON && box.contact(to) <= from.y + EPSILON) continue
                floorY = maxOf(floorY, box.maxY)
            }
        }
        if (floorY - center > STEP + EPSILON || !rolling && abs(floorY - from.y) > EPSILON) return null
        val top = maxOf(from.y, floorY) + height
        if (top > ceiling + EPSILON || obstacles.any { it.maxY > minOf(from.y, floorY) - STEP &&
                it.minY < top && it.crosses(to) })
            return null
        return to.copy(y = floorY)
    }

    fun step(fall: SnowFall?): SnowStep? {
        val dx = to.x - from.x
        val dz = to.z - from.z
        val distance = hypot(dx, dz)
        val yaw = if (distance > EPSILON) atan2(dx, dz) else null
        // A supported change of snow depth stays a walking step. At a ledge the rear must keep moving
        // even after a tiny last push, until the whole curved underside has cleared the lip.
        if (fall == null) {
            val center = support(to, highestStep)
            if (center >= from.y - STEP - EPSILON && center >= minOf(from.y, support(from, from.y)) - .25 - EPSILON) {
                val base = landing() ?: return null
                return SnowStep(base, null, distance, 2 * distance / diameter, yaw)
            }
        }
        val speed = minOf(MAX_DROP, .08 - (fall?.velocity?.y ?: .0))
        val base = if (fall == null) {
            val launch = descend(to, speed) ?: return null
            // Refuse the push while still safely grounded if the opening is too narrow.
            val stop = advance(ahead, speed) ?: return null
            if (stop.x != ahead.x || stop.z != ahead.z) {
                val lower = support(stop, from.y)
                if (surfaces.any { it.under(from) && it.contact(stop) > lower + EPSILON }) return null
            }
            launch
        } else advance(to, speed) ?: return null
        val moved = hypot(base.x - from.x, base.z - from.z)
        val travel = if (fall == null) distance * supportedFraction(dx, dz) else .0
        val spin = 2 * moved / diameter
        if (abs(base.y - support(base, from.y)) <= EPSILON)
            return SnowStep(base, null, travel, spin, yaw.takeIf { moved > EPSILON })
        if (moved < EPSILON && base.y >= from.y - EPSILON) return null
        val forward = when {
            moved + EPSILON < distance -> .0
            fall == null -> distance.coerceIn(.18, .32) / distance
            else -> .97
        }
        val velocity = JobPoint((base.x - from.x) * forward, -speed, (base.z - from.z) * forward)
        return SnowStep(base, SnowFall(velocity), travel, spin, yaw.takeIf { moved > EPSILON })
    }

    /** Count the part before the centre crossed the edge, never airborne drift or vertical distance. */
    private fun supportedFraction(dx: Double, dz: Double): Double {
        fun exit(position: Double, change: Double, low: Double, high: Double) = when {
            change > EPSILON -> (high - position) / change
            change < -EPSILON -> (low - position) / change
            else -> 1.0
        }
        var fraction = .0
        for (box in surfaces) {
            if (!box.under(from) || abs(box.maxY - from.y) > STEP) continue
            fraction = maxOf(fraction, minOf(1.0, exit(from.x, dx, box.minX, box.maxX),
                exit(from.z, dz, box.minZ, box.maxZ)))
        }
        return fraction
    }

    /** The ball's bottom when its curved underside just touches the nearest point of this upper face. */
    private fun BoundingBox.contact(at: JobPoint): Double {
        val dx = at.x - at.x.coerceIn(minX, maxX)
        val dz = at.z - at.z.coerceIn(minZ, maxZ)
        val chord = radius * radius - dx * dx - dz * dz
        return if (chord > .0) maxY - radius + sqrt(chord) else Double.NEGATIVE_INFINITY
    }

    /** Brake at the last clear fraction of this step. Reuse the snapshot, never re-read the world. */
    private fun advance(target: JobPoint, speed: Double): JobPoint? {
        descend(target, speed)?.let { return it }
        var best = descend(from, speed) ?: return null
        var low = .0
        var high = 1.0
        // Even a two-block approach is resolved to less than the collision tolerance.
        repeat(18) {
            val fraction = (low + high) / 2
            val point = from.offset(dx = (target.x - from.x) * fraction, dz = (target.z - from.z) * fraction)
            val next = descend(point, speed)
            if (next == null) high = fraction else {
                low = fraction
                best = next
            }
        }
        return best
    }

    private fun descend(target: JobPoint, speed: Double): JobPoint? {
        var y = from.y - speed
        for (box in surfaces) {
            if (box.minY >= from.y + height - EPSILON) continue
            // Walls and thin obstacles block the entire horizontal sweep, including a diagonal corner.
            if (box.maxY > from.y + radius + EPSILON && box.crosses(target)) return null
            if (box.touches(target)) y = maxOf(y, box.contact(target))
        }
        if (y > from.y + EPSILON) return null
        if (obstacles.any { it.maxY >= y - EPSILON && it.minY < from.y + height - EPSILON && it.crosses(target) })
            return null
        return target.copy(y = y)
    }
}
