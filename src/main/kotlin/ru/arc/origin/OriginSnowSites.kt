package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import ru.arc.paper.scene.PaperSpatialSpace
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SNOW_SITE_LIMIT = 24

private val SnowStack.radius get() = if (sizes.size == 1) widest / 2 else
    maxOf(widest / 2, armReach, if (sizes.size == 3) head * .97 else .0) + forward.last()

// A snowman can be over twenty blocks tall. Test the whole silhouette, including its outstretched arms.
internal fun SnowBuild.inRange(from: JobPoint, reach: Double): Boolean =
    center.near(from, reach + hypot(stack.heightWithHat - stack.height / 2, stack.radius) + .25)

internal fun SnowBuild.workReach(player: Player): Double {
    val normal = player.snowReach()
    if (!placed || stack.height <= 3.0) return normal
    // Allow working from a viewpoint on the ground, without extending block interaction distance.
    return maxOf(normal, hypot(stack.heightWithHat, stack.height * 1.65))
}

internal sealed interface SnowPlacement {
    val marker: JobPoint?

    data class Site(val onto: SnowBuild?, val at: JobPoint, val stack: SnowStack, val yaw: Double) : SnowPlacement {
        override val marker = stack.centerAt(at, yaw, stack.sizes.lastIndex)
    }

    data class Blocked(override val marker: JobPoint?, val reason: Reason) : SnowPlacement

    enum class Reason(val ru: String, val en: String) {
        AIM("Прицелься в землю или свой ком", "Aim at the ground or your own base"),
        ROOM("Здесь мало места", "Not enough space here"),
        BASE("Выбери своё основание из одного или двух комьев", "Aim at your own one- or two-ball base"),
        LIMIT("Поставь на своё основание", "Add it to one of your bases"),
        SMALL("Покатай ком ещё немного", "Roll your ball a little further"),
        LOWER("Сначала докатай нижний ком", "Roll the bottom ball a little further first"),
        FALL("Дождись приземления", "Wait for the ball to land"),
    }
}

