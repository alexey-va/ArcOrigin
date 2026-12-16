package ru.arc.origin

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

/** Paused sentences belong to players. Only a running sentence owns a place on the stage. */
internal class PilloryPauses(private val storage: PersistentDataContainer) {
    data class Pause(val record: PillorySentence, val since: Long) {
        fun resume(kind: PilloryKind, name: String, now: Long) =
            record.copy(kind = kind, name = name, until = now + (record.until - since))
    }

    private val byId = mutableMapOf<UUID, Pause>()
    private val prefix = "pillory_pause_"
    private fun key(id: UUID) = NamespacedKey("arcorigin", "$prefix$id")

    fun load() {
        byId.clear()
        for (key in storage.keys) {
            if (key.namespace != "arcorigin" || !key.key.startsWith(prefix)) continue
            val raw = storage.get(key, PersistentDataType.STRING) ?: continue
            val parts = raw.split('\n', limit = 3)
            if (parts.size != 3) continue
            val kind = PilloryKind.entries.find { it.id == parts[0] } ?: continue
            val since = parts[1].toLongOrNull() ?: continue
            val record = PillorySentence.read(kind, parts[2], since) ?: continue
            if (key(record.id) == key) byId[record.id] = Pause(record, since)
        }
    }

    operator fun get(id: UUID) = byId[id]
    fun find(name: String) = byId.values.firstOrNull { it.record.name.equals(name, true) }?.record

    fun save(record: PillorySentence, now: Long) {
        storage.set(key(record.id), PersistentDataType.STRING, "${record.kind.id}\n$now\n${record.encode()}")
        byId[record.id] = Pause(record, now)
    }

    fun remove(id: UUID) {
        if (byId.remove(id) != null) storage.remove(key(id))
    }
}
