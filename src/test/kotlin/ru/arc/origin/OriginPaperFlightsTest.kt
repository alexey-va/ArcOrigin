package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MainHand
import org.bukkit.util.BoundingBox
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.bukkit.util.VoxelShape
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.random.Random

private class PaperStreet {
    val world = mockk<World>(relaxUnitFun = true)
    val displays = mockk<PaperPacketDisplays>(relaxed = true)
    val models = mutableListOf<PacketItemDisplay>()
    val visual = ItemStack(Material.FEATHER)
    val letter = ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text("Private")) } }
    val catches = mutableListOf<Pair<UUID, ItemStack>>()
    var room = false
    var sightBlocked = false
    var sent = true
    var reads = 0
    var frames = 0
    var where = Location(world, 8.0, 71.0, 9.0)
    var eye = Location(world, 8.0, 71.62, 12.0)
    val launchEye = Location(world, 8.5, 71.62, 8.0)
    val owner = player { launchEye.clone() }
    val passer = player { eye.clone() }

    private fun player(view: () -> Location): Player {
        val player = mockk<Player>()
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.world } returns world
        every { player.location } answers { view().subtract(.0, 1.62, .0) }
        every { player.eyeLocation } answers { view() }
        every { player.mainHand } returns MainHand.RIGHT
        every { player.height } returns 1.8
        every { player.bodyYaw } returns 0f
        every { player.isSneaking } returns false
        every { player.isChunkSent(any<Long>()) } answers { sent }
        return player
    }

    init {
        every { world.uid } returns UUID.randomUUID()
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers {
            firstArg<Int>() == 0 && secondArg<Int>() == 0
        }
        every { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) } answers {
            if (sightBlocked) RayTraceResult(Vector(.0, .0, .0)) else null
        }
        val air = mockk<Block>()
        every { air.type } returns Material.AIR
        val cube = mockk<VoxelShape>()
        every { cube.boundingBoxes } returns listOf(BoundingBox(.0, .0, .0, 1.0, 1.0, 1.0))
        val paving = mockk<Block>()
        every { paving.type } returns Material.STONE
        every { paving.isLiquid } returns false
        every { paving.collisionShape } returns cube
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            check(firstArg<Int>() in 0..15 && thirdArg<Int>() in 0..15)
            reads++
            if (secondArg<Int>() < 70) paving else air
        }
        every { displays.spawnItem(any(), any()) } answers {
            secondArg<ItemStack>() shouldBe visual
            where = firstArg()
            val display = mockk<PacketItemDisplay>(relaxed = true)
            every { display.teleport(any()) } answers {
                where = firstArg()
                frames++
                Unit
            }
            models += display
            display
        }
    }

    fun aim(distance: Double) {
        eye = where.clone().subtract(.0, .0, distance)
    }

    fun fort(z: Double) = checkNotNull(SnowFort.shape(owner.uniqueId,
        JobPoint(8.5, 70.0, z), 1.05, Vector(0, 0, 1)) { foot, _ -> foot })

    fun planes() = OriginPaperFlights(world, displays, visual) { player, stack ->
        if (room) catches += player.uniqueId to stack else stack.amount = 0
        room
    }
}