/** Read-only geometry for the private preview and the actual click. Never commit a cached preview. */
internal class OriginSnowSites(
    private val world: World, private val ground: OriginSnowGround, private val builds: Set<SnowBuild>,
    private val walls: Collection<SnowFort> = emptyList(),
) {
    private val space = PaperSpatialSpace()

    private fun SnowFort.overlaps(at: JobPoint, stack: SnowStack) = at.y < bounds.maxY &&
        at.y + stack.heightWithHat > bounds.minY && hypot(at.x - at.x.coerceIn(bounds.minX, bounds.maxX),
        at.z - at.z.coerceIn(bounds.minZ, bounds.maxZ)) < stack.radius + .05

    /** Keep the footprint of a breach clear so a repair can never bury a new ball. */
    fun wallSite(player: Player, ball: SnowBuild): SnowFort? {
        val wall = SnowFort.shape(ball.owner, ball.base, ball.diameter, player.eyeLocation.direction) { at, height ->
            ground.wallFoot(player, at, height)
        } ?: return null
        // A carried ball can straddle a wall. Hitting its near face does not grant access
        // to the street on the other side.
        if (!clearBlocks(player, player.eyeLocation.jobPoint(), wall.floors[wall.columns / 2].offset(dy = .75))) return null
        if (walls.any { it.bounds.overlaps(wall.bounds) } || builds.any { other ->
                other !== ball && (wall.overlaps(other.base, other.stack) ||
                    other.takeoff?.let { wall.overlaps(it.base, it.stack) } == true)
            }) return null
        return wall.takeIf { unoccupied(player, wall.bounds) }
    }

    private fun unoccupied(player: Player, bounds: BoundingBox) = space.known(world, bounds, player) &&
        world.getNearbyEntities(bounds).none { it is LivingEntity && !it.isDead && it.boundingBox.overlaps(bounds) }

    fun canPatch(player: Player, hit: SnowFortHit): Boolean {
        val box = hit.wall.bricks[hit.index].snowBounds()
        val foot = hit.wall.floors[hit.index % hit.wall.columns]
        return unoccupied(player, box) && ground.fits(player, foot, 1.0, box.maxY - foot.y)
    }

    // Keep room for future decorations while allowing a loose ball to reach its own bare base.
    fun separate(at: JobPoint, stack: SnowStack, except: SnowBuild? = null, joining: SnowBuild? = null): Boolean {
        if (walls.any { it.overlaps(at, stack) }) return false
        val reach = stack.radius
        fun overlaps(base: JobPoint, other: SnowStack) = at.y < base.y + other.heightWithHat &&
            base.y < at.y + stack.heightWithHat && hypot(at.x - base.x, at.z - base.z) < reach + other.radius + .05
        return builds.none { other ->
            // Keep the take-off spot free until the landing is confirmed.
            other !== except && other !== joining && (overlaps(other.base, other.stack) ||
                other.takeoff?.let { overlaps(it.base, it.stack) } == true)
        }
    }

    // At capacity each builder with an unfinished stack can still bring it one ball at a time.
    private fun full(owner: UUID) = builds.count { it.owner == owner && it.placed } >= 3 ||
        builds.count { it.placed } + walls.size >= SNOW_SITE_LIMIT

    /** Test each actual tier. A large head can overhang the smaller ball supporting it. */
    fun room(player: Player, shape: SnowBuild, stack: SnowStack, yaw: Double,
        loose: SnowBuild? = null, base: JobPoint = shape.base): Boolean {
        val bottom = stack.sizes.first()
        if (!separate(base, stack, shape, loose) || !ground.fits(player, base, bottom, bottom)) return false
        for (i in 1..stack.sizes.lastIndex) {
            val size = stack.sizes[i]
            val foot = stack.centerAt(base, yaw, i).offset(dy = -size / 2)
            if (!ground.clear(player, foot, size, size)) return false
        }
        // A turned shell can overhang the nominal diameter. Reserve the branches,
        // face and clothes too, before anyone contributes an item.
        return ground.clearParts(player, OriginSnowFigure.body(base, stack, yaw, SnowPiece.entries.toSet()))
    }

    fun clearBlocks(player: Player, from: JobPoint, to: JobPoint): Boolean {
        val delta = to - from
        val length = sqrt(delta.dot(delta))
        if (!space.known(world, BoundingBox.of(from.vector(), to.vector()).expand(.001), player)) return false
        if (length < .001) return true
        val ray = delta.vector().multiply(1.0 / length)
        return walls.fortHit(from.vector(), ray, (length - .001).coerceAtLeast(.0)) == null &&
            world.rayTraceBlocks(from.inWorld(world), ray, length, FluidCollisionMode.NEVER, true) == null
    }

    fun clearRay(player: Player, shape: SnowBuild?, from: JobPoint, to: JobPoint): Boolean {
        if (!clearBlocks(player, from, to)) return false
        val delta = to - from
        val length = sqrt(delta.dot(delta))
        if (length < .001) return true
        val ray = delta.vector().multiply(1.0 / length)
        return builds.none { other ->
            other !== shape && other.inRange(from, length) &&
                snowFigureDistance(other.scene.parts, from.vector(), ray, length, padding = .025) != null
        }
    }

    /** A released ball must be supported, visible and close enough to pick back up. */
    fun park(player: Player, ball: SnowBuild): JobPoint? {
        val feet = player.location
        val from = player.eyeLocation.jobPoint()
        val here = feet.jobPoint()
        val radius = ball.diameter / 2
        fun usable(at: JobPoint): Boolean {
            val center = at.offset(dy = radius)
            return center.near(from, player.snowReach() + radius * .8) &&
                separate(at, ball.stack, ball) && clearRay(player, ball, from, center)
        }
        if (usable(ball.base) &&
            ground.fits(player, ball.base, ball.diameter, OriginSnowFigure.rollingHeight(ball.diameter))) return ball.base
        val facing = Math.toRadians(feet.yaw.toDouble())
        val gap = radius + .85
        for (eighths in intArrayOf(0, 1, -1, 2, -2, 3, -3, 4)) {
            val angle = facing + eighths * Math.PI / 4
            val spot = here.offset(dx = -sin(angle) * gap, dz = cos(angle) * gap)
            val at = ground.nearby(player, spot, ball.diameter) ?: continue
            if (usable(at)) return at
        }
        return null
    }

    fun beside(player: Player, shape: SnowBuild, lower: SnowStack, top: SnowStack): JobPoint? {
        val size = top.head
        val location = player.location
        val feet = location.jobPoint()
        val eye = player.eyeLocation.jobPoint()
        val forward = Math.toRadians(location.yaw.toDouble())
        val gap = size / 2 + 1.0
        // Check before splitting. A blocked pickup must leave every tier where it was.
        return listOf(.0, 1.15, -1.15, Math.PI).firstNotNullOfOrNull { turn ->
            val near = feet.offset(dx = -sin(forward + turn) * gap, dz = cos(forward + turn) * gap)
            val base = ground.nearby(player, near, size) ?: return@firstNotNullOfOrNull null
            base.takeIf { hypot(it.x - shape.base.x, it.z - shape.base.z) >= lower.radius + size / 2 + .05 &&
                separate(it, top, shape) && clearRay(player, shape, eye, it.offset(dy = size / 2)) }
        }
    }

    fun aim(player: Player, ball: SnowBuild): SnowPlacement {
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction
        if (ball.fall != null) return SnowPlacement.Blocked(null, SnowPlacement.Reason.FALL)
        var onto: SnowBuild? = null
        var distance = Double.POSITIVE_INFINITY
        // The ball travelling with the owner is never an aiming obstacle.
        for (shape in builds) {
            if (shape === ball) continue
            val reach = minOf(distance, shape.workReach(player))
            if (!shape.inRange(from, reach)) continue
            val d = snowFigureDistance(shape.scene.parts, eye.toVector(), ray, reach, padding = .025) ?: continue
            if (d >= distance) continue
            distance = d
            onto = shape
        }
        val at: JobPoint
        val hit: JobPoint
        if (onto != null) {
            hit = from.offset(ray.x * distance, ray.y * distance, ray.z * distance)
            // All balls were already tested above, with the same crosshair tolerance.
            if (!clearBlocks(player, from, hit)) return SnowPlacement.Blocked(null, SnowPlacement.Reason.AIM)
            if (onto.owner != player.uniqueId || !onto.canAddBall)
                return SnowPlacement.Blocked(hit, SnowPlacement.Reason.BASE)
            if (!ball.ready) return SnowPlacement.Blocked(hit, SnowPlacement.Reason.SMALL)
            if (!onto.ready) return SnowPlacement.Blocked(hit, SnowPlacement.Reason.LOWER)
            at = onto.base
        } else {
            val reach = maxOf(player.snowReach(), ball.diameter / 2 + 3.0)
            val end = eye.toVector().add(ray.clone().multiply(reach))
            if (!space.known(world, BoundingBox.of(eye.toVector(), end).expand(.001), player))
                return SnowPlacement.Blocked(null, SnowPlacement.Reason.AIM)
            val blockHit = world.rayTraceBlocks(eye, ray, reach, FluidCollisionMode.NEVER, false)
            val block = blockHit?.hitBlock ?: return SnowPlacement.Blocked(null, SnowPlacement.Reason.AIM)
            val pos = blockHit.hitPosition
            hit = JobPoint(pos.x, pos.y, pos.z)
            if (walls.fortHit(eye.toVector(), ray, pos.distance(eye.toVector())) != null)
                return SnowPlacement.Blocked(hit, SnowPlacement.Reason.ROOM)
            if (blockHit.hitBlockFace != BlockFace.UP) return SnowPlacement.Blocked(hit, SnowPlacement.Reason.AIM)
            if (full(player.uniqueId)) return SnowPlacement.Blocked(hit, SnowPlacement.Reason.LIMIT)
            val snow = block.blockData as? Snow
            val top = if (snow == null) hit else hit.copy(y = block.y + snow.layers / 8.0)
            at = ground.placement(player, top, ball.diameter)
                ?: return SnowPlacement.Blocked(hit, SnowPlacement.Reason.ROOM)
        }
        // Never rotate an already offset second tier when adding the third.
        val yaw = if (onto != null && onto.stack.forward.last() > .0) onto.yaw
            else atan2(from.x - at.x, from.z - at.z)
        val stack = if (onto == null) ball.stack else SnowStack(onto.stack.sizes + ball.diameter)
        if (!room(player, onto ?: ball, stack, yaw, ball, at))
            return SnowPlacement.Blocked(hit, SnowPlacement.Reason.ROOM)
        return SnowPlacement.Site(onto, at, stack, yaw)
    }
}
