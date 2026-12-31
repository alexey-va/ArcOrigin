package ru.arc.origin

import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialSpace
import java.util.UUID
import java.util.concurrent.CancellationException

/** A wall is scenery on the same queue as a placed snowman. It has no native blocks or item drops. */
internal class OriginSnowForts(private val world: World, private val displays: PaperPacketDisplays) : AutoCloseable {
    private val space = PaperSpatialSpace()
    private val scenes = linkedMapOf<SnowFort, OriginJobScene>()
    val walls: Set<SnowFort> get() = scenes.keys
    var planeInside: ((BoundingBox) -> Boolean)? = null
    private var warnAfter = 0L

    fun contact(from: Vector, ray: Vector, reach: Double): SnowContact? {
        val hit = walls.fortHit(from, ray, reach, projectile = true) ?: return null
        return SnowContact(hit.distance, SnowTarget(hit) { null })
    }

    private fun draw(wall: SnowFort, now: Long): Boolean {
        val scene = scenes.getOrPut(wall) { OriginJobScene(displays, world, 1, displayRange = 1f) }
        try {
            scene.show(wall.frame())
            wall.expires = now + SNOW_EMPTY_LIFE
            return true
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            // Never retain an invisible obstruction or spend a ball on a failed construction.
            remove(wall)
            if (now >= warnAfter) {
                warnAfter = now + 1_200
                warn("Origin discarded an incomplete snow wall display: {}", failure.javaClass.simpleName)
            }
            return false
        }
    }

    fun breach(hit: SnowFortHit, now: Long) {
        val wall = hit.wall
        if (wall !in walls || wall.missing(hit.index)) return
        wall.breakAt(hit.index)
        if (wall.gone) remove(wall) else draw(wall, now)
    }

    /** Choose the first visible surface, including a neighbour's work. Ownership never grants a longer ray. */
    fun shovel(player: Player, rightClick: Boolean, builds: Collection<SnowBuild>, sites: OriginSnowSites,
        now: Long, consume: (SnowBuild) -> Unit): Boolean {
        if (player.world !== world || world.name != GUILD_WORLD) return false
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction
        val id = player.uniqueId
        val hit = walls.fortHit(eye.toVector(), ray, player.snowReach())
        var distance = hit?.distance ?: player.snowReach()
        var ball: SnowBuild? = null
        for (shape in builds) {
            if (!shape.inRange(from, distance)) continue
            val contact = snowFigureDistance(shape.scene.parts, eye.toVector(), ray, distance, padding = .025) ?: continue
            distance = contact
            ball = shape
        }
        if (ball == null && hit == null || ball != null && rightClick) return false
        val point = from.offset(ray.x * distance, ray.y * distance, ray.z * distance)
        if (!sites.clearBlocks(player, from, point)) return false
        fun hint(ru: String, en: String) = player.sendActionBar(snowHint(ru, en, player))
        if (ball == null && hit != null) {
            when {
                hit.wall.owner != id -> hint("В чужую стену можно бросить снежок", "Throw a snowball at another player's wall")
                rightClick -> player.sendActionBar(snowShovelHint(player, wall = true))
                else -> {
                    breach(hit, now)
                    OriginSnowEffect.impact(point.inWorld(world), JobPoint(ray.x, ray.y, ray.z), false)
                    if (!hit.wall.gone) player.sendActionBar(snowPatchHint(player))
                }
            }
            return true
        }
        val source = ball ?: return false
        when {
            source.owner != id -> hint("Для стены скатай свой ком", "Roll your own ball to build a wall")
            source.stack.sizes.size != 1 -> hint("Для стены нужен один ком", "Use a single ball to build a wall")
            source.fall != null -> hint("Дождись приземления", "Wait for the ball to land")
            // As many single balls as the builder can use in three full snowmen.
            walls.count { it.owner == id } >= 3 * 3 ||
                walls.size + builds.count { it.placed && it !== source } >= SNOW_SITE_LIMIT ->
                hint("Пока хватит стен. Лопатой можно разобрать старые", "Wall limit reached. Dig away an old wall first")
            else -> {
                val wall = sites.wallSite(player, source)
                if (wall == null) hint("Нужна ровная площадка без препятствий", "Find level, open ground")
                else if (planeInside?.invoke(wall.bounds) == true)
                    hint("Здесь самолётик. Сначала подбери его", "Pick up the plane here first")
                else if (draw(wall, now)) {
                    consume(source)
                    OriginSnowEffect.wall(world, wall.floors)
                    world.playSound(point.inWorld(world), Sound.BLOCK_SNOW_PLACE, .88f, .72f)
                    player.sendActionBar(snowShovelHint(player, wall = true))
                } else hint("Ком на месте. Попробуй ещё раз", "Your ball is safe. Try again")
            }
        }
        return true
    }

    /** Only the builder's missing brick can take a scoop. A solid surface is always a throw. */
    fun patch(player: Player, sites: OriginSnowSites, now: Long, consume: () -> Unit): Boolean {
        if (walls.isEmpty() || player.world !== world) return false
        val eye = player.eyeLocation
        val ray = eye.direction
        val hit = walls.fortHit(eye.toVector(), ray, player.snowReach(), repairFor = player.uniqueId) ?: return false
        val wall = hit.wall
        if (!wall.missing(hit.index)) return false
        val point = eye.jobPoint().offset(ray.x * hit.distance, ray.y * hit.distance, ray.z * hit.distance)
        if (!sites.clearRay(player, null, eye.jobPoint(), point)) return false
        if (planeInside?.invoke(wall.bricks[hit.index].snowBounds()) == true) {
            player.sendActionBar(snowHint("Здесь самолётик. Сначала подбери его", "Pick up the plane here first", player))
        } else if (!sites.canPatch(player, hit) || !wall.patch(hit.index)) {
            player.sendActionBar(snowHint("Нужно свободное место и опора", "Clear the gap and support it from below", player))
        } else if (draw(wall, now)) {
            consume()
            OriginSnowEffect.gather(point.inWorld(world))
            player.sendActionBar(snowHint("Брешь заделана", "Gap patched", player))
        }
        return true
    }

    private fun remove(wall: SnowFort) {
        scenes.remove(wall)?.close()
    }

    fun tick(now: Long) {
        if (walls.isEmpty()) return
        walls.filter { now >= it.expires || now % 20L == 0L && !space.known(world, it.bounds) }.forEach(::remove)
    }

    fun leave(owner: UUID) = walls.filter { it.owner == owner }.forEach(::remove)

    override fun close() = walls.toList().forEach(::remove)
}
