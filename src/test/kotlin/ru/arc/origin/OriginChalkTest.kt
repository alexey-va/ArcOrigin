package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.DyeColor
import org.bukkit.FluidCollisionMode
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.WeatherType
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Snow
import org.bukkit.inventory.ItemStack
import org.bukkit.util.BoundingBox
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Transformation
import org.bukkit.util.Vector
import org.bukkit.util.VoxelShape
import org.mockbukkit.mockbukkit.block.BlockMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.world.Coordinate
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

// MockBukkit does not trace blocks or supply collision shapes. Intersect the actual fixture
// cuboids nearest-first, respecting both the caller's reach and the visible layer of snow.
private class ChalkStreet : WorldMock() {
    private val terrain = mutableMapOf<Coordinate, BlockMock>()
    private val cube = BoundingBox(.0, .0, .0, 1.0, 1.0, 1.0)
    private val steps = listOf(BoundingBox(.0, .0, .0, 1.0, .5, 1.0), BoundingBox(.5, .5, .0, 1.0, 1.0, 1.0))
    var roofX = -1
    var traces = 0

    override fun createBlock(at: Coordinate): BlockMock = terrain.getOrPut(at) {
        object : BlockMock(Material.AIR, Location(this, at.x.toDouble(), at.y.toDouble(), at.z.toDouble())) {
            override fun getCollisionShape() = object : VoxelShape {
                override fun getBoundingBoxes() = when (type) {
                    Material.STONE_STAIRS -> steps
                    Material.AIR, Material.SNOW -> emptyList()
                    else -> listOf(cube)
                }
                override fun overlaps(other: BoundingBox) = boundingBoxes.any { it.overlaps(other) }
            }
        }
    }

    override fun getHighestBlockYAt(x: Int, z: Int, heightMap: HeightMap) = if (x == roofX) 74 else 69

    override fun rayTraceBlocks(start: Location, direction: Vector, maxDistance: Double,
        fluidCollisionMode: FluidCollisionMode, ignorePassableBlocks: Boolean): RayTraceResult? {
        traces++
        val from = start.toVector()
        var nearest: RayTraceResult? = null
        var distance = maxDistance
        for (block in terrain.values) {
            if (block.type.isAir) continue
            val boxes = if (block.type == Material.SNOW && !ignorePassableBlocks)
                listOf(BoundingBox(.0, .0, .0, 1.0, (block.blockData as Snow).layers / 8.0, 1.0))
            else block.collisionShape.boundingBoxes
            for (box in boxes) {
                val hit = box.clone().shift(block.x.toDouble(), block.y.toDouble(), block.z.toDouble())
                    .rayTrace(from, direction, distance) ?: continue
                nearest = RayTraceResult(hit.hitPosition, block, hit.hitBlockFace)
                distance = hit.hitPosition.distance(from)
            }
        }
        return nearest
    }
}

private class ChalkStamp(val at: Location, var type: Material) {
    val display = mockk<PacketBlockDisplay>(relaxed = true)
    var removed = 0
    lateinit var pose: Transformation
    init {
        every { display.transformation = any() } answers { pose = firstArg() }
        every { display.blockData = any() } answers { type = firstArg<BlockData>().material }
        every { display.remove() } answers { removed++ }
    }
}

private class ChalkTestRig(val paper: MockBukkitTestRuntime) {
    val street = ChalkStreet().also {
        it.name = "Chalk"
        paper.server.addWorld(it)
        it.getChunkAt(0, 0)
        for (x in 6..9) for (z in 4..6) it.getBlockAt(x, 69, z).type = Material.STONE
    }
    var sent = true
    val paints = mutableListOf<ChalkStamp>()
    val renderer = mockk<PaperPacketDisplays>()
    val chalk = OriginChalk(street, renderer)
    val artist = player("Artist")
    init {
        every { renderer.spawnBlock(any(), any()) } answers {
            ChalkStamp(firstArg<Location>(), secondArg<BlockData>().material).also(paints::add).display
        }
    }

    fun player(name: String) = object : PlayerMock(paper.server, name) {
        override fun isChunkSent(chunkKey: Long) = sent
    }.also {
        paper.server.addPlayer(it)
        it.inventory.setItemInMainHand(originChalk(DyeColor.RED))
    }

    fun aim(x: Int, z: Int = 42, y: Double = 70.0, player: PlayerMock = artist) {
        val feet = Location(street, 7.5, 70.0, 3.25)
        feet.direction = ChalkCell(x, y, z).center(street).toVector().subtract(feet.toVector().setY(feet.y + player.eyeHeight))
        player.teleport(feet)
    }

    fun pulse(player: PlayerMock = artist, clicks: Int = 1) {
        repeat(clicks) { chalk.stroke(player, checkNotNull(originChalkColor(player.inventory.itemInMainHand)), player.isSneaking) }
        chalk.tick()
    }

