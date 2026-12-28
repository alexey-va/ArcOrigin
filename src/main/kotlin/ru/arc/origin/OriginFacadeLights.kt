package ru.arc.origin

import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.data.type.Light
import org.bukkit.persistence.PersistentDataType
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import java.util.concurrent.CancellationException

/** Night lighting for the streets, façades and entrances. Only empty air can be borrowed, never an existing map light. */
internal class OriginFacadeLights {
    data class Lamp(val x: Int, val y: Int, val z: Int, val level: Int) {
        val column get() = (x shr 4) to (z shr 4)
        fun block(chunk: Chunk) = chunk.getBlock(x and 15, y, z and 15)
    }

    private var world: World? = null
    private var fixedTime: Long? = null
    private var byColumn = emptyMap<Pair<Int, Int>, List<Lamp>>()
    private var lit = false
    private val warned = mutableSetOf<Pair<Int, Int>>()

    fun start(target: World?, lamps: List<Lamp>, time: Long?) {
        clear()
        if (target == null || target.name != GUILD_WORLD) return
        world = target
        fixedTime = time
        byColumn = lamps.groupBy { it.column }
        lit = lamps.isNotEmpty() && isNight(time ?: target.time)
        refresh(target)
    }

    fun tick(tick: Int) {
        if (fixedTime != null || byColumn.isEmpty() || tick % 20 != 0) return
        val target = world ?: return
        val night = isNight(target.time)
        if (lit == night) return
        lit = night
        refresh(target)
    }

    fun clear() {
        val target = world ?: return
        lit = false
        world = null
        refresh(target)
        byColumn = emptyMap()
        fixedTime = null
        warned.clear()
    }

    fun loaded(chunk: Chunk) {
        if (world !== chunk.world) return
        reconcile(chunk)
    }

    fun unloading(chunk: Chunk) {
        // A subsequent server build may not know about the journal. Leave a clean chunk on normal unload.
        if (world === chunk.world && chunk.isLoaded) reconcile(chunk, illuminate = false)
    }

    private fun refresh(target: World) {
        // Includes orphaned records after an unclean stop or a configuration change.
        val active = target.loadedChunks.sumOf { reconcile(it) }
        if (byColumn.isNotEmpty()) info("Origin facade lights: {} active in loaded chunks ({})",
            active, if (lit) "night" else "day")
    }

    private fun reconcile(chunk: Chunk, illuminate: Boolean = lit): Int {
        val column = chunk.x to chunk.z
        return try {
            val wanted = if (illuminate) byColumn[column].orEmpty() else emptyList()
            val storage = chunk.persistentDataContainer
            val saved = storage.get(KEY, PersistentDataType.INTEGER_ARRAY)
            if (wanted.isEmpty() && saved == null) return 0
            val previous = saved?.let { decode(it, chunk) }.orEmpty()
            val active = linkedSetOf<Lamp>()
            for (lamp in previous) {
                val block = lamp.block(chunk)
                val data = block.blockData as? Light ?: continue
                if (data.isWaterlogged || data.level != lamp.level) continue
                if (lamp in wanted) active += lamp else block.setType(Material.AIR, false)
            }
            val install = wanted.filter { lamp ->
                lamp !in active && lamp.y in chunk.world.minHeight until chunk.world.maxHeight &&
                    lamp.block(chunk).type == Material.AIR
            }
            active += install
            // Write the ownership record before touching air. A failed write is harmless on recovery.
            if (previous != active) {
                if (active.isEmpty()) storage.remove(KEY)
                else storage.set(KEY, PersistentDataType.INTEGER_ARRAY, encode(active))
            }
            for (lamp in install) {
                val data = Material.LIGHT.createBlockData() as Light
                data.level = lamp.level
                lamp.block(chunk).setBlockData(data, false)
            }
            if (active.size != wanted.size && warned.add(column)) {
                warn("Origin facade lights: skipped {} occupied or out-of-height positions in chunk {}",
                    wanted.size - active.size, column)
            }
            active.size
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            if (warned.add(column)) warn("Origin facade lights failed in chunk {}: {}", column,
                failure.message ?: failure.javaClass.simpleName)
            0
        }
    }

    companion object {
        private val KEY = NamespacedKey("arc", "origin_facade_lights")
        private const val LIMIT = 1024
        private const val CHUNK_LIMIT = 256
        private const val WIDTH = 4

        fun isNight(time: Long) = time in 12_000L until 23_500L

        fun read(source: Config): List<Lamp> {
            val section = source.map<Any?>("plaza-decor", emptyMap())["facade-lighting"] as? Map<*, *>
            if (section?.get("enabled") != true) return emptyList()
            return try {
                val groups = requireNotNull(section["groups"] as? Map<*, *>)
                val lamps = mutableListOf<Lamp>()
                for ((name, rows) in groups) {
                    require(rows is List<*> && rows.isNotEmpty() && lamps.size + rows.size <= LIMIT)
                    for (row in rows) {
                        require(row is List<*> && row.size == WIDTH) { "Expected [x, y, z, level] in $name" }
                        val values = row.map { it.toString().toInt() }
                        val lamp = Lamp(values[0], values[1], values[2], values[3])
                        require(lamp.level in 1..15) { "Invalid light level in $name" }
                        lamps += lamp
                    }
                }
                require(lamps.isNotEmpty() && lamps.distinctBy { Triple(it.x, it.y, it.z) }.size == lamps.size) {
                    "Expected unique facade light positions"
                }
                require(lamps.groupingBy { it.column }.eachCount().values.all { it <= CHUNK_LIMIT }) {
                    "Too many light sources in one chunk"
                }
                lamps
            } catch (invalid: IllegalArgumentException) {
                warn("Skipping Origin facade lighting: {}", invalid.message)
                emptyList()
            }
        }

        private fun encode(lamps: Set<Lamp>) = lamps.flatMap { listOf(it.x, it.y, it.z, it.level) }.toIntArray()

        private fun decode(saved: IntArray, chunk: Chunk): Set<Lamp> {
            require(saved.size <= CHUNK_LIMIT * WIDTH && saved.size % WIDTH == 0) { "Invalid light record size" }
            return (saved.indices step WIDTH).mapTo(linkedSetOf()) { i ->
                val lamp = Lamp(saved[i], saved[i + 1], saved[i + 2], saved[i + 3])
                require(lamp.column == (chunk.x to chunk.z) && lamp.level in 1..15 &&
                    lamp.y in chunk.world.minHeight until chunk.world.maxHeight) { "Invalid light record" }
                lamp
            }
        }
    }
}
