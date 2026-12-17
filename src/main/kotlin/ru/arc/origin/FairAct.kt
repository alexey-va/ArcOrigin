package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/** Centres and half extents are world coordinates, including for a turned or moving prop. */
internal data class FairTarget(val key: String, val center: Location, val x: Double, val y: Double, val z: Double) {
    fun bounds() = OriginWorkshopAabb(center.x - x, center.y - y, center.z - z, center.x + x, center.y + y, center.z + z)
    fun hit(eye: Location, reach: Double): Double? {
        val origin = eye.toVector()
        return BoundingBox.of(center, x, y, z).rayTrace(origin, eye.direction, reach)?.hitPosition?.distance(origin)
    }
}

internal fun fairAim(player: Player, range: Double): Location {
    val eye = player.eyeLocation
    val direction = eye.direction
    return player.world.rayTraceBlocks(eye, direction, range, FluidCollisionMode.NEVER, true)
        ?.hitPosition?.toLocation(player.world) ?: eye.add(direction.multiply(range))
}

internal fun fairVictim(player: Player, candidates: Collection<Player>, range: Double, padding: Double = .12): Player? {
    val eye = player.eyeLocation
    val ray = eye.direction
    val origin = eye.toVector()
    var nearest = eye.distance(fairAim(player, range))
    var selected: Player? = null
    for (other in candidates) {
        if (other.uniqueId == player.uniqueId || other.world != player.world || !other.isOnline || other.isDead ||
            other.isInvisible || other.hasMetadata("NPC") || !player.canSee(other)) continue
        val contact = other.boundingBox.expand(padding).rayTrace(origin, ray, nearest) ?: continue
        nearest = contact.hitPosition.distance(origin)
        selected = other
    }
    return selected
}

internal abstract class FairAct(val fair: FairPlay, val at: Location) : AutoCloseable {
    val world: World = requireNotNull(at.world)
    val renderer: PaperPacketDisplays get() = fair.renderer
    private val scenes = mutableListOf<OriginJobScene>()
    fun scene(ticks: Int = 1) =
        OriginJobScene(renderer, world, ticks, displayRange = PILLORY_VIEW_RANGE).also(scenes::add)

    fun local(x: Double, y: Double, z: Double): Location {
        val angle = -Math.toRadians(at.yaw.toDouble())
        val c = cos(angle)
        val s = sin(angle)
        return at.clone().add(c * x + s * z, y, -s * x + c * z)
    }

    open fun tick(t: Int, viewers: List<Player>) {}
    open fun targets(player: Player): List<FairTarget> = emptyList()
    open fun click(player: Player, key: String) {}
    open fun owns(id: UUID): Boolean = false
    open fun freeAim(id: UUID) = false
    open fun inRange(id: UUID, position: Location) = at.distanceSquared(position) <= 22 * 22
    open fun leave(id: UUID) {}

    override fun close() {
        scenes.forEach(OriginJobScene::close)
        scenes.clear()
    }
}
