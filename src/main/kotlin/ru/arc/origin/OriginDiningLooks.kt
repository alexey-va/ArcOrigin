package ru.arc.origin

import net.citizensnpcs.api.npc.NPC
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import ru.arc.core.LifecycleTaskScope
import ru.arc.logging.ArcLogging.warn
import ru.arc.origin.scene.OriginSceneResources
import java.util.UUID

/** Brief reactions share the dining service's task scope. They never hold up a delivery or a new actor claim. */
internal class OriginDiningLooks(
    private val tasks: LifecycleTaskScope,
    private val resources: () -> OriginSceneResources = { OriginSceneResources() },
) : AutoCloseable {
    private class Look(val token: UUID, val body: Entity, val resources: OriginSceneResources)
    private val active = mutableMapOf<Int, Look>()

    fun watching(id: Int) = id in active

    fun watch(actor: NPC, partner: LivingEntity, token: UUID, ticks: Long) {
        if (ticks <= 0 || !actor.isSpawned || actor.entity.world != partner.world || actor.navigator.isNavigating) return
        val id = actor.id
        val body = actor.entity
        // A second line can arrive before the first ends. Keep the original resting pose in that case.
        if (active[id]?.body !== body) stop(id)
        val look = Look(token, body, active[id]?.resources ?: resources())
        active[id] = look
        var refresh: (() -> Boolean)? = null
        fun follow(remaining: Long) {
            if (active[id] !== look) return
            try {
                if (remaining <= 0) return stop(id)
                val next = refresh
                if (next == null) refresh = look.resources.followEyes(actor, partner) ?: return stop(id)
                else if (!next()) return stop(id)
                val delay = minOf(4L, remaining)
                tasks.runLater(delay) { follow(remaining - delay) } ?: stop(id)
            } catch (failure: Exception) {
                stop(id)
                warn("ORIGIN_DINING phase=LOOK_FAILED npc=$id", failure)
            }
        }
        follow(ticks)
    }

    fun stop(id: Int, token: UUID? = null) {
        val look = active[id] ?: return
        if (token != null && look.token != token) return
        active.remove(id)
        look.resources.cleanup().forEach { warn("ORIGIN_DINING phase=LOOK_CLEANUP_FAILED npc=$id", it.failure) }
    }

    override fun close() = active.keys.toList().forEach { stop(it) }
}
