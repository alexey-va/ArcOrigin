package ru.arc.origin.scene

import ru.arc.origin.Artisan
import java.util.UUID

/** An interrupted solo job must not be replaced by a duet while the customer is still choosing. */
internal class ForgeVisits {
    private data class Visit(val actor: Int, val until: Long)
    private val visits = mutableMapOf<UUID, Visit>()

    private data class Return(val cycle: OriginSceneCycle, var walking: Boolean = false)
    private val returns = mutableMapOf<Int, Return>()

    /** Only cancel an approach we started, never a route owned by a player's job. */
    fun begin(viewer: UUID, actor: Int, now: Long): Boolean {
        visits[viewer] = Visit(actor, now + 3_000L)
        val route = returns[actor]?.takeIf { it.walking } ?: return false
        route.walking = false
        return true
    }

    fun interrupted(cycle: OriginSceneCycle) {
        for (actor in cycle.actorIds) {
            if (actor == OriginSavvaSeat.ID || Artisan.byId(actor) != null) returns[actor] = Return(cycle)
        }
    }

    fun resume(talking: Set<Int>, moving: (Int) -> Boolean, walk: (Int, OriginSceneCycle) -> Boolean) {
        if (returns.isEmpty()) return
        returns.entries.removeIf { (actor, route) ->
            when {
                actor in talking -> false
                route.walking -> !moving(actor)
                else -> {
                    route.walking = walk(actor, route.cycle)
                    !route.walking
                }
            }
        }
    }

    fun active(now: Long, menuOpen: (UUID, Int) -> Boolean): Set<Int> {
        if (visits.isEmpty()) return emptySet()
        visits.entries.removeIf { (viewer, visit) -> now >= visit.until && !menuOpen(viewer, visit.actor) }
        return visits.values.mapTo(mutableSetOf()) { it.actor }
    }
}
