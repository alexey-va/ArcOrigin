package ru.arc.origin.scene

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.citizensnpcs.api.npc.NPC
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.ArmorStand
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.npc.NpcRouteCell
import ru.arc.npc.NpcRouteFootprint
import ru.arc.npc.isNpcRouteSegmentClear
import ru.arc.npc.resolveSurfaceY
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.util.UUID

class OriginSavvaSeatTest : StringSpec({
    "Savva rests on a single stump, leaves the player's cart clear and stands before the next route" {
        MockBukkitTestRuntime.open().use { paper ->
            val plan = OriginScenePlan.load(Files.createTempDirectory("savva-seat"))
            val forge = plan.scene("forge")
            val world = paper.addSimpleWorld(plan.world)
            val home = forge.actors.getValue(351).home.inWorld(world)
            val clear = forge.anchors.getValue("savva-clear").inWorld(world)
            val cart = forge.anchors.getValue("job-haul-cart").inWorld(world)
            listOf(home.x, home.y, home.z) shouldBe listOf(61.5, 69.0, 63.5)
            (kotlin.math.abs(clear.z - cart.z) > .675 + .30) shouldBe true
            for (p in listOf(home, clear)) {
                world.getChunkAt(p.blockX shr 4, p.blockZ shr 4)
                p.block.getRelative(0, -1, 0).type = Material.DIRT
            }
            val rider = paper.addPlayer("Savva")
            val old = Location(world, 69.5, 70.0, 63.5)
            rider.teleport(old) shouldBe true
            var actorUuid = UUID.randomUUID()
            val actor = mockk<NPC> {
                every { uniqueId } answers { actorUuid }
                every { isSpawned } returns true
                every { entity } returns rider
            }
            val renderer = mockk<PaperPacketDisplays>()
            every { renderer.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true) { every { isValid } returns true }
            }
            val seat = OriginSavvaSeat(plan, OriginSceneResources(createDisplays = { renderer }))
            fun tick(idle: Boolean = true) = seat.reconcile(world, { actor }) { _, _ -> idle }
            tick() // Wrong UUID, even though the numeric ID matched.
            rider.location shouldBe old
            actorUuid = UUID.fromString("219b2763-4beb-4999-bef0-76f1a229b918")
            tick(idle = false)
            rider.location shouldBe old
            tick()
            val carrier = rider.vehicle as ArmorStand
            carrier.isMarker shouldBe true
            carrier.isPersistent shouldBe false
            tick()
            seat.stand(setOf(350))
            rider.vehicle shouldBe carrier
            verify(exactly = 1) { renderer.spawnBlock(any(), any()) }
            seat.stand(setOf(351)) { actor }
            carrier.isValid shouldBe false
            rider.vehicle shouldBe null
            rider.location shouldBe clear
            tick(idle = false)
            rider.location shouldBe clear
            tick()
            seat.stand(setOf(351))
            rider.vehicle shouldBe null
            rider.location shouldBe home
            tick()
            val last = checkNotNull(rider.vehicle)
            seat.close()
            seat.close()
            last.isValid shouldBe false
            rider.vehicle shouldBe null
        }
    }

    "the measured path around the two gates climbs and descends the half slabs to Savva's supply" {
        MockBukkitTestRuntime.open().use {
            val scene = OriginScenePlan.load(Files.createTempDirectory("savva-route")).scene("forge")
            val haul = scene.routeProfiles.getValue("ore-haul")
            val cycle = scene.cycles.single { it.id == "ore-inspection" }
            val home = scene.actors.getValue(351).home
            selectOriginSceneHomeProfile(scene.routeProfiles, cycle, 351, Location(null, home.x, home.y, home.z)) shouldBe haul
            (64..67).forEach { x -> (63..64).forEach { z -> haul.allows(NpcRouteCell(x, z)) shouldBe false } }
            fun block(material: Material, low: Double = 0.0, high: Double = 1.0) = mockk<Block> {
                every { type } returns material
                every { isPassable } returns (high == 0.0)
                every { isLiquid } returns false
                every { collisionShape } returns mockk {
                    every { boundingBoxes } returns if (high == 0.0) emptyList() else
                        listOf(BoundingBox(0.0, low, 0.0, 1.0, high, 1.0))
                }
            }
            val air = block(Material.AIR, high = 0.0)
            val dirt = block(Material.DIRT)
            val snow = block(Material.SNOW, high = 0.0)
            val slab = block(Material.STONE_BRICK_SLAB, high = .5)
            val cobble = block(Material.COBBLESTONE)
            val oak = block(Material.OAK_SLAB, low = .5)
            val rug = block(Material.BROWN_CARPET, high = 1.0 / 16)
            val world = mockk<World> {
                every { getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
                    val x = firstArg<Int>(); val y = secondArg<Int>(); val z = thirdArg<Int>()
                    when {
                        y == 68 && x < 68 && z >= 63 -> dirt
                        y == 69 && x in 66..67 && z == 65 -> snow
                        y == 69 && x == 68 && z in 64..65 -> slab
                        y == 69 && x == 68 && z in 62..63 -> cobble
                        y == 69 && x in 66..67 && z == 62 -> oak
                        y == 70 && x == 67 && z == 62 -> rug
                        else -> air
                    }
                }
            }
            val route = listOf(61 to 63, 61 to 64) + (61..68).map { x -> x to 65 } +
                listOf(68 to 64, 68 to 63, 68 to 62, 67 to 62, 66 to 62)
            val points = route.map { (x, z) ->
                Vector(x + .5, requireNotNull(resolveSurfaceY(world, haul, NpcRouteCell(x, z))), z + .5)
            }
            val body = NpcRouteFootprint(.3, .3, .0, 1.8)
            points.map { it.y }.distinct() shouldBe listOf(69.0, 69.5, 70.0)
            points.zipWithNext().forEach { (a, b) ->
                isNpcRouteSegmentClear(world, haul, a, b, body) shouldBe true
                isNpcRouteSegmentClear(world, haul, b, a, body) shouldBe true
            }
        }
    }
})
