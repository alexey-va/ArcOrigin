package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** Free players wear just the body layer. A new street hit never changes the release deadline. */
internal class PillorySplashes(
    private val world: World,
    private val renderer: PaperPacketDisplays,
) : AutoCloseable {
    private class Coating {
        var sentence = emptyList<PilloryThrow>()
        var sentenceUntil = 0L
        val street = mutableListOf<PilloryThrow>()
        var streetUntil = 0L
        var wearer: Player? = null
        var view: OriginPilloryStains? = null
        var drawn = 0
        var retryAt = 0L

        fun expireStreet(now: Long) {
            if (street.isEmpty() || now < streetUntil) return
            street.clear()
            detach()
        }

        fun detach() {
            view?.close()
            view = null
            wearer = null
            drawn = 0
        }
    }

    private val coats = mutableMapOf<UUID, Coating>()
    private val prefix = "pillory_stains_"
    private val storage = world.persistentDataContainer
    private fun key(id: UUID) = NamespacedKey("arcorigin", "$prefix$id")
    val active get() = coats.isNotEmpty()

    fun load(now: Long) {
        for (key in storage.keys.toList()) {
            if (key.namespace != "arcorigin" || !key.key.startsWith(prefix)) continue
            val id = runCatching { UUID.fromString(key.key.removePrefix(prefix)) }.getOrNull()
            val raw = storage.get(key, PersistentDataType.STRING).orEmpty()
            val until = raw.substringBefore(':').toLongOrNull() ?: 0L
            val items = readPilloryStains(raw.substringAfter(':', ""))
            if (id == null || key != key(id) || until <= now || until > now + RELEASE_MS || items.isEmpty()) {
                storage.remove(key)
                continue
            }
            coats[id] = Coating().also { it.sentence = items; it.sentenceUntil = until }
        }
    }

    fun released(record: PillorySentence, now: Long) {
        if (record.stains.isEmpty()) return
        val coat = coats.getOrPut(record.id, ::Coating)
        coat.detach()
        coat.sentence = record.stains
        coat.sentenceUntil = now + RELEASE_MS
        storage.set(key(record.id), PersistentDataType.STRING,
            "${coat.sentenceUntil}:" + record.stains.joinToString("") { it.mark.toString() })
    }

    fun hit(id: UUID, item: PilloryThrow, now: Long) {
        val coat = coats.getOrPut(id, ::Coating)
        coat.expireStreet(now)
        if (coat.street.count { it == item } < item.stainLimit()) coat.street.add(item)
        coat.streetUntil = now + STREET_MS
    }

    fun detach(id: UUID) = coats[id]?.detach()

    fun tick(now: Long, seated: (UUID) -> Boolean) {
        coats.entries.removeIf { (id, coat) ->
            if (coat.sentence.isNotEmpty() && now >= coat.sentenceUntil) {
                storage.remove(key(id))
                coat.sentence = emptyList()
                coat.detach()
            }
            coat.expireStreet(now)
            if (coat.sentence.isEmpty() && coat.street.isEmpty()) return@removeIf true
            if (now < coat.retryAt) return@removeIf false
            val player = Bukkit.getPlayer(id)
            if (player == null || !player.isOnline || player.world.uid != world.uid || player.isDead ||
                player.isInvisible || player.gameMode == GameMode.SPECTATOR || seated(id)) {
                coat.detach()
                return@removeIf false
            }
            try {
                if (coat.wearer !== player) {
                    coat.detach()
                    val view = OriginPilloryStains(renderer, null, player.location, player)
                    coat.view = view
                    coat.sentence.forEach(view::add)
                    coat.wearer = player
                }
                val view = checkNotNull(coat.view)
                while (coat.drawn < coat.street.size) view.add(coat.street[coat.drawn++])
                view.tick()
            } catch (failure: Exception) {
                coat.detach()
                coat.retryAt = now + 5_000
                warn("ORIGIN_PILLORY phase=STAIN_DISPLAY_FAILED player=$id", failure)
            }
            false
        }
    }

    override fun close() {
        coats.values.forEach(Coating::detach)
        coats.clear()
    }

    private companion object {
        const val STREET_MS = 30_000L
        const val RELEASE_MS = 15 * 60_000L
    }
}
