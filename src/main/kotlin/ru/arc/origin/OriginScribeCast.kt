package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.logging.ArcLogging.warn
import ru.arc.origin.scene.OriginAmbientScenesModule
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** One clock for the Citizens on Spawn. A scene borrows the pose, not the lifetime of the body. */
internal class OriginScribeCast(
    private val displays: PaperPacketDisplays,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
) : AutoCloseable {
    private var frame = 0
    private val retry = mutableMapOf<Int, Int>()
    var greetings = DeskGreetingSettings()

    // Keep the order across audience changes. Each worker finishes their own bag before a reshuffle.
    private val decks = identities.keys.associateWith { OriginJobDeck(listOf(0, 1, 2)) }
    fun draw(id: Int) = decks.getValue(id).draw()

    fun afterPairing(refresh: () -> Unit) {
        tasks.runLater(1L) { refresh() }
    }

    fun open() {
        var clock = 0
        tasks.runTimer(2L, 1L) {
            val bankOnly = clock++ % OriginArtisan.FRAME != 0
            // Fill the intermediate tick only for residents already on stage. Keep the
            // ordinary cast clock, audience scan and mount backoff in their original units.
            if (bankOnly && bankActors.none { it in active }) return@runTimer
            val scan = !bankOnly && frame++ % 4 == 0
            // No display allocations or NPC enumeration on an empty server.
            if (!scan && active.isEmpty()) return@runTimer
            val world = Bukkit.getWorld(GUILD_WORLD)
            if (world == null) {
                retire()
                return@runTimer
            }
            if (bankOnly) {
                for (id in bankActors) {
                    val body = active[id] ?: continue
                    if (body.resident) body.update(world, null, greetings)
                }
            } else {
                tick(world, if (scan) Bukkit.getOnlinePlayers().filter { it.world === world && !it.hasMetadata("NPC") } else null)
            }
        }
    }

    /** Null between audience scans. Only already visible actors need a motion sample on those ticks. */
    internal fun tick(world: World, viewers: List<Player>?) {
        if (viewers != null) OriginAmbientScenesModule.scanBank(world, viewers)
        if (viewers.isNullOrEmpty() && active.isEmpty()) return
        for ((id, uuid) in identities) {
            val body = active[id]
            // Mateo already has a restaurant body and a work lease, independent of desk greetings.
            if (!greetings.enabled && id in greetingOnly) {
                body?.close()
                continue
            }
            if (body != null) {
                if (body.resident) body.update(world, viewers, greetings)
                continue
            }
            if (viewers.isNullOrEmpty() || frame < (retry[id] ?: 0)) continue
            // A crowd at the auction below the counter must not create invisible bank models.
            if (id in bankActors && viewers.none { OriginAmbientScenesModule.bankVisible(id, uuid, it) }) continue
            try {
                val npc = diningRegistry()?.getById(id) ?: continue
                if (npc.uniqueId != uuid || !npc.isSpawned) continue
                val at = npc.entity.location
                val range = if (id in bankActors && OriginAmbientScenesModule.bankStage()?.seats != null) BANK_RANGE else RANGE
                if (at.world !== world || viewers.none { it.location.distanceSquared(at) <= range * range }) continue
                if (!OriginScribeBody(world, displays, OriginArtisan.FRAME, id, uuid, true).mount(at.jobPoint(), viewers)) {
                    retry[id] = frame + 20
                }
            } catch (failure: Exception) {
                retry[id] = frame + 100
                warn("ORIGIN_SCENE phase=ACTOR_UNAVAILABLE npc={}", id, failure)
            }
        }
    }

    private fun retire() {
        active.values.toList().forEach { if (it.resident) it.close() }
    }

    override fun close() {
        try { tasks.close() } finally { retire() }
    }

    companion object {
        // The upstairs waiting room spans 27 blocks from the north landing to the cashier.
        const val BANK_RANGE = 30.0
        const val RANGE = 24.0
        // Hysteresis keeps a player at the edge from toggling the entire figure with each step.
        const val EXIT_RANGE = 28.0
        private val bankActors = Artisan.entries.filter { it.bankActor }.map { it.id }.toSet()
        val greetingOnly = Artisan.entries.filter { it.greetsVisitors && it != Artisan.MATEO }.map { it.id }.toSet()
        val identities = buildMap {
            put(399, UUID.fromString("62049fcc-626d-4551-83c4-e81d824f5822"))
            put(OriginMaster.IRIS.npcId, OriginMaster.IRIS.uuid)
            Artisan.entries.forEach { put(it.id, it.uuid) }
        }
        val active = mutableMapOf<Int, OriginScribeBody>()
    }
}
