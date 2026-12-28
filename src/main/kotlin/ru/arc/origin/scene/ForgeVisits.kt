package ru.arc.origin.scene

import java.util.UUID

/** An interrupted solo job must not be replaced by a duet while the customer is still choosing. */
internal class ForgeVisits {
    private data class Visit(val actor: Int, val until: Long)
    private val visits = mutableMapOf<UUID, Visit>()

    fun begin(viewer: UUID, actor: Int, now: Long) {
        visits[viewer] = Visit(actor, now + 3_000L)
    }

    fun active(now: Long, menuOpen: (UUID, Int) -> Boolean): Set<Int> {
        if (visits.isEmpty()) return emptySet()
        visits.entries.removeIf { (viewer, visit) -> now >= visit.until && !menuOpen(viewer, visit.actor) }
        return visits.values.mapTo(mutableSetOf()) { it.actor }
    }
}
