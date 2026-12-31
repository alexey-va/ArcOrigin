package ru.arc.origin

import org.bukkit.HeightMap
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
import kotlin.math.sign
import kotlin.math.sqrt

internal data class SnowFall(val velocity: JobPoint)
internal data class SnowStep(
    val base: JobPoint, val fall: SnowFall?, val travel: Double, val spin: Double, val yaw: Double?,
)

/** Main-thread, read-only terrain query. Guard the whole step before reading any block. */
internal class OriginSnowGround(private val world: World) {
    private val space = PaperSpatialSpace()

    /** A carried ball can clip walls. Only sample the ground under its centre for stairs and drops.
     * An unsent column, deep void or obstruction never prevents horizontal following. */
    fun rollingFloor(player: Player, at: JobPoint): Double {
        val x = floor(at.x).toInt()
        val z = floor(at.z).toInt()
        val high = at.y + STEP + EPSILON
        val low = floor(at.y - 4.0).toInt()
        val column = BoundingBox(x.toDouble(), low.toDouble(), z.toDouble(), x + 1.0, high, z + 1.0)
        if (!space.known(world, column, player)) return at.y
        for (y in floor(high).toInt() downTo low) {
            val block = world.getBlockAt(x, y, z)
            if (block.type.isAir) continue
            val top = when {
                block.type == Material.SNOW -> y + (block.blockData as Snow).layers / 8.0
                block.isLiquid -> y + 1.0
                else -> block.collisionShape.boundingBoxes.maxOfOrNull { box ->
                    if (at.x - x in box.minX..box.maxX && at.z - z in box.minZ..box.maxZ &&
                        y + box.maxY <= high) y + box.maxY else Double.NEGATIVE_INFINITY
                } ?: continue
            }
            if (top.isFinite() && top <= high) return top
        }
        return at.y
    }

    fun step(player: Player, from: JobPoint, push: JobPoint?, diameter: Double, fall: SnowFall?): SnowStep? {
        val motion = fall?.velocity ?: push ?: return null
        val distance = hypot(motion.x, motion.z)
        if (diameter !in .65..SNOW_ROLLED || distance !in .0..(.5 + EPSILON) ||
            (fall == null && distance < EPSILON) || (fall != null && motion.y !in -MAX_DROP..0.0)) return null
        val to = from.offset(dx = motion.x, dz = motion.z)
        return terrain(player, from, to, diameter, OriginSnowFigure.rollingHeight(diameter),
            rolling = true, checkLip = fall == null)?.step(fall)
    }

    fun fits(player: Player, base: JobPoint, diameter: Double, height: Double): Boolean =
        terrain(player, base, base, diameter, height, rolling = false)?.landing() != null

    /** The aim is the top face under the centre. Putting the ball down resets its rotation. */
    fun placement(player: Player, at: JobPoint, diameter: Double): JobPoint? {
        if (diameter !in .65..SNOW_ROLLED) return null
        return terrain(player, at, at, diameter, diameter, rolling = true)?.placement()
    }

    /** A tier removed from a stack needs a real rolling surface near the player's feet. */
    fun nearby(player: Player, at: JobPoint, diameter: Double): JobPoint? =
        terrain(player, at, at, diameter, OriginSnowFigure.rollingHeight(diameter), rolling = true)?.landing()

    /** Each column stands on its own patch of paving or drift, including uneven snow layers. */
    fun wallFoot(player: Player, at: JobPoint, height: Double): JobPoint? =
        terrain(player, at, at, 1.0, height, rolling = true)?.landing()

    /** Upper balls need clearance without an independent block supporting each one. */
    fun clear(player: Player, base: JobPoint, diameter: Double, height: Double): Boolean =
        terrain(player, base, base, diameter, height, rolling = false)?.clear() == true

