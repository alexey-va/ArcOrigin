package ru.arc.origin

import dev.esophose.playerparticles.PlayerParticles
import dev.esophose.playerparticles.api.PlayerParticlesAPI
import dev.esophose.playerparticles.config.Settings
import dev.esophose.playerparticles.hook.WorldGuardHook
import dev.esophose.playerparticles.manager.PermissionManager
import dev.esophose.playerparticles.particles.PPlayer
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.logging.ArcLogging.warn
import java.util.UUID

/** PlayerParticles 8.13 checks the emitter's transient region flag before drawing any player style. */
internal class PilloryParticles(private var native: Native?) : AutoCloseable {
    constructor(plugin: Plugin) : this(
        plugin.server.pluginManager.getPlugin("PlayerParticles")?.takeIf { it.pluginMeta.version == "8.13" }?.let {
            try {
                Class.forName("dev.esophose.playerparticles.api.PlayerParticlesAPI", false, PilloryParticles::class.java.classLoader)
                Native(it)
            } catch (_: ClassNotFoundException) {
                plugin.logger.warning("ORIGIN_PILLORY phase=PARTICLES_API_MISSING")
                null
            }
        },
    )

    fun suppress(player: Player) {
        native?.suppress(player.uniqueId)
    }

    fun release(id: UUID) {
        native?.release(id)
    }

    override fun close() {
        val current = native ?: return
        native = null
        current.close()
    }

    // Keep optional plugin types out of the host and its listener signatures.
    internal class Native(
        private val provider: Plugin,
        private val cached: (UUID) -> PPlayer? = { PlayerParticlesAPI.getInstance().getPPlayer(it) },
        private val allowed: (Player) -> Boolean = { player ->
            WorldGuardHook.isInAllowedRegion(player.location) ||
                (Settings.WORLDGUARD_ENABLE_BYPASS_PERMISSION.get() &&
                    PlayerParticles.getInstance().getManager(PermissionManager::class.java).hasWorldGuardBypass(player))
        },
    ) : AutoCloseable {
        private val changed = mutableMapOf<UUID, PPlayer>()

        fun suppress(id: UUID) {
            if (!provider.isEnabled) return
            // The profile can load after seating. PlayerParticles also refreshes this flag on its own timer.
            val actor = cached(id) ?: return
            if (!actor.isInAllowedRegion) return
            changed[id] = actor
            actor.isInAllowedRegion = false
        }

        fun release(id: UUID) {
            val actor = changed.remove(id) ?: return
            if (!provider.isEnabled || cached(id) !== actor) return
            // The exit can be in a different region. Never enable an untouched or reloaded profile.
            val player = provider.server.getPlayer(id)
            try {
                actor.isInAllowedRegion = player == null || allowed(player)
            } catch (failure: RuntimeException) {
                // Leave a failed region lookup to the next native refresh. Other seats must still release.
                warn("ORIGIN_PILLORY phase=PARTICLES_REGION_FAILED player=$id", failure)
            }
        }

        override fun close() = changed.keys.toList().forEach(::release)
    }
}