    fun live() = paints.filter { it.removed == 0 }
}

private fun chalkTest(check: ChalkTestRig.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val rig = ChalkTestRig(paper)
        rig.chalk.use { rig.check() }
        rig.paints.all { it.removed == 1 } shouldBe true
    }
}

class OriginChalkTest : StringSpec({
    "chalk reaches a visible cell through a firing slit but cannot draw or erase through a brick" {
        chalkTest {
            aim(60)
            val surface = OriginChalkSurface(street)
            val eye = Location(street, 7.5, 72.0, 3.8)
            val cell = ChalkCell(60, 70.0, 55)
            val direction = cell.center(street).toVector().subtract(eye.toVector())
            eye.direction = direction
            val wall = checkNotNull(SnowFort.shape(artist.uniqueId, JobPoint(7.5, 70.0, 4.5), 1.0, direction) { at, _ -> at })
            surface.aim(artist, eye, 4.5) shouldBe cell
            surface.walls = listOf(wall)
            surface.aim(artist, eye, 4.5) shouldBe null
            surface.visible(artist, eye, 4.5, cell) shouldBe false
            wall.breakAt(wall.columns + wall.columns / 2)
            surface.aim(artist, eye, 4.5) shouldBe cell
            surface.visible(artist, eye, 4.5, cell) shouldBe true
        }
    }

    "four-tick use pulses preserve a curved stroke without duplicates or a release tail" {
        chalkTest {
            aim(56, 42)
            pulse(clicks = 3)
            val dot = paints.single()
            dot.type shouldBe Material.RED_CONCRETE_POWDER
            dot.pose.scale.x shouldBe .125f
            dot.pose.translation.x shouldBe -.0625f
            verify { dot.display.viewRange = 14f / 64f }
            verify(exactly = 0) { dot.display.isVisibleByDefault = false }
            for ((x, z) in listOf(58 to 42, 59 to 42, 59 to 43)) {
                aim(x, z)
                chalk.tick()
            }
            paints.size shouldBe 1
            aim(59, 45)
            pulse()
            live().map { it.at.x * 8 to it.at.z * 8 } shouldBe listOf(
                56.5 to 42.5, 57.5 to 42.5, 58.5 to 42.5, 59.5 to 42.5,
                59.5 to 43.5, 59.5 to 44.5, 59.5 to 45.5,
            )
            aim(61, 45)
            repeat(10) { chalk.tick() }
            paints.size shouldBe 7
            aim(62, 45)
            pulse()
            paints.size shouldBe 8
            val reads = street.traces
            chalk.leave(artist.uniqueId)
            repeat(60) { chalk.tick() }
            street.traces shouldBe reads
            live().size shouldBe 8
        }
    }

    "one dropped use packet still joins the line, a longer gap or invisibility starts fresh" {
        chalkTest {
            aim(56)
            pulse()
            aim(58)
            repeat(7) { chalk.tick() }
            aim(60)
            pulse()
            paints.size shouldBe 5
            aim(61)
            repeat(8) { chalk.tick() }
            aim(63)
            pulse()
            paints.size shouldBe 6
            aim(64)
            chalk.tick()
            artist.isInvisible = true
            pulse()
            artist.isInvisible = false
            aim(66)
            pulse()
            paints.size shouldBe 7
        }
    }

    "a failed draw for one player does not stop another player or a later retry" {
        chalkTest {
            val friend = player("Friend")
            var broken = true
            every { renderer.spawnBlock(any(), any()) } answers {
                if (broken && firstArg<Location>().blockX == 7) throw IllegalStateException("missing block state")
                ChalkStamp(firstArg<Location>(), secondArg<BlockData>().material).also(paints::add).display
            }
            aim(58)
            aim(64, player = friend)
            repeat(3) {
                chalk.stroke(artist, DyeColor.RED, false)
                pulse(friend)
            }
            paints.single().at.blockX shouldBe 8
            broken = false
            pulse()
            paints.last().at.blockX shouldBe 7
        }
    }

    "a slot swap, changed item and missing chunk interrupt the hand without erasing the pavement" {
        chalkTest {
            aim(55)
            pulse()
            aim(56)
            chalk.tick()
            artist.inventory.setItem(1, originChalk(DyeColor.RED))
            artist.inventory.heldItemSlot = 1
            chalk.tick()
            aim(58)
            pulse()
            paints.size shouldBe 2
            aim(59)
            chalk.tick()
            artist.inventory.setItemInMainHand(ItemStack(Material.PAPER))
            chalk.tick()
            artist.inventory.setItemInMainHand(originChalk(DyeColor.RED))
            aim(61)
            pulse()
            paints.size shouldBe 3
            val reads = street.traces
            sent = false
            aim(62)
            pulse()
            street.traces shouldBe reads
            sent = true
            aim(64)
            pulse()
            paints.size shouldBe 4
            street.getBlockAt(7, 69, 5).type shouldBe Material.STONE
        }
    }

    "recolor reuses a public mark and the eraser removes only its author's strokes" {
        chalkTest {
            aim(59)
            pulse()
            chalk.leave(artist.uniqueId)
            repeat(23_980) { chalk.tick() }
            for (color in DyeColor.entries) {
                artist.inventory.setItemInMainHand(originChalk(color))
                pulse()
                live().single().type.name shouldBe "${color.name}_CONCRETE_POWDER"
            }
            artist.inventory.setItemInMainHand(originChalk(DyeColor.LIGHT_BLUE))
            pulse()
            repeat(45) { chalk.tick() }
            live().size shouldBe 1
            paints.single().type shouldBe Material.LIGHT_BLUE_CONCRETE_POWDER
            val friend = player("Friend")
            aim(59, player = friend)
            pulse(friend)
            paints.single().type shouldBe Material.LIGHT_BLUE_CONCRETE_POWDER
            aim(60, player = friend)
            pulse(friend)
            artist.isSneaking = true
            aim(60)
            pulse()
            live().single().type shouldBe Material.RED_CONCRETE_POWDER
            friend.isSneaking = true
            aim(60, player = friend)
            pulse(friend)
            live().size shouldBe 0
        }
    }

    "a wall, a distant aim and a blocked interpolated pixel cannot paint through an obstacle" {
        chalkTest {
            street.getBlockAt(7, 69, 10).type = Material.STONE
            aim(59, 80)
            pulse()
            paints.size shouldBe 0
            street.getBlockAt(7, 70, 4).type = Material.STONE
            street.getBlockAt(7, 71, 4).type = Material.STONE
            aim(59)
            pulse()
            paints.size shouldBe 0
            street.getBlockAt(7, 70, 4).type = Material.AIR
            street.getBlockAt(7, 71, 4).type = Material.AIR
            pulse()
            aim(61)
            chalk.tick()
            street.getBlockAt(7, 70, 4).type = Material.STONE
            street.getBlockAt(7, 71, 4).type = Material.STONE
            pulse()
            paints.size shouldBe 1
        }
    }

    "marks follow the two real stair treads and visible snow layers, and retire on surface change" {
        chalkTest {
            street.getBlockAt(7, 70, 5).type = Material.STONE_STAIRS
            aim(57, y = 70.5)
            pulse()
            aim(62, y = 71.0)
            pulse()
            live().map { it.at.y } shouldBe listOf(70.5, 70.5, 70.5, 71.0, 71.0, 71.0)
            chalk.leave(artist.uniqueId)
            val drift = street.getBlockAt(7, 70, 5)
            fun layers(count: Int) = drift.setBlockData(mockk<Snow> {
                every { material } returns Material.SNOW
                every { layers } returns count
                every { clone() } answers { this@mockk }
            }, false)
            layers(1)
            aim(58, y = 70.125)
            pulse()
            repeat(42) { chalk.tick() }
            live().single().at.y shouldBe 70.125
            layers(5)
            chalk.leave(artist.uniqueId)
            aim(58, y = 70.625)
            pulse()
            repeat(42) { chalk.tick() }
            live().single().at.y shouldBe 70.625
        }
    }

    "each owner's oldest marks retire before a shared world budget can flood the scene" {
        chalkTest {
            val shared = mockk<PacketBlockDisplay>(relaxed = true)
            var count = 0
            var spawned = 0
            every { renderer.spawnBlock(any(), any()) } answers {
                count++
                spawned++
                shared
            }
            every { shared.remove() } answers { count-- }
            for ((row, painter) in listOf(artist, player("B"), player("C")).withIndex()) {
                for (z in 32 + row * 8 until 40 + row * 8) {
                    for (x in listOf(48, 56, 64, 72)) {
                        aim(x, z, player = painter)
                        pulse(painter)
                    }
                    chalk.leave(painter.uniqueId)
                }
                count shouldBe minOf(192 * (row + 1), 512)
            }
            spawned shouldBe 600
            chalk.close()
            count shouldBe 0
        }
    }

    "only exposed marks erode in real rain, while a roof and personal winter weather stay dry" {
        chalkTest {
            street.roofX = 7
            aim(63)
            pulse()
            aim(64)
            pulse()
            chalk.leave(artist.uniqueId)
            artist.setPlayerWeather(WeatherType.DOWNFALL)
            repeat(720) { chalk.tick() }
            live().map { it.pose.scale.x } shouldBe listOf(.125f, .125f)
            street.setStorm(true)
            repeat(240) { chalk.tick() }
            live().first().pose.scale.x shouldBe .125f
            (paints.last().pose.scale.x < .125f) shouldBe true
            repeat(500) { chalk.tick() }
            live().single().at.blockX shouldBe 7
            repeat(24_000) { chalk.tick() }
            live().size shouldBe 0
        }
    }
})