class OriginPaperFlightsTest : StringSpec({
    "the public display never carries a letter, a passer can catch once even after a full-bag refusal" {
        MockBukkitTestRuntime.open().use {
            with(PaperStreet()) {
                planes().use { planes ->
                    planes.catchPlane(passer) shouldBe false
                    verify(exactly = 0) { passer.eyeLocation }
                    sent = false
                    planes.launch(owner, letter) shouldBe false
                    reads shouldBe 0
                    sent = true
                    sightBlocked = true
                    planes.launch(owner, letter) shouldBe false
                    sightBlocked = false
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    repeat(5) { planes.tick() }
                    val display = models.single()
                    verify(exactly = 5) { display.teleport(any()) }
                    verify { display.pauseWhenNotObserved = false }
                    verify { display.teleportDuration = 1 }
                    aim(4.1)
                    planes.catchPlane(passer) shouldBe false
                    aim(2.0)
                    sightBlocked = true
                    planes.catchPlane(passer) shouldBe false
                    sightBlocked = false
                    planes.catchPlane(passer) shouldBe false
                    planes.active shouldBe true
                    room = true
                    planes.catchPlane(passer) shouldBe true
                    planes.catchPlane(owner) shouldBe false
                    planes.active shouldBe false
                    catches.single() shouldBe (passer.uniqueId to letter)
                    verify(exactly = 1) { display.remove() }
                }
            }
        }
    }

    "an unloaded boundary makes the plane drop nearby, it stays collectible without further block reads" {
        MockBukkitTestRuntime.open().use {
            with(PaperStreet()) {
                planes().use { planes ->
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    repeat(90) { planes.tick() }
                    check(where.z < 16.0 && where.y in 70.0..70.2)
                    val occupied = BoundingBox.of(where.toVector(), .5, .5, .5)
                    planes.intersects(occupied) shouldBe true
                    val stopped = reads
                    repeat(200) { planes.tick() }
                    reads shouldBe stopped
                    eye = where.clone().add(.0, 1.62, .0).apply { pitch = 90f }
                    room = true
                    planes.catchPlane(passer) shouldBe true
                    planes.intersects(occupied) shouldBe false
                    catches.size shouldBe 1
                }
            }
        }
    }

    "one player cannot evict other planes by throwing, leaving clears only the thrower's items" {
        MockBukkitTestRuntime.open().use {
            with(PaperStreet()) {
                val planes = planes()
                repeat(3) { planes.launch(owner, letter) shouldBe true }
                planes.launch(owner, letter) shouldBe false
                planes.launch(passer, letter) shouldBe true
                planes.leave(owner.uniqueId)
                planes.active shouldBe true
                models.take(3).forEach { display -> verify(exactly = 1) { display.remove() } }
                val last = models.last()
                verify(exactly = 0) { last.remove() }
                planes.close()
                planes.active shouldBe false
                planes.launch(owner, letter) shouldBe false
                verify(exactly = 1) { last.remove() }
            }
        }
    }

    "an intact snow wall stops both a plane and a catch, a centred opening admits them" {
        MockBukkitTestRuntime.open().use {
            with(PaperStreet()) {
                planes().use { planes ->
                    val fort = fort(10.5)
                    planes.walls = listOf(fort)
                    launchEye.pitch = 5f
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    repeat(10) { planes.tick() }
                    check(where.z < fort.bounds.minZ)
                    planes.leave(owner.uniqueId)
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    repeat(2) { planes.tick() }
                    eye = where.clone().add(.0, .0, 3.0).apply { yaw = 180f }
                    room = true
                    planes.catchPlane(passer) shouldBe false
                    val middle = fort.columns + fort.columns / 2
                    fort.breakAt(middle)
                    planes.catchPlane(passer) shouldBe true
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    repeat(8) { planes.tick() }
                    check(where.z > fort.bounds.maxZ)
                }
            }
        }
    }

    "the plane drops again if the virtual parapet under it disappears" {
        MockBukkitTestRuntime.open().use {
            with(PaperStreet()) {
                planes().use { planes ->
                    planes.walls = listOf(fort(8.5))
                    launchEye.y = 74.4
                    launchEye.z = 8.5
                    launchEye.pitch = 90f
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    repeat(60) { planes.tick() }
                    check(where.y > 72.0)
                    planes.walls = emptyList()
                    repeat(60) { planes.tick() }
                    check(where.y in 70.0..70.1)
                    planes.active shouldBe true
                }
            }
        }
    }

    "the first 899 stationary ticks retain the item, the 900th retires its single display" {
        MockBukkitTestRuntime.open().use {
            with(PaperStreet()) {
                planes().use { planes ->
                    planes.launch(owner, letter, Random(6)) shouldBe true
                    var steps = 0
                    do {
                        val before = frames
                        planes.tick()
                        check(++steps < 90)
                    } while (frames != before)
                    repeat(898) { planes.tick() }
                    planes.active shouldBe true
                    planes.tick()
                    planes.active shouldBe false
                    val display = models.single()
                    verify(exactly = 1) { display.remove() }
                }
            }
        }
    }
})
