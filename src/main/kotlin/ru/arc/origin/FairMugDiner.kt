package ru.arc.origin

import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.worldcontent.BreweryTableDialogs

/** Citizens players can be seated and have no online connection. Never treat them as guests in the fair queue. */
internal class FairMugDiner(val id: Int, val actor: Player, val waiter: Boolean) {
    fun present(world: World) = actor.isValid && !actor.isDead && !actor.isInvisible && actor.world == world
}

internal fun fairMugDiners(home: Location): List<FairMugDiner> {
    val venue = OriginDiningLayout.routeProfile(home) ?: return emptyList()
    val registry = diningRegistry() ?: return emptyList()
    val waiters = OriginDiningLayout.waitersFor(BreweryTableDialogs.Menu.FOOD)
    return (OriginDiningLayout.guestIds(venue) + waiters).mapNotNull { id ->
        val npc = registry.getById(id)?.takeIf { it.isSpawned } ?: return@mapNotNull null
        val player = npc.entity as? Player ?: return@mapNotNull null
        FairMugDiner(id, player, id in waiters)
    }
}
