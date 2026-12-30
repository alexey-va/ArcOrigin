package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.papermc.paper.event.packet.PlayerChunkLoadEvent
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.data.Snowable
import org.bukkit.block.data.type.Snow
import org.bukkit.event.block.BlockFadeEvent
import org.bukkit.persistence.PersistentDataType
import ru.arc.config.ConfigManager
import ru.arc.origin.OriginWinterSnow.Cell
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files

// MockBukkit does not implement BlockData.isSupported. The world, block writes and chunk journal are real mocks.
private fun testLayer(depth: Int = 1, accepts: (Block) -> Boolean = { true }): Snow {
    val snow = mockk<Snow>()
    every { snow.material } returns Material.SNOW
    every { snow.layers } returns depth
    every { snow.clone() } returns snow
    every { snow.isSupported(any<Block>()) } answers { accepts(firstArg()) }
    return snow
}

private fun OriginWinterSnow.cancelled(block: Block, after: Material = Material.AIR): Boolean {
    val state = mockk<BlockState> { every { type } returns after }
    return BlockFadeEvent(block, state).also(::onFade).isCancelled
}

class OriginWinterSnowTest : FreeSpec({
    val key = NamespacedKey("arc", "origin_winter_snow")
    val west = Cell(-46, 70, -5)
    val east = Cell(39, 70, 5)

    "a winter switch opts in to a checked outdoor layout and the old display list does not" {
        val root = Files.createTempDirectory("origin-winter-snow")
        try {
            val file = Files.createDirectories(root.resolve("modules")).resolve("origin-spawn.yml")
            Files.writeString(file, "plaza-decor: {new-year: {enabled: true, snow-banks: []}}")
            val source = ConfigManager.ofModule(root, "origin-spawn.yml")
            OriginWinterSnow.read(source) shouldBe emptyList()
            source.setBoolean("plaza-decor.new-year.ground-snow", true)
            val layout = OriginWinterSnow.read(source)
            check(layout.size in 1..25_000)
            check(layout.any { it.x in -30..-22 && it.z in 4..15 })
            check(layout.any { it.x in -75..-32 && it.z in -95..-30 })
            val bank = layout.filter { it.x in -17..-11 && it.z in 7..14 }
            check(bank.any { it.depth >= 7 } && bank.any { it.depth <= 3 })
            check(layout.none { it.x in -3..3 && it.z in -3..3 && it.depth > 1 })
            check(layout.none { it.x == 62 && it.z == 61 }) // Savva's new seat
            layout.distinctBy { it.x to it.z }.size shouldBe layout.size
            source.setBoolean("plaza-decor.new-year.enabled", false)
            OriginWinterSnow.read(source) shouldBe emptyList()
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "runs describe a single snow block per column with one to eight layers" {
        val run = "-3 -1 70 21 1"
        OriginWinterSnow.parse(sequenceOf(run)) shouldBe (-3..-1).map { Cell(it, 70, 21) }
        OriginWinterSnow.parse(sequenceOf("1 2 70 21 8")) shouldBe (1..2).map { Cell(it, 70, 21, 8) }
        for (invalid in listOf("0 1 70 10", "0 1 70 10 0", "0 1 70 10 9", "0 -1 70 10 1", "0 1 23 10 1",
            "-2 0 71 21 1", "0 5 70 -257 1", "2 9999999 70 10 1", "a 3 70 21 1")) {
            shouldThrow<IllegalArgumentException> { OriginWinterSnow.parse(sequenceOf(run, invalid)) }
        }
        shouldThrow<IllegalArgumentException> {
            OriginWinterSnow.parse((0..40).asSequence().map { "-320 320 70 $it 1" })
        }
    }

    "drifts migrate one-layer journals, protect the lawn and release only their exact depth" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val chunk = world.getChunkAt(2, 0)
            val bank = east.copy(depth = 8)
            val slope = east.copy(x = east.x + 1, depth = 4)
            val native = east.copy(x = east.x + 2, depth = 5)
            val block = bank.block(chunk)
            val grass = block.getRelative(BlockFace.DOWN)
            grass.setType(Material.GRASS_BLOCK, false)
            grass.setBlockData((grass.blockData as Snowable).apply { isSnowy = true }, false)
            for (p in listOf(slope, native)) p.block(chunk).getRelative(BlockFace.DOWN).setType(Material.STONE, false)
            block.setBlockData(testLayer(), false)
            native.block(chunk).setBlockData(testLayer(5), false)
            chunk.persistentDataContainer.set(key, PersistentDataType.INTEGER_ARRAY,
                intArrayOf(east.x, east.y, east.z, 1))
            val snow = OriginWinterSnow { testLayer(it) }
            snow.start(world, listOf(bank, slope, native))
            snow.tick()
            (block.blockData as Snow).layers shouldBe 8
            (slope.block(chunk).blockData as Snow).layers shouldBe 4
            snow.ownedDepth(block) shouldBe 8
            snow.ownedDepth(slope.block(chunk)) shouldBe 4
            snow.ownedDepth(native.block(chunk)) shouldBe null
            snow.cancelled(block) shouldBe true
            snow.cancelled(grass, Material.DIRT) shouldBe true
            snow.cancelled(native.block(chunk)) shouldBe false
            slope.block(chunk).setBlockData(testLayer(3), false)
            snow.cancelled(slope.block(chunk)) shouldBe false
            snow.ownedDepth(slope.block(chunk)) shouldBe null
            val recovery = OriginWinterSnow { testLayer(it) }
            recovery.start(world, listOf(bank, slope, native))
            recovery.tick()
            recovery.cancelled(block) shouldBe true
            recovery.cancelled(slope.block(chunk)) shouldBe false
            recovery.clear()
            block.type shouldBe Material.AIR
            (grass.blockData as Snowable).isSnowy shouldBe false
            (slope.block(chunk).blockData as Snow).layers shouldBe 3
            (native.block(chunk).blockData as Snow).layers shouldBe 5
            chunk.persistentDataContainer.has(key) shouldBe false
        }
    }

    "stale lawn heights allow snow only when the entire gap above the ground is air" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val air = world.getBlockAt(-14, 68, -31)
            air.getRelative(BlockFace.DOWN).setType(Material.MOSS_BLOCK, false)
            val over = air.getRelative(BlockFace.UP)
            OriginWinterSnow.isExposedAir(air, 67) shouldBe true
            OriginWinterSnow.isExposedAir(air, 68) shouldBe true
            OriginWinterSnow.isExposedAir(air, 69) shouldBe true
            OriginWinterSnow.isExposedAir(air, 66) shouldBe false
            OriginWinterSnow.isExposedAir(air, 70) shouldBe false
            over.setType(Material.GLASS, false)
            OriginWinterSnow.isExposedAir(air, 69) shouldBe false
            over.setType(Material.AIR, false)
            for (material in listOf(Material.WATER, Material.SHORT_GRASS, Material.STONE)) {
                air.setType(material, false)
                OriginWinterSnow.isExposedAir(air, 68) shouldBe false
                OriginWinterSnow.isExposedAir(air, 69) shouldBe false
                air.type shouldBe material
            }
        }
    }

    "only owned single layers resist melting, while roofs, water and map snow stay untouched" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val other = paper.addSimpleWorld("elsewhere")
            val chunk = world.getChunkAt(-3, -1)
            val cells = (0..7).map { west.copy(x = west.x + it) }
            val blocks = cells.map { it.block(chunk) }
            blocks.forEach { it.getRelative(BlockFace.DOWN).setType(Material.STONE, false) }
            val grass = blocks[0].getRelative(BlockFace.DOWN)
            grass.setType(Material.GRASS_BLOCK, false)
            blocks[1].setBlockData(testLayer(), false)
            blocks[2].setType(Material.WATER, false)
            blocks[3].getRelative(BlockFace.UP, 4).setType(Material.STONE, false)
            blocks[4].getRelative(BlockFace.DOWN).setType(Material.AIR, false)
            val snow = OriginWinterSnow { testLayer { it.x != blocks[5].x } }
            snow.start(world, cells + east)
            blocks[0].type shouldBe Material.AIR
            snow.tick()
            world.isChunkLoaded(2, 0) shouldBe false
            blocks[0].type shouldBe Material.SNOW
            (grass.blockData as Snowable).isSnowy shouldBe true
            blocks[1].type shouldBe Material.SNOW
            blocks[2].type shouldBe Material.WATER
            for (i in 3..5) blocks[i].type shouldBe Material.AIR
            snow.cancelled(blocks[0]) shouldBe true
            snow.cancelled(blocks[0], Material.ICE) shouldBe false
            snow.cancelled(blocks[1]) shouldBe false
            snow.cancelled(blocks[2]) shouldBe false
            val elsewhere = other.getBlockAt(west.x, west.y, west.z)
            elsewhere.setBlockData(testLayer(), false)
            snow.cancelled(elsewhere) shouldBe false
            blocks[6].setBlockData(testLayer(2), false)
            blocks[7].setType(Material.BRICKS, false)
            snow.cancelled(blocks[6]) shouldBe false
            chunk.persistentDataContainer.has(key) shouldBe true
            snow.unloading(chunk, true)
            blocks[0].type shouldBe Material.AIR
            (grass.blockData as Snowable).isSnowy shouldBe false
            blocks[1].type shouldBe Material.SNOW
            blocks[2].type shouldBe Material.WATER
            (blocks[6].blockData as Snow).layers shouldBe 2
            blocks[7].type shouldBe Material.BRICKS
            chunk.persistentDataContainer.has(key) shouldBe false
            snow.loaded(chunk)
            snow.onPlayerChunkLoad(PlayerChunkLoadEvent(chunk, paper.addPlayer("Visitor")))
            snow.tick()
            blocks[0].type shouldBe Material.SNOW
            snow.clear()
            blocks[0].type shouldBe Material.AIR
            blocks[1].type shouldBe Material.SNOW
            elsewhere.type shouldBe Material.SNOW
        }
    }

    "background reloads stay clean until the first viewer and more viewers do not rescan the chunk" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val chunk = world.getChunkAt(2, 0)
            val elsewhere = paper.addSimpleWorld("other").getChunkAt(2, 0)
            val first = PlayerChunkLoadEvent(chunk, paper.addPlayer("First"))
            val second = PlayerChunkLoadEvent(chunk, paper.addPlayer("Second"))
            val bank = east.copy(depth = 6)
            val unsupported = east.copy(x = east.x + 1)
            val block = bank.block(chunk)
            val grass = block.getRelative(BlockFace.DOWN)
            grass.setType(Material.GRASS_BLOCK, false)
            unsupported.block(chunk).getRelative(BlockFace.DOWN).setType(Material.STONE, false)
            // The unsupported cell would be checked again even if a duplicate pass adopted the existing drift.
            var checks = 0
            val snow = OriginWinterSnow { depth ->
                testLayer(depth) { candidate -> checks++; candidate.x == bank.x }
            }
            snow.start(world, listOf(bank, unsupported))
            snow.tick()
            snow.ownedDepth(block) shouldBe 6
            checks shouldBe 2
            snow.unloading(chunk, true)
            repeat(40) {
                snow.loaded(chunk)
                snow.tick()
                block.type shouldBe Material.AIR
                chunk.persistentDataContainer.has(key) shouldBe false
                snow.unloading(chunk, true)
            }
            snow.loaded(chunk)
            snow.onPlayerChunkLoad(PlayerChunkLoadEvent(elsewhere, first.player))
            snow.tick()
            checks shouldBe 2
            (grass.blockData as Snowable).isSnowy shouldBe false
            snow.onPlayerChunkLoad(first)
            snow.unloading(chunk, true)
            snow.loaded(chunk)
            snow.tick()
            checks shouldBe 2
            snow.onPlayerChunkLoad(first)
            snow.onPlayerChunkLoad(second)
            block.type shouldBe Material.AIR
            snow.tick()
            snow.ownedDepth(block) shouldBe 6
            snow.cancelled(block) shouldBe true
            (grass.blockData as Snowable).isSnowy shouldBe true
            repeat(3) {
                snow.onPlayerChunkLoad(second)
                snow.tick()
            }
            checks shouldBe 4
            snow.clear()
            block.type shouldBe Material.AIR
            (grass.blockData as Snowable).isSnowy shouldBe false
            chunk.persistentDataContainer.has(key) shouldBe false
        }
    }

    "a saved journal still recovers without a viewer and a new season warms the chunk again" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val chunk = world.getChunkAt(2, 0)
            val block = east.block(chunk)
            block.getRelative(BlockFace.DOWN).setType(Material.STONE, false)
            val snow = OriginWinterSnow { testLayer(it) }
            snow.start(world, listOf(east))
            snow.tick()
            snow.unloading(chunk, false)
            snow.ownedDepth(block) shouldBe null
            chunk.persistentDataContainer.has(key) shouldBe true
            snow.loaded(chunk)
            snow.tick()
            snow.ownedDepth(block) shouldBe 1
            snow.unloading(chunk, true)
            block.type shouldBe Material.AIR
            chunk.persistentDataContainer.has(key) shouldBe false
            snow.start(world, listOf(east))
            snow.tick()
            snow.ownedDepth(block) shouldBe 1
            snow.start(world, emptyList())
            snow.tick()
            block.type shouldBe Material.AIR
            chunk.persistentDataContainer.has(key) shouldBe false
        }
    }

    "late loads, pending unloads, crash recovery and corrupt ownership stay local to their chunk" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val snow = OriginWinterSnow { testLayer() }
            snow.start(world, listOf(east, west))
            val chunk = world.getChunkAt(2, 0)
            val block = east.block(chunk)
            block.getRelative(BlockFace.DOWN).setType(Material.STONE, false)
            snow.loaded(chunk)
            snow.unloading(chunk, false)
            snow.tick()
            block.type shouldBe Material.AIR
            snow.loaded(chunk)
            snow.tick()
            block.type shouldBe Material.SNOW
            val resumed = OriginWinterSnow { testLayer() }
            resumed.start(world, listOf(east))
            resumed.tick()
            resumed.cancelled(block) shouldBe true
            OriginWinterSnow().start(world, emptyList())
            block.type shouldBe Material.AIR
            val broken = intArrayOf(west.x, west.y, west.z, 1)
            chunk.persistentDataContainer.set(key, PersistentDataType.INTEGER_ARRAY, broken)
            val recovery = OriginWinterSnow { testLayer() }
            recovery.start(world, listOf(east))
            recovery.tick()
            block.type shouldBe Material.AIR
            chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY)?.toList() shouldBe broken.toList()
            world.isChunkLoaded(-3, -1) shouldBe false
        }
    }
})
