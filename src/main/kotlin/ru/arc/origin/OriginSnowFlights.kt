package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialSpace
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.sqrt

/** Frozen at release. Intersect each segment against the world as it is now, including a sidestepping player. */
internal class SnowArc private constructor(
    private val from: JobPoint, private val aim: JobPoint, private val step: JobPoint,
    private val crossing: Double, val ticks: Int,
) {
    fun point(tick: Int): JobPoint {
        val t = tick.toDouble()
        val p = step * t
        val grip = (from - aim) * (1 - t / 2).coerceAtLeast(.0).let { it * it }
        return aim.offset(p.x + grip.x, p.y + grip.y + .012 * t * (crossing - t), p.z + grip.z)
    }

    companion object {
        fun thrown(hand: JobPoint, eye: JobPoint, direction: JobPoint) =
            SnowArc(hand, eye, direction * 1.08, 9.0, 20)

        fun reply(from: JobPoint, target: JobPoint): SnowArc {
            val delta = target - from
            val crossing = ceil(sqrt(delta.dot(delta)) / .91).coerceIn(5.0, 24.0)
            return SnowArc(from, from, delta * (1 / crossing), crossing, crossing.toInt() + 4)
        }
    }
}

internal fun snowPlayerContact(
    world: World, player: Player, from: Vector, ray: Vector, reach: Double,
): SnowContact? {
    val box = player.boundingBox.expand(OriginSantaPose.SNOWBALL_RADIUS)
    val d = if (box.contains(from)) .0 else box.rayTrace(from, ray, reach)?.hitPosition?.distance(from) ?: return null
    if (!player.canPlaySnow(world) || originBusyElsewhere(player.uniqueId)) return null
    return SnowContact(d, SnowTarget(player.uniqueId, player, player) {
        if (player.canPlaySnow(world)) player.location.add(.0, player.height, .0) else null
    })
}

