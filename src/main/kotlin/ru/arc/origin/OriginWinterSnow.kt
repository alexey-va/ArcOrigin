package ru.arc.origin

import io.papermc.paper.event.packet.PlayerChunkLoadEvent
import org.bukkit.Chunk
import org.bukkit.HeightMap
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Snowable
import org.bukkit.block.data.type.Snow
import org.bukkit.event.block.BlockFadeEvent
import org.bukkit.persistence.PersistentDataType
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import java.util.concurrent.CancellationException

/** Sculpted vanilla snow on surveyed verges. Never loads a chunk or replaces existing snow. */
internal class OriginWinterSnow(
    private val createLayer: (Int) -> Snow = { depth ->
        (Material.SNOW.createBlockData() as Snow).apply { layers = depth }
    },
) {
    private val layers = mutableMapOf<Int, Snow>()
    private fun layer(depth: Int) = layers.getOrPut(depth) { createLayer(depth) }

    data class Cell(val x: Int, val y: Int, val z: Int, val depth: Int = 1) {
        val column get() = (x shr 4) to (z shr 4)
        fun block(chunk: Chunk) = chunk.getBlock(x and 15, y, z and 15)
    }

    private var world: World? = null
    private var layout = emptyMap<Pair<Int, Int>, Set<Cell>>()
    private val pending = linkedMapOf<Pair<Int, Int>, Chunk>()
    private val waitingForViewer = mutableSetOf<Pair<Int, Int>>()
    private val owned = mutableSetOf<Cell>()
    private val warned = mutableSetOf<Pair<Int, Int>>()
    private var starting = false
    private var requested = 0

    fun start(target: World?, cells: List<Cell>) {
        clear()
        if (target == null || target.name != GUILD_WORLD) return
        world = target
        layout = cells.groupBy { it.column }.mapValues { it.value.toSet() }
        requested = 0
        starting = cells.isNotEmpty()
        target.loadedChunks.sortedBy { it.x * it.x + it.z * it.z }.forEach(::loaded)
    }

    fun loaded(chunk: Chunk) {
        if (world !== chunk.world) return
        val column = chunk.x to chunk.z
        // Warm each column once. Chunks on the edge of Spawn can then cycle without any viewers.
        if (column in layout) {
            if (column !in waitingForViewer || chunk.persistentDataContainer.has(KEY)) pending[column] = chunk
        } else if (chunk.persistentDataContainer.has(KEY)) {
            // A crash can leave a journal even when the new season is disabled.
            reconcile(chunk, emptySet())
        }
    }

    fun onPlayerChunkLoad(event: PlayerChunkLoadEvent) {
        if (waitingForViewer.isEmpty()) return
        val chunk = event.chunk
        if (world !== chunk.world) return
        val column = chunk.x to chunk.z
        if (column in waitingForViewer) pending[column] = chunk
    }

    fun unloading(chunk: Chunk, save: Boolean) {
        if (world !== chunk.world) return
        val column = chunk.x to chunk.z
        val queued = pending.remove(column) != null
        if (!queued && column in waitingForViewer) return
        if (save && chunk.isLoaded && chunk.persistentDataContainer.has(KEY)) reconcile(chunk, emptySet())
        val cells = layout[column] ?: return
        if (!queued) waitingForViewer += column
        owned.removeAll(cells)
    }

    fun clear() {
        val target = world ?: return
        world = null
        pending.clear()
        waitingForViewer.clear()
        starting = false
        for (chunk in target.loadedChunks) {
            if (chunk.persistentDataContainer.has(KEY)) reconcile(chunk, emptySet())
        }
        layout = emptyMap()
        owned.clear()
        warned.clear()
    }

    fun tick() {
        // A full town is thousands of block updates. Commit whole chunks, spreading work across ticks.
        var budget = 256
        var remaining = 4
        while (pending.isNotEmpty() && remaining-- > 0) {
            val (column, chunk) = pending.entries.first()
            val cells = layout.getValue(column)
            if (cells.size > budget) break
            pending.remove(column)
            if (!chunk.isLoaded) continue
            waitingForViewer.remove(column)
            if (starting) requested += cells.size
            reconcile(chunk, cells)
            budget -= cells.size
        }
        if (starting && pending.isEmpty()) {
            starting = false
            info("Origin winter snow: {} active, {} requested in loaded chunks", owned.size, requested)
        }
    }

    fun ownedDepth(block: Block): Int? {
        if (world !== block.world || block.type != Material.SNOW) return null
        val depth = (block.blockData as? Snow)?.layers ?: return null
        return depth.takeIf { Cell(block.x, block.y, block.z, it) in owned }
    }

    fun onFade(event: BlockFadeEvent) {
        val block = event.block
        if (world !== block.world) return
        // A full drift can also cause the grass beneath it to revert to dirt on a random tick.
        val snow = when {
            block.type == Material.SNOW && event.newState.type.isAir -> block
            block.type in SNOWABLE && event.newState.type == Material.DIRT -> block.getRelative(BlockFace.UP)
            else -> return
        }
        if (ownedDepth(snow) != null) event.isCancelled = true
    }

    private fun reconcile(chunk: Chunk, wanted: Set<Cell>) {
        val column = chunk.x to chunk.z
        try {
            val storage = chunk.persistentDataContainer
            val previous = storage.get(KEY, PersistentDataType.INTEGER_ARRAY)?.let { decode(it, chunk) }.orEmpty()
            val next = linkedMapOf<Cell, Int>()
            for ((cell, ground) in previous) {
                val block = cell.block(chunk)
                val unchanged = (block.blockData as? Snow)?.layers == cell.depth
                if (unchanged && cell in wanted) {
                    next[cell] = ground
                    owned += cell
                    continue
                }
                owned -= cell
                if (unchanged) block.setType(Material.AIR, false)
                if (ground != 0 && block.type == Material.AIR) setSnowy(block, ground, false)
            }
            val install = mutableListOf<Cell>()
            for (cell in wanted) {
                if (cell in next || cell.y !in (chunk.world.minHeight + 1) until chunk.world.maxHeight) continue
                val block = cell.block(chunk)
                val surface = block.world.getHighestBlockYAt(cell.x, cell.z, HeightMap.WORLD_SURFACE)
                if (!isExposedAir(block, surface)) continue
                val below = block.getRelative(BlockFace.DOWN)
                if (!below.type.isSolid || !layer(cell.depth).isSupported(block)) continue
                val ground = below.blockData
                // Remember only grass sides we change. Existing snowy surfaces belong to the map.
                next[cell] = if (ground is Snowable && !ground.isSnowy) {
                    SNOWABLE.indexOf(below.type).coerceAtLeast(0)
                } else 0
                install += cell
            }
            if (previous != next) {
                if (next.isEmpty()) storage.remove(KEY)
                else storage.set(KEY, PersistentDataType.INTEGER_ARRAY, encode(next))
            }
            for (cell in install) {
                val block = cell.block(chunk)
                block.setBlockData(layer(cell.depth), false)
                owned += cell
                val ground = next.getValue(cell)
                if (ground != 0) setSnowy(block, ground, true)
            }
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            if (warned.add(column)) warn("Origin winter snow skipped chunk {}: {}", column,
                failure.message ?: failure.javaClass.simpleName)
        }
    }

    private fun setSnowy(block: Block, ground: Int, value: Boolean) {
        val below = block.getRelative(BlockFace.DOWN)
        if (below.type != SNOWABLE[ground]) return
        val data = below.blockData as? Snowable ?: return
        if (data.isSnowy == value) return
        data.isSnowy = value
        below.setBlockData(data, false)
    }

    companion object {
        private val KEY = NamespacedKey("arc", "origin_winter_snow")
        // Persist stable codes instead of Material ordinals. Zero means no grass change.
        private val SNOWABLE = listOf(null, Material.GRASS_BLOCK, Material.PODZOL, Material.MYCELIUM)
        private const val DEPTH_FORMAT = -1000
        private const val MAX_CELLS = 25_000
        private const val RESOURCE = "/origin-winter-snow.txt"

        internal fun isExposedAir(block: Block, surface: Int): Boolean {
            if (block.type != Material.AIR) return false
            // Some surveyed lawns still report a surface one or two blocks above the ground.
            // Check the entire disputed space, never accepting a roof or scanning a tall column.
            return when (surface - block.y) {
                -1, 0 -> true
                1 -> block.getRelative(BlockFace.UP).type.isAir
                else -> false
            }
        }

        fun read(source: Config): List<Cell> {
            val winter = source.map<Any?>("plaza-decor.new-year", emptyMap())
            if (winter["enabled"] != true || winter["ground-snow"] != true) return emptyList()
            return try {
                requireNotNull(OriginWinterSnow::class.java.getResourceAsStream(RESOURCE)) { "Missing snow map" }
                    .bufferedReader().useLines(::parse)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                warn("Skipping Origin ground snow: {}", failure.message ?: failure.javaClass.simpleName)
                emptyList()
            }
        }

        // Inclusive X runs. One cell per horizontal position keeps every chunk within the tick budget.
        fun parse(lines: Sequence<String>): List<Cell> {
            val cells = linkedMapOf<Pair<Int, Int>, Cell>()
            lines.forEachIndexed { index, line ->
                val row = line.split(' ').map(String::toInt)
                require(index < MAX_CELLS && row.size == 5) { "Invalid snow row ${index + 1}" }
                val (first, last, y, z, depth) = row
                require(first in -320..320 && last in first..320 && y in 48..111 && z in -256..256 && depth in 1..8) {
                    "Invalid snow run ${index + 1}"
                }
                for (x in first..last) {
                    require(cells.put(x to z, Cell(x, y, z, depth)) == null && cells.size <= MAX_CELLS) {
                        "Duplicate or excessive snow cover at row ${index + 1}"
                    }
                }
            }
            require(cells.isNotEmpty()) { "Empty snow map" }
            return cells.values.toList()
        }

        // The marker is outside the surveyed X range. Older journals always owned a single layer.
        private fun encode(rows: Map<Cell, Int>) = intArrayOf(DEPTH_FORMAT) + rows.flatMap { (cell, ground) ->
            listOf(cell.x, cell.y, cell.z, ground, cell.depth)
        }.toIntArray()

        private fun decode(saved: IntArray, chunk: Chunk): Map<Cell, Int> {
            val modern = saved.firstOrNull() == DEPTH_FORMAT
            val start = if (modern) 1 else 0
            val width = if (modern) 5 else 4
            val size = saved.size - start
            require(size in 1..(width * 256) && size % width == 0) { "Invalid snow record size" }
            val entries = mutableMapOf<Cell, Int>()
            val seen = mutableSetOf<Pair<Int, Int>>()
            for (i in start until saved.size step width) {
                val cell = Cell(saved[i], saved[i + 1], saved[i + 2], if (modern) saved[i + 4] else 1)
                val ground = saved[i + 3]
                require(cell.column == (chunk.x to chunk.z) && cell.y in 48..111 &&
                    cell.y in (chunk.world.minHeight + 1) until chunk.world.maxHeight &&
                    cell.depth in 1..8 && ground in SNOWABLE.indices &&
                    seen.add(cell.x to cell.z)) { "Invalid snow record" }
                entries[cell] = ground
            }
            return entries
        }
    }
}