    /** The ten interlocking parts of each ball share most of their cells.
     * Visit each column once, never ask for a collision shape above WORLD_SURFACE. */
    fun clearParts(player: Player, parts: List<JobPart>): Boolean {
        val boxes = parts.map { it.snowBounds() }
        val bounds = boxes.first().clone()
        boxes.forEach(bounds::union)
        if (!space.known(world, bounds, player)) return boxes.all { space.clearBounds(world, it, player) }
        val minY = floor(bounds.minY + EPSILON).toInt()
        val maxY = ceil(bounds.maxY - EPSILON).toInt() - 1
        for (x in floor(bounds.minX + EPSILON).toInt() until ceil(bounds.maxX - EPSILON).toInt())
            for (z in floor(bounds.minZ + EPSILON).toInt() until ceil(bounds.maxZ - EPSILON).toInt()) {
                val top = minOf(maxY, world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE))
                for (y in minY..top) {
                    val block = world.getBlockAt(x, y, z)
                    if (block.type.isAir) continue
                    for (local in block.collisionShape.boundingBoxes) {
                        val box = local.clone().shift(x.toDouble(), y.toDouble(), z.toDouble())
                        if (boxes.any { it.overlaps(box) }) return false
                    }
                }
            }
        return true
    }

    private fun terrain(player: Player, from: JobPoint, to: JobPoint, diameter: Double, height: Double,
        rolling: Boolean, checkLip: Boolean = false): SnowGroundProbe? {
        if (diameter !in .01..SNOW_MAXIMUM || height !in .01..SNOW_MAXIMUM ||
            !from.x.isFinite() || !from.y.isFinite() || !from.z.isFinite()) return null
        val probe = SnowGroundProbe(from, to, diameter, height, rolling, checkLip)
        if (!read(player, probe, probe.blocks)) return null
        // A wide ball on level ground needs only its actual step, never a speculative launch corridor.
        if (checkLip && !probe.onPath() && probe.lipBlocks != probe.blocks &&
            !read(player, probe, probe.lipBlocks, skip = probe.blocks)) return null
        return probe
    }

    private fun read(player: Player, probe: SnowGroundProbe, area: BoundingBox, skip: BoundingBox? = null): Boolean {
        if (!space.known(world, area, player)) return false
        for (x in area.minX.toInt() until area.maxX.toInt())
            for (z in area.minZ.toInt() until area.maxZ.toInt()) {
                if (skip != null && x >= skip.minX && x < skip.maxX && z >= skip.minZ && z < skip.maxZ) continue
                // WORLD_SURFACE includes every non-air cell, even the first snow layer and fluids.
                val top = minOf(area.maxY.toInt() - 1, world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE))
                for (y in area.minY.toInt()..top) {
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
            }
        return true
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
    // Include the outward turn at an edge in the guarded snapshot. In flight only sweep this tick.
    private val ahead = if (checkLip) to.offset(dx = sign(to.x - from.x) * radius,
        dz = sign(to.z - from.z) * radius) else to
    private val sweep = BoundingBox(
        minOf(from.x, ahead.x) - radius, from.y - MAX_DROP - EPSILON, minOf(from.z, ahead.z) - radius,
        maxOf(from.x, ahead.x) + radius, highestStep + height, maxOf(from.z, ahead.z) + radius,
    )
    val lipBlocks = BoundingBox(
        floor(sweep.minX), floor(sweep.minY) - 1, floor(sweep.minZ),
        ceil(sweep.maxX), ceil(sweep.maxY), ceil(sweep.maxZ),
    )
    val blocks = if (ahead == to) lipBlocks else BoundingBox(
        floor(minOf(from.x, to.x) - radius), lipBlocks.minY, floor(minOf(from.z, to.z) - radius),
        ceil(maxOf(from.x, to.x) + radius), lipBlocks.maxY, ceil(maxOf(from.z, to.z) + radius),
    )
    private val surfaces = mutableListOf<BoundingBox>()
    private val obstacles = mutableListOf<BoundingBox>()
    private var driftTop = from.y

    fun snow(x: Int, y: Int, z: Int, layers: Int) {
        // The visible drift includes the first layer, which has no native collision.
        val box = BoundingBox(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + layers / 8.0, z + 1.0)
        // A drift outside the round footprint must not lift a stationary ball by a corner of its box.
        if (from == to) {
            val dx = to.x - to.x.coerceIn(box.minX, box.maxX)
            val dz = to.z - to.z.coerceIn(box.minZ, box.maxZ)
            if (dx * dx + dz * dz >= radius * radius) return
        }
        if (box.touches(to) && box.maxY <= highestStep + EPSILON) driftTop = maxOf(driftTop, box.maxY)
        solid(box)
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

    fun clear(): Boolean = clear(from.y)

    private fun clear(bottom: Double) =
        surfaces.none { it.maxY > bottom + EPSILON && it.minY < bottom + height - EPSILON } &&
            obstacles.none { it.maxY > bottom + EPSILON && it.minY < bottom + height - EPSILON }

    fun placement(): JobPoint? {
        val center = support(from, highestStep)
        if (abs(center - from.y) > EPSILON || !clear(driftTop)) return null
        if (obstacles.any { it.maxY > center - STEP && it.minY < driftTop + height }) return null
        return from.copy(y = driftTop)
    }

    fun onPath(): Boolean {
        val center = support(to, highestStep)
        return center >= from.y - STEP - EPSILON && center >= minOf(from.y, support(from, from.y)) - .25 - EPSILON
    }

    fun landing(): JobPoint? {
        val center = support(to, highestStep)
        if (center < from.y - STEP - EPSILON) return null
        var floorY = center
        var ceiling = Double.POSITIVE_INFINITY
        for (box in surfaces) {
            // After a large ball rolls down a full block its upper tread can still overlap the
            // enclosing square. Moving away is safe once the curved underside has cleared it.
            if (rolling && box.maxY > highestStep + EPSILON && box.maxY <= from.y + radius + EPSILON &&
                box.contact(from) <= from.y + EPSILON && !box.approaching(to)) continue
            if (box.maxY > highestStep + EPSILON && box.crosses(to)) ceiling = minOf(ceiling, box.minY)
            else if (box.touches(to)) {
                // A rounded ball that just landed against the rear edge must not climb back up it.
                if (rolling && box.maxY > from.y + EPSILON && box.contact(to) <= from.y + EPSILON) {
                    floorY = maxOf(floorY, box.contact(to))
                    continue
                }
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
        if (fall == null && onPath()) {
            val base = landing() ?: return null
            return SnowStep(base, null, distance, 2 * distance / diameter, yaw)
        }
        val speed = minOf(MAX_DROP, .08 - (fall?.velocity?.y ?: .0))
        val departure = if (fall == null) departure(dx, dz, distance) else null
        val base = if (departure != null) {
            val launch = descend(to, speed) ?: return null
            // Refuse the push while still safely grounded if the opening is too narrow.
            val span = radius / maxOf(abs(departure.x), abs(departure.z))
            val look = to.offset(dx = departure.x * span, dz = departure.z * span)
            val stop = advance(look, speed) ?: return null
            if (stop.x != look.x || stop.z != look.z) {
                val lower = support(stop, from.y)
                if (surfaces.any { abs(it.maxY - from.y) <= EPSILON && !it.approaching(stop) &&
                        it.contact(stop) > lower + EPSILON }) return null
            }
            launch
        } else advance(to, speed) ?: return null
        val moved = hypot(base.x - from.x, base.z - from.z)
        val travel = if (fall == null) distance * supportedFraction(dx, dz) else .0
        val spin = 2 * moved / diameter
        if (resting(base))
            return SnowStep(base, null, travel, spin, yaw.takeIf { moved > EPSILON })
        if (moved < EPSILON && base.y >= from.y - EPSILON) return null
        val velocity = when {
            moved + EPSILON < distance -> JobPoint(.0, -speed, .0)
            departure != null -> departure.copy(y = -speed)
            else -> JobPoint(dx * .97, -speed, dz * .97)
        }
        return SnowStep(base, SnowFall(velocity), travel, spin, yaw.takeIf { moved > EPSILON })
    }

    private fun departure(dx: Double, dz: Double, distance: Double): JobPoint {
        // A grazing push can run out of momentum before clearing a long curb. Once the centre
        // passes it, turn downhill, keeping the launch speed and the sign of the player's push.
        var x = dx
        var z = dz
        for (box in surfaces) {
            if (abs(box.maxY - from.y) > EPSILON || box.under(to)) continue
            if (from.x >= box.minX && from.x < box.maxX && to.z >= box.minZ && to.z < box.maxZ)
                x = sign(dx) * maxOf(abs(dx), abs(dz))
            if (from.z >= box.minZ && from.z < box.maxZ && to.x >= box.minX && to.x < box.maxX)
                z = sign(dz) * maxOf(abs(dx), abs(dz))
        }
        return JobPoint(x, .0, z) * (distance.coerceIn(.18, .32) / hypot(x, z))
    }

    private fun resting(base: JobPoint): Boolean {
        val floor = support(base, from.y)
        if (abs(base.y - floor) <= EPSILON) return true
        if (base.y - floor > STEP + EPSILON) return false
        // The front can meet the next drift before the centre reaches the paving. Give control
        // back on contact with a climbable edge. A receding lip must still roll out from behind.
        return surfaces.any { box ->
            box.maxY <= floor + STEP + EPSILON && abs(box.contact(base) - base.y) <= EPSILON &&
                box.approaching(base)
        }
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

    // At a diagonal exit the swept square still overlaps the slab after the sphere cleared
    // its corner. Only ignore it if the entire remaining step stays on the far side of the tangent.
    private fun BoundingBox.behind(target: JobPoint): Boolean {
        val dx = from.x - from.x.coerceIn(minX, maxX)
        val dz = from.z - from.z.coerceIn(minZ, maxZ)
        return dx * dx + dz * dz >= radius * radius &&
            dx * (target.x - from.x) + dz * (target.z - from.z) >= .0
    }

    // Use the normal at the end of the move. Crossing a seam between two slabs with the
    // same top can shorten the distance to the second slab while leaving the common ledge.
    private fun BoundingBox.approaching(target: JobPoint): Boolean {
        val dx = target.x - target.x.coerceIn(minX, maxX)
        val dz = target.z - target.z.coerceIn(minZ, maxZ)
        return dx * (target.x - from.x) + dz * (target.z - from.z) < .0
    }

    /** Brake at the last clear fraction of this step. Reuse the snapshot, never re-read the world. */
    private fun advance(target: JobPoint, speed: Double): JobPoint? {
        descend(target, speed)?.let { return it }
        var best = descend(from, speed) ?: return null
        var low = .0
        var high = 1.0
        // A diagonal approach can include the full radius of the largest rolling ball on both axes.
        repeat(20) {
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
        val floor = support(target, from.y)
        for (box in surfaces) {
            if (box.minY >= from.y + height - EPSILON) continue
            // Walls and thin obstacles block the entire horizontal sweep, including a diagonal corner.
            if (box.maxY > from.y + radius + EPSILON && box.crosses(target) && !box.behind(target)) return null
            if (!box.touches(target)) continue
            val contact = box.contact(target)
            // Brake before entering a tall step from the side, while a vertical landing still fits.
            if (box.maxY > from.y + EPSILON && box.approaching(target) &&
                box.maxY > floor + STEP + EPSILON) return null
            y = maxOf(y, contact)
        }
        if (y > from.y + EPSILON) return null
        if (obstacles.any { it.maxY >= y - EPSILON && it.minY < from.y + height - EPSILON && it.crosses(target) })
            return null
        return target.copy(y = y)
    }
}