internal class OriginSnowFlights(
    private val world: World,
    private val displays: PaperPacketDisplays,
    private val scores: OriginSnowScores,
    private val sculptures: OriginSnowSculptures? = null,
    private val santa: () -> OriginSantaScene?,
) : AutoCloseable {
    private class Shot(
        val player: Player, val reply: OriginSantaScene?, val arc: SnowArc, val scene: OriginJobScene,
        val ball: List<JobPart>,
    ) {
        var age = 0
        var contact: JobPoint? = null
        var impactAge = 0
        var character = false
        var direction = JobPoint(.0, 1.0, .0)
    }

    private val space = PaperSpatialSpace()
    private val shots = mutableListOf<Shot>()

    fun launch(player: Player, scale: Double = 1.0) {
        val eye = player.eyeLocation
        var hand = originPilloryRelease(player)
        val offset = hand.toVector().subtract(eye.toVector())
        if (offset.lengthSquared() < .00001 ||
            !space.known(world, BoundingBox.of(eye.toVector(), hand.toVector()), player) ||
            sculptures?.forts?.contact(eye.toVector(), offset.clone().normalize(), offset.length()) != null ||
            world.rayTraceBlocks(eye, offset, offset.length(), FluidCollisionMode.NEVER, true) != null) {
            hand = eye
        }
        val ray = eye.direction
        launch(player, null, SnowArc.thrown(hand.jobPoint(), eye.jobPoint(), JobPoint(ray.x, ray.y, ray.z)), OriginSnowEffect.ball(scale))
    }

    fun respond(actor: OriginSantaScene, player: Player, hand: JobPoint) {
        if (santa() !== actor || !player.canPlaySnow(world)) return
        val aim = player.location.jobPoint().offset(dy = player.height * .68)
        launch(player, actor, SnowArc.reply(hand, aim))
    }

    private fun launch(player: Player, reply: OriginSantaScene?, arc: SnowArc, ball: List<JobPart> = OriginSnowEffect.ball()) {
        val scene = OriginJobScene(displays, world, 1, displayRange = PILLORY_VIEW_RANGE)
        try {
            val start = arc.point(0)
            scene.show(ball.map { part ->
                part.copy(at = start.offset(part.at.x, part.at.y, part.at.z))
            })
            world.playSound(start.inWorld(world), Sound.ENTITY_SNOWBALL_THROW, .54f, if (reply == null) 1.19f else .93f)
            shots += Shot(player, reply, arc, scene, ball)
        } catch (failure: Exception) {
            scene.close()
            throw failure
        }
    }

    /** A character in front of a drift is a throw target even when the private hand control took the click. */
    fun target(source: Player, at: Location, ray: Vector, reach: Double): SnowContact? {
        val origin = at.toVector()
        var nearest: SnowContact? = null
        val actor = santa()
        if (actor != null && actor.near(at.jobPoint(), reach + 3)) {
            val d = actor.hitDistance(at.jobPoint(), JobPoint(ray.x, ray.y, ray.z), reach)
            if (d != null) nearest = SnowContact(d, SnowTarget(actor) {
                if (santa() === actor) actor.crown() else null
            })
        }
        for (player in world.getNearbyPlayers(at, reach + 2.5)) {
            if (player === source || player.hasMetadata("NPC") || !source.canSee(player) || !player.canSee(source)) continue
            nearest = snowPlayerContact(world, player, origin, ray, nearest?.distance ?: reach) ?: nearest
        }
        nearest = snowActorHit(source, at, ray, nearest?.distance ?: reach) ?: nearest
        return sculptures?.contact(at.jobPoint(), ray, nearest?.distance ?: reach) ?: nearest
    }

    private fun advance(shot: Shot, now: Long): Boolean {
        val previous = shot.contact
        if (previous != null) {
            val frame = OriginSnowEffect.burst(previous, shot.direction, ++shot.impactAge, shot.character)
            if (frame.isEmpty()) return false
            shot.scene.show(frame)
            return true
        }
        if (!shot.player.canPlaySnow(world) || shot.reply != null && santa() !== shot.reply) return false
        val from = shot.arc.point(shot.age)
        val to = shot.arc.point(++shot.age)
        val start = from.inWorld(world)
        val origin = start.toVector()
        val end = Vector(to.x, to.y, to.z)
        if (!space.known(world, BoundingBox.of(origin, end).expand(.13), shot.player)) return false
        val ray = end.subtract(origin)
        val distance = ray.length()
        if (distance < .00001) return false
        ray.multiply(1 / distance)
        shot.direction = JobPoint(ray.x, ray.y, ray.z)
        val wall = world.rayTraceBlocks(start, ray, distance, FluidCollisionMode.NEVER, true)
        val limit = wall?.hitPosition?.distance(origin) ?: distance
        // Santa only answers the author of the hit. No bystander can be frozen on their behalf.
        val hit = when {
            limit <= .00001 -> null
            shot.reply != null -> {
                val player = snowPlayerContact(world, shot.player, origin, ray, limit)
                sculptures?.forts?.contact(origin, ray, player?.distance ?: limit) ?: player
            }
            else -> target(shot.player, start, ray, limit)
        }
        val contact = hit?.takeIf { it.distance <= limit && (wall == null || it.distance < limit) }
        OriginSnowEffect.trail(start, shot.direction, shot.age)
        if (contact == null && wall == null && shot.age < shot.arc.ticks) {
            shot.scene.show(OriginSnowEffect.flight(to, shot.direction, shot.age, shot.ball))
            return true
        }
        val point = start.add(ray.multiply(contact?.distance ?: limit))
        val center = point.jobPoint()
        shot.contact = center
        shot.character = contact != null && contact.target.key !is SnowFortHit
        shot.scene.show(OriginSnowEffect.burst(center, shot.direction, 0, shot.character))
        OriginSnowEffect.impact(point, shot.direction, shot.character)
        if (contact != null) {
            val target = contact.target.key
            if (target is SnowFortHit) sculptures?.breach(target)
            else if (target is SnowBuild) sculptures?.grow(shot.player, target)
            else {
                scores.hit(contact.target, now)
                (target as? OriginSantaScene)?.onHit(null, shot.player)
            }
        }
        return true
    }

    fun tick(now: Long) {
        shots.removeIf { shot ->
            if (advance(shot, now)) false else {
                shot.scene.close()
                true
            }
        }
    }

    fun leave(id: UUID) {
        shots.removeIf { shot ->
            if (shot.player.uniqueId != id) false else {
                shot.scene.close()
                true
            }
        }
    }

    override fun close() {
        shots.forEach { it.scene.close() }
        shots.clear()
    }
}
