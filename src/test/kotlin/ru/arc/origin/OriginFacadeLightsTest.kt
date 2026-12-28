package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.data.type.Light
import org.bukkit.persistence.PersistentDataType
import ru.arc.config.ConfigManager
import ru.arc.origin.OriginFacadeLights.Lamp
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files

class OriginFacadeLightsTest : FreeSpec({
    val key = NamespacedKey("arc", "origin_facade_lights")
    val west = Lamp(-45, 80, -6, 15)
    val east = Lamp(36, 78, 42, 13)

    "lighting is optional and malformed or duplicated coordinates cannot edit part of a building" {
        fun read(groups: String, enabled: Boolean = true): List<Lamp> {
            val directory = Files.createTempDirectory("origin-facade")
            try {
                val file = Files.createDirectories(directory.resolve("modules")).resolve("origin-spawn.yml")
                Files.writeString(file, "plaza-decor: {facade-lighting: {enabled: $enabled, groups: {$groups}}}")
                return OriginFacadeLights.read(ConfigManager.ofModule(directory, "origin-spawn.yml"))
            } finally {
                ConfigManager.clear()
                directory.toFile().deleteRecursively()
            }
        }
        val valid = "auction: [[-45, 80, -6, 15]], guild: [[36, 78, 42, 13]]"
        read(valid) shouldBe listOf(west, east)
        fun street(size: Int) = (0 until size).joinToString(prefix = "street: [", postfix = "]") {
            "[${it % 32}, 70, ${it / 32}, 14]"
        }
        read(street(1024)).size shouldBe 1024
        read(street(1025)) shouldBe emptyList()
        val oneChunk = (0..256).joinToString(prefix = "dense: [", postfix = "]") {
            "[${it % 16}, ${70 + it / 256}, ${it / 16 % 16}, 14]"
        }
        read(oneChunk) shouldBe emptyList()
        read(valid, false) shouldBe emptyList()
        read("$valid, market: [[-45, 80, -6, 12]]") shouldBe emptyList()
        for (invalid in listOf("[0, 0, 0]", "[0, 0, 0, 16]", "[0, 0, 0, 0]", "[0.5, 80, 2, 13]", "null")) {
            read("$valid, stage: [$invalid]") shouldBe emptyList()
        }
    }

    "night follows the public plaza clock, including the late sunrise and the wrap at midnight" {
        for (hour in listOf(0L, 6_000, 11_999, 23_500, 23_999)) OriginFacadeLights.isNight(hour) shouldBe false
        for (hour in listOf(12_000L, 13_000, 18_000, 23_499)) OriginFacadeLights.isNight(hour) shouldBe true
    }

    "a frozen winter evening lights the loaded facade and handles a late chunk without loading it" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD).apply { time = 6_000 }
            val other = paper.addSimpleWorld("elsewhere")
            val lights = OriginFacadeLights()
            val chunk = world.getChunkAt(-3, -1)
            val block = world.getBlockAt(west.x, west.y, west.z)
            block.type shouldBe Material.AIR
            lights.start(world, listOf(west, east), 13_000)
            world.time shouldBe 6_000L
            (block.blockData as Light).level shouldBe west.level
            chunk.persistentDataContainer.has(key) shouldBe true
            world.isChunkLoaded(2, 2) shouldBe false
            lights.loaded(other.getChunkAt(2, 2))
            other.getBlockAt(east.x, east.y, east.z).type shouldBe Material.AIR
            lights.loaded(world.getChunkAt(2, 2))
            (world.getBlockAt(east.x, east.y, east.z).blockData as Light).level shouldBe east.level
            lights.tick(20)
            (block.blockData as Light).level shouldBe west.level
            lights.unloading(chunk)
            block.type shouldBe Material.AIR
            chunk.persistentDataContainer.has(key) shouldBe false
            (world.getBlockAt(east.x, east.y, east.z).blockData as Light).level shouldBe east.level
            lights.loaded(chunk)
            (block.blockData as Light).level shouldBe west.level
            lights.clear()
            block.type shouldBe Material.AIR
            world.getBlockAt(east.x, east.y, east.z).type shouldBe Material.AIR
            chunk.persistentDataContainer.has(key) shouldBe false
            lights.loaded(chunk)
            block.type shouldBe Material.AIR
        }
    }

    "ordinary dusk and dawn only borrow air and never take over map lighting or changed blocks" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD).apply { time = 11_999 }
            val chunk = world.getChunkAt(-3, -1)
            val fixtures = (0..5).map { west.copy(z = west.z + it) }
            val blocks = fixtures.map { it.block(chunk) }
            fun lamp(level: Int, wet: Boolean = false) =
                (Material.LIGHT.createBlockData() as Light).apply { this.level = level; isWaterlogged = wet }
            blocks[1].setType(Material.STONE, false)
            blocks[2].setBlockData(lamp(15), false)
            val lights = OriginFacadeLights()
            lights.start(world, fixtures, null)
            blocks[0].type shouldBe Material.AIR
            world.time = 12_000
            lights.tick(20)
            blocks[0].type shouldBe Material.LIGHT
            blocks[1].type shouldBe Material.STONE
            blocks[3].setType(Material.SPRUCE_PLANKS, false)
            blocks[4].setBlockData(lamp(7), false)
            blocks[5].setBlockData(lamp(15, true), false)
            world.time = 23_500
            lights.tick(40)
            blocks[0].type shouldBe Material.AIR
            blocks[1].type shouldBe Material.STONE
            (blocks[2].blockData as Light).level shouldBe 15
            blocks[3].type shouldBe Material.SPRUCE_PLANKS
            (blocks[4].blockData as Light).level shouldBe 7
            (blocks[5].blockData as Light).isWaterlogged shouldBe true
            chunk.persistentDataContainer.has(key) shouldBe false
        }
    }

    "after a crash the new layout reclaims its own lights and an off switch clears saved lamps" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val chunk = world.getChunkAt(-3, -1)
            val lamp = west.block(chunk)
            OriginFacadeLights().start(world, listOf(west), 13_000)
            OriginFacadeLights().start(world, listOf(west.copy(level = 12)), 13_000)
            (lamp.blockData as Light).level shouldBe 12
            OriginFacadeLights().start(world, emptyList(), null)
            lamp.type shouldBe Material.AIR
            chunk.persistentDataContainer.has(key) shouldBe false
            val malformed = intArrayOf(36, 78, 42, 14)
            chunk.persistentDataContainer.set(key, PersistentDataType.INTEGER_ARRAY, malformed)
            OriginFacadeLights().start(world, listOf(west), 13_000)
            lamp.type shouldBe Material.AIR
            chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY)?.toList() shouldBe malformed.toList()
            world.isChunkLoaded(2, 2) shouldBe false
        }
    }
})
