package ru.arc.origin

import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.worldcontent.BreweryTableDialogs

/** Citizens players can be seated and have no online connection. Never treat them as guests in the fair queue. */
internal class FairMugDiner(val id: Int, val actor: Player, val waiter: Boolean) {
    fun present(world: World) = actor.isValid && !actor.isDead && !actor.isInvisible && actor.world == world

    private fun skull(viewer: Player?, margin: Double): BoundingBox? {
        if (waiter || viewer == null) return null
        return OriginDiningModule.guestHead(this, viewer)?.dinerHeadBounds(margin)
    }

    /** A player can aim at the leaning face as well as the original seated Citizens body. */
    fun trace(viewer: Player?, from: Vector, ray: Vector, range: Double): org.bukkit.util.RayTraceResult? {
        val body = actor.boundingBox.expand(.12).rayTrace(from, ray, range)
        val reach = body?.hitPosition?.distance(from) ?: range
        return skull(viewer, .12)?.rayTrace(from, ray, reach) ?: body
    }

    fun touches(viewer: Player?, point: JobPoint) =
        actor.boundingBox.expand(.16).contains(point.x, point.y, point.z) ||
            skull(viewer, .16)?.contains(point.x, point.y, point.z) == true
}

internal fun fairMugDiners(home: Location): List<FairMugDiner> {
    val venue = OriginDiningLayout.routeProfile(home) ?: return emptyList()
    val registry = diningRegistry() ?: return emptyList()
    val waiters = OriginDiningLayout.waitersFor(BreweryTableDialogs.Menu.FOOD)
    return (OriginDiningLayout.guestIds(venue) + waiters).mapNotNull { id ->
        val npc = registry.diningNpc(id)?.takeIf { it.isSpawned } ?: return@mapNotNull null
        val player = npc.entity as? Player ?: return@mapNotNull null
        FairMugDiner(id, player, id in waiters)
    }
}

internal fun JobPart.dinerHeadBounds(margin: Double): BoundingBox {
    val r = .25 + margin
    return BoundingBox(at.x - r, at.y - r, at.z - r, at.x + r, at.y + r, at.z + r)
}
