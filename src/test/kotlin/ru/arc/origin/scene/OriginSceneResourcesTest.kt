package ru.arc.origin.scene

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkStatic
import io.mockk.verify
import net.citizensnpcs.api.ai.Navigator
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.trait.trait.Equipment as CitizensEquipment
import net.citizensnpcs.trait.LookClose
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.Lidded
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Cat
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Pose as BukkitPose
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock as mockitoMock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify as mockitoVerify
import org.mockito.kotlin.whenever
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.npc.NpcRouteRotation
import ru.arc.npc.normalizedNpcYaw
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays

class OriginSceneResourcesTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime

    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "stall movement opens only the authored gates and rejects an obstructed gate before any change" {
        val world = mockk<World>()
        every { world.isChunkLoaded(any(), any()) } returns true
        val first = mockk<Block>()
        val second = mockk<Block>()
        val gate = mockk<org.bukkit.block.data.type.Gate>(relaxed = true)
        every { gate.isOpen } returns false
        every { world.getBlockAt(any<Location>()) } answers {
            if (firstArg<Location>().blockZ == -142) first else second
        }
        every { first.blockData } returns gate
        every { first.setBlockData(any(), true) } just runs
        every { second.blockData } returns mockk<BlockData>()
        val one = OriginScenePoint(50.5, 70.0, -141.5)
        val two = OriginScenePoint(50.5, 70.0, -140.5)
        openOriginSceneStallGates(world, listOf(one, two)) shouldBe false
        verify(exactly = 0) { first.setBlockData(any(), any()) }
        openOriginSceneStallGates(world, listOf(one)) shouldBe true
        verify(exactly = 1) { gate.isOpen = true }
        verify(exactly = 1) { first.setBlockData(gate, true) }
        openOriginSceneStallGates(world, emptyList()) shouldBe true
        every { world.isChunkLoaded(any(), any()) } returns false
        openOriginSceneStallGates(world, listOf(one)) shouldBe false
    }

    "empty hand is captured once, including null, and repeated equip restores it" {
        val npc = mockNpc(17)
        val equipment = mockitoMock<CitizensEquipment>()
        every { npc.getOrAddTrait(CitizensEquipment::class.java) } returns equipment
        whenever(equipment.get(CitizensEquipment.EquipmentSlot.HAND)).thenReturn(null)

        val resources = OriginSceneResources()
        resources.equip(npc, Material.IRON_SWORD)
        resources.equip(npc, Material.DIAMOND_SWORD)
        resources.cleanup() shouldBe emptyList()

        mockitoVerify(equipment, times(1)).get(CitizensEquipment.EquipmentSlot.HAND)
        mockitoVerify(equipment).set(CitizensEquipment.EquipmentSlot.HAND, null)
    }

    "normal hand state is restored exactly after cleanup" {
        val npc = mockNpc(18)
        val equipment = mockitoMock<CitizensEquipment>()
        val original = ItemStack(Material.STICK, 2)
        every { npc.getOrAddTrait(CitizensEquipment::class.java) } returns equipment
        whenever(equipment.get(CitizensEquipment.EquipmentSlot.HAND)).thenReturn(original)

        val resources = OriginSceneResources()
        resources.equip(npc, Material.IRON_SWORD)
        resources.cleanup() shouldBe emptyList()

        mockitoVerify(equipment).set(CitizensEquipment.EquipmentSlot.HAND, original)
    }

    "custom hand item is cloned before scene ownership" {
        val npc = mockNpc(22)
        val equipment = mockitoMock<CitizensEquipment>()
        val custom = ItemStack(Material.PAPER, 3)
        every { npc.getOrAddTrait(CitizensEquipment::class.java) } returns equipment
        whenever(equipment.get(CitizensEquipment.EquipmentSlot.HAND)).thenReturn(null)

        val resources = OriginSceneResources()
        resources.equip(npc, custom)
        custom.amount = 1

        val equipped = argumentCaptor<ItemStack>()
        mockitoVerify(equipment).set(eq(CitizensEquipment.EquipmentSlot.HAND), equipped.capture())
        equipped.firstValue.amount shouldBe 3
    }

    "face restores the original body yaw and pitch through a smooth rotation lease" {
        val npc = mockk<NPC>()
        val entity = mockitoMock<LivingEntity>()
        val world = mockk<World>(relaxed = true)
        val navigator = mockk<Navigator>()
        val lookClose = mockk<LookClose>()
        val original = Location(world, 12.0, 64.0, -4.0, -118.0f, 3.0f)
        val target = Location(world, 20.0, 64.0, -4.0)
        every { npc.id } returns 23
        every { npc.isSpawned } returns true
        every { npc.entity } returns entity
        every { npc.navigator } returns navigator
        every { navigator.isNavigating } returns false
        every { npc.hasTrait(LookClose::class.java) } returns true
        every { npc.getTraitNullable(LookClose::class.java) } returns lookClose
        every { lookClose.isEnabled } returns true
        every { lookClose.isRandomLook } returns false
        every { lookClose.lookClose(any()) } just runs
        whenever(entity.world).thenReturn(world)
        whenever(entity.location).thenReturn(original)
        whenever(entity.eyeLocation).thenReturn(Location(world, 12.0, 65.6, -4.0))
        whenever(entity.bodyYaw).thenReturn(37.0f)
        whenever(entity.pitch).thenReturn(11.0f)
        val rotations = SmoothRotationRecorder()

        val resources = OriginSceneResources(rotations.turn)
        resources.face(npc, target)
        resources.cleanup() shouldBe emptyList()

        rotations.turns.size shouldBe 2
        rotations.turns.last() shouldBe (37.0f to 11.0f)
        verify(exactly = 1) { lookClose.lookClose(false) }
        verify(exactly = 1) { lookClose.lookClose(true) }
        verify(exactly = 0) { npc.faceLocation(any()) }
        mockitoVerify(entity, times(0)).setRotation(any<Float>(), any<Float>())
    }

    "a partner moving below eye level is followed only until the next work target" {
        val actor = mockFacingNpc(352)
        val partner = mockFacingNpc(351)
        val body = partner.entity as LivingEntity
        val world = actor.entity.world
        whenever(body.world).thenReturn(world)
        var eyes = Location(world, 0.0, 64.6, 1.0)
        whenever(body.eyeLocation).thenAnswer { eyes.clone() }
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        val refresh = checkNotNull(resources.followEyes(actor, partner))
        rotations.turns.single() shouldBe (0f to 45f)
        refresh() shouldBe true
        rotations.turns.size shouldBe 1
        eyes = Location(world, 1.0, 65.6, 0.0)
        refresh() shouldBe true
        normalizedNpcYaw(rotations.turns.last().first) shouldBe -90f
        kotlin.math.abs(rotations.turns.last().second) shouldBe 0f
        resources.facePoint(actor, Location(world, -1.0, 65.6, 0.0))
        eyes.x = 2.0
        refresh() shouldBe false
        normalizedNpcYaw(rotations.turns.last().first) shouldBe 90f
        kotlin.math.abs(rotations.turns.last().second) shouldBe 0f
    }

    "tracking stops when a partner changes world or is replaced" {
        val actor = mockFacingNpc(350)
        val partner = mockFacingNpc(351)
        val body = partner.entity as LivingEntity
        val world = actor.entity.world
        whenever(body.world).thenReturn(world)
        whenever(body.eyeLocation).thenReturn(Location(world, 1.0, 65.6, 1.0))
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        val refresh = checkNotNull(resources.followEyes(actor, partner))
        whenever(body.world).thenReturn(mockk<World>())
        refresh() shouldBe false
        resources.followEyes(actor, partner) shouldBe null
        whenever(body.world).thenReturn(world)
        val next = checkNotNull(resources.followEyes(actor, partner))
        every { partner.entity } returns mockk<LivingEntity>()
        next() shouldBe false
        rotations.turns.size shouldBe 2
    }

    "a player turn cannot follow a departed player or take over another route" {
        val npc = mockFacingNpc(410)
        val world = npc.entity.world
        val player = mockitoMock<LivingEntity>()
        whenever(player.world).thenReturn(world)
        whenever(player.isValid).thenReturn(true)
        whenever(player.eyeLocation).thenReturn(Location(world, 1.0, 65.6, 1.0))
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        val first = checkNotNull(resources.followEyes(npc, player))
        rotations.turn(npc, 25f, 3f)
        first() shouldBe false
        val second = checkNotNull(resources.followEyes(npc, player))
        whenever(player.isValid).thenReturn(false)
        second() shouldBe false
        resources.followEyes(npc, player) shouldBe null
        rotations.turns.size shouldBe 3
    }

    "return and service handoff end the old turn without an independent restore or a random look" {
        val actor = mockFacingNpc(370)
        val idle = mockk<LookClose>(relaxed = true)
        every { actor.hasTrait(LookClose::class.java) } returns true
        every { actor.getTraitNullable(LookClose::class.java) } returns idle
        every { idle.isEnabled } returns true
        every { idle.isRandomLook } returns true
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        resources.captureFacing(actor)
        verify { idle.lookClose(false) }
        verify { idle.setRandomLook(false) }
        resources.facePoint(actor, Location(actor.entity.world, -1.0, 65.6, 0.0))
        resources.cleanupForReturn(restoreFacing = false) shouldBe emptyList()
        rotations.turns.size shouldBe 1
        verify(exactly = 0) { idle.lookClose(true) }
        verify(exactly = 0) { idle.setRandomLook(true) }
        resources.releaseIdleLook() shouldBe emptyList()
        resources.releaseIdleLook() shouldBe emptyList()
        verify(exactly = 1) { idle.lookClose(true) }
        verify(exactly = 1) { idle.setRandomLook(true) }
    }

    "an explicitly horizontal pose keeps its authored pitch and restores body yaw through the latest lease" {
        val npc = mockk<NPC>()
        val entity = mockitoMock<LivingEntity>()
        val world = mockk<World>(relaxed = true)
        val navigator = mockk<Navigator>()
        every { npc.id } returns 419
        every { npc.isSpawned } returns true
        every { npc.entity } returns entity
        every { npc.navigator } returns navigator
        every { navigator.isNavigating } returns false
        every { npc.hasTrait(LookClose::class.java) } returns false
        whenever(entity.world).thenReturn(world)
        whenever(entity.location).thenReturn(Location(world, 0.0, 70.0, 0.0, -122f, 0f))
        whenever(entity.bodyYaw).thenReturn(37f)
        whenever(entity.pitch).thenReturn(4f)
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        resources.faceHorizontal(npc, Location(world, 2.0, 74.0, 0.0))
        resources.faceHorizontal(npc, Location(world, 2.0, 74.0, 0.0), pitch = 6f)
        resources.cleanup() shouldBe emptyList()
        rotations.turns shouldContainExactly listOf(-90f to 0f, -90f to 6f, 37f to 4f)
        verify(exactly = 0) { npc.faceLocation(any()) }
        mockitoVerify(entity, times(0)).setRotation(any<Float>(), any<Float>())
    }

    "work point above feet but below eyes makes a seated guest look down smoothly" {
        val npc = mockk<NPC>()
        val entity = mockitoMock<LivingEntity>()
        val world = mockk<World>(relaxed = true)
        val navigator = mockk<Navigator>()
        every { npc.id } returns 419
        every { npc.isSpawned } returns true
        every { npc.entity } returns entity
        every { npc.navigator } returns navigator
        every { navigator.isNavigating } returns false
        every { npc.hasTrait(LookClose::class.java) } returns false
        whenever(entity.world).thenReturn(world)
        whenever(entity.location).thenReturn(Location(world, 0.0, 70.0, 0.0, 0f, 0f))
        whenever(entity.eyeLocation).thenReturn(Location(world, 0.0, 71.5, 0.0))
        whenever(entity.bodyYaw).thenReturn(12f)
        whenever(entity.pitch).thenReturn(3f)
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        resources.facePoint(npc, Location(world, 0.0, 71.0, 0.5))
        rotations.turns.first() shouldBe (0f to 45f)
        verify(exactly = 0) { npc.faceLocation(any()) }
        resources.cleanup() shouldBe emptyList()
        rotations.turns.last() shouldBe (12f to 3f)
        mockitoVerify(entity, times(0)).setRotation(any<Float>(), any<Float>())
    }

    "cleanup does not overwrite a newer rotation owner" {
        val npc = mockFacingNpc(420)
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        resources.faceHorizontal(npc, Location(npc.entity.world, 1.0, 64.0, 0.0))
        val routeOwner = rotations.turn(npc, 90f, 0f)

        resources.cleanup() shouldBe emptyList()

        routeOwner.isLatestOwner shouldBe true
        rotations.turns.size shouldBe 2
    }

    "cleanup does not restore rotation while navigation owns the actor" {
        val npc = mockFacingNpc(421, navigating = true)
        val rotations = SmoothRotationRecorder()
        val resources = OriginSceneResources(rotations.turn)
        resources.faceHorizontal(npc, Location(npc.entity.world, 1.0, 64.0, 0.0))

        resources.cleanup() shouldBe emptyList()

        rotations.turns.size shouldBe 1
    }

    "standalone scene facing is a no-op when the target equals the eyes" {
        val npc = mockFacingNpc(422)
        val eye = Location(npc.entity.world, 0.0, 65.6, 0.0)
        whenever((npc.entity as LivingEntity).eyeLocation).thenReturn(eye)
        val rotations = SmoothRotationRecorder()

        faceOriginScenePoint(npc, eye, rotations.turn) shouldBe null

        rotations.turns shouldBe emptyList()
    }

    "use item is cleared during cleanup" {
        val npc = mockk<NPC>()
        every { npc.id } returns 439
        val entity = mockitoMock<LivingEntity>()
        every { npc.entity } returns entity
        whenever(entity.hasActiveItem()).thenReturn(false)
        whenever(entity.isValid).thenReturn(true)

        val resources = OriginSceneResources()
        resources.useItem(npc)
        resources.cleanup() shouldBe emptyList()

        mockitoVerify(entity).startUsingItem(EquipmentSlot.HAND)
        mockitoVerify(entity).clearActiveItem()
    }

    "container opening failure remains owned and is retried by cleanup" {
        val location = mockk<Location>(relaxed = true)
        val block = mockk<Block>(relaxed = true)
        val liddedState = mockk<BlockState>(moreInterfaces = arrayOf(Lidded::class), relaxed = true)
        val lidded = liddedState as Lidded
        every { location.clone() } returns location
        every { location.block } returns block
        every { block.state } returns liddedState
        every { lidded.open() } throws IllegalStateException("opening failed")
        every { lidded.close() } just runs

        val resources = OriginSceneResources()
        shouldThrow<IllegalStateException> { resources.setContainer(location, open = true) }

        resources.cleanup() shouldBe emptyList()
        verify(exactly = 1) { lidded.close() }
    }

    "non-lidded container is rejected instead of silently skipped" {
        val location = mockk<Location>(relaxed = true)
        val block = mockk<Block>(relaxed = true)
        every { location.block } returns block
        every { block.state } returns mockk<BlockState>()

        shouldThrow<IllegalArgumentException> {
            OriginSceneResources().setContainer(location, open = true)
        }
    }

    "display removal is idempotent" {
        val display = mockDisplay()
        val world = mockk<World>(relaxed = true)
        val renderer = mockRenderer(display)
        val resources = OriginSceneResources(createDisplays = { renderer })
        withBukkitBlockData {
            resources.updateDisplay("hammer", world, resolvedProp(), displayStep()) shouldBe true
            resources.displayCount shouldBe 1

            resources.removeDisplay("hammer") shouldBe true
            resources.removeDisplay("hammer") shouldBe false
        }

        verify(exactly = 1) { display.remove() }
        verify(exactly = 0) { renderer.close(); renderer.closeAsync() }
    }

    "invalid non-block material does not spawn or become owned" {
        val display = mockDisplay()
        val world = mockk<World>(relaxed = true)
        val renderer = mockRenderer(display)
        val resources = OriginSceneResources(createDisplays = { renderer })

        shouldThrow<IllegalArgumentException> {
            resources.updateDisplay("invalid", world, resolvedProp(), displayStep("DIAMOND"))
        }

        resources.displayCount shouldBe 0
        verify(exactly = 0) {
            renderer.spawnBlock(any(), any())
        }
    }

    "failed cleanup removes healthy resources and retries failed ones" {
        val npc = mockNpc(19)
        val equipment = mockitoMock<CitizensEquipment>()
        every { npc.getOrAddTrait(CitizensEquipment::class.java) } returns equipment
        whenever(equipment.get(CitizensEquipment.EquipmentSlot.HAND)).thenReturn(null)
        var setCalls = 0
        doAnswer {
            setCalls++
            if (setCalls == 2) throw IllegalStateException("restore failed")
            null
        }.whenever(equipment).set(eq(CitizensEquipment.EquipmentSlot.HAND), anyOrNull())

        val display = mockDisplay()
        val world = mockk<World>(relaxed = true)
        val renderer = mockRenderer(display)
        val resources = OriginSceneResources(createDisplays = { renderer })
        resources.equip(npc, Material.IRON_SWORD)
        withBukkitBlockData {
            resources.updateDisplay("hammer", world, resolvedProp(), displayStep()) shouldBe true
        }

        val firstFailures = resources.cleanup()
        firstFailures.map { it.resource to it.id } shouldContainExactly listOf("hand" to "19")
        resources.displayCount shouldBe 0
        verify(exactly = 1) { display.remove() }

        resources.cleanup() shouldBe emptyList()
        mockitoVerify(equipment, times(3)).set(eq(CitizensEquipment.EquipmentSlot.HAND), anyOrNull())
    }

    "display mutation failure is owned and cleaned up" {
        val display = mockDisplay()
        val world = mockk<World>(relaxed = true)
        val renderer = mockRenderer(display)
        every { display.block = any() } throws IllegalStateException("display mutation failed")

        val resources = OriginSceneResources(createDisplays = { renderer })
        withBukkitBlockData {
            shouldThrow<IllegalStateException> {
                resources.updateDisplay("broken", world, resolvedProp(), displayStep())
            }
        }
        resources.displayCount shouldBe 1

        resources.cleanup() shouldBe emptyList()
        verify(exactly = 1) { display.remove() }
        resources.displayCount shouldBe 0
    }

    "item displays stay within the budget and cleanup removes every owned item" {
        val spawned = mutableListOf<PacketItemDisplay>()
        val world = mockk<World>(relaxed = true)
        val renderer = mockk<PaperPacketDisplays>(relaxed = true) {
            every { spawnItem(any(), any()) } answers {
                val display = mockk<PacketItemDisplay>(relaxed = true) {
                    every { isValid } returns true
                    every { teleport(any<Location>()) } just runs
                }
                spawned += display
                display
            }
        }
        val resources = OriginSceneResources(createDisplays = { renderer })
        val location = Location(world, 12.0, 64.0, -4.0)

        repeat(4) { index ->
            resources.item("item-$index", location, ItemStack(Material.PAPER), 0.5f, 0.1f)
        }
        resources.displayCount shouldBe 4
        shouldThrow<IllegalStateException> {
            resources.item("item-over-budget", location, ItemStack(Material.PAPER), 0.5f, 0.1f)
        }

        resources.cleanup() shouldBe emptyList()
        resources.displayCount shouldBe 0
        spawned.forEach { verify(exactly = 1) { it.remove() } }
    }

    "ItemsAdder scene display restaging reuses the same entity key and removal owns it" {
        val display = mockk<PacketItemDisplay>(relaxed = true) {
            every { isValid } returns true
            every { teleport(any<Location>()) } just runs
        }
        var spawnCount = 0
        val world = mockk<World>(relaxed = true)
        val renderer = mockk<PaperPacketDisplays>(relaxed = true) {
            every { spawnItem(any(), any()) } answers {
                spawnCount++
                display
            }
        }
        val resources = OriginSceneResources(createDisplays = { renderer })
        val stack = ItemStack(Material.PAPER)
        val scale = OriginSceneVector(1.0, 1.0, 1.0)

        resources.updateItemDisplay(
            "wheelbarrow",
            Location(world, 12.0, 64.0, -4.0, 180f, 0f),
            stack,
            OriginSceneItemDisplayContext.GROUND,
            scale,
            4,
        ) shouldBe true
        resources.updateItemDisplay(
            "wheelbarrow",
            Location(world, 18.0, 70.078125, 69.5, 90f, 0f),
            stack,
            OriginSceneItemDisplayContext.GROUND,
            scale,
            4,
        ) shouldBe false

        spawnCount shouldBe 1
        resources.displayCount shouldBe 1
        verify(exactly = 2) { display.itemStack = any() }
        verify(exactly = 2) { display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.GROUND }
        resources.removeDisplay("wheelbarrow") shouldBe true
        resources.removeDisplay("wheelbarrow") shouldBe false
        resources.cleanup() shouldBe emptyList()
        verify(exactly = 1) { display.remove() }
    }

    "item display setup failure remains owned for cleanup" {
        val display = mockk<PacketItemDisplay>(relaxed = true) {
            every { isValid } returns true
            every { teleport(any<Location>()) } just runs
            every { itemStack = any() } throws IllegalStateException("item setup failed")
        }
        val world = mockk<World>(relaxed = true)
        val renderer = mockk<PaperPacketDisplays>(relaxed = true) {
            every { spawnItem(any(), any()) } answers {
                display
            }
        }
        val resources = OriginSceneResources(createDisplays = { renderer })

        shouldThrow<IllegalStateException> {
            resources.updateItemDisplay(
                "broken-cart",
                Location(world, 0.0, 64.0, 0.0),
                ItemStack(Material.PAPER),
                OriginSceneItemDisplayContext.GROUND,
                OriginSceneVector(1.0, 1.0, 1.0),
                4,
            )
        }

        resources.displayCount shouldBe 1
        resources.cleanup() shouldBe emptyList()
        resources.displayCount shouldBe 0
        verify(exactly = 1) { display.remove() }
    }

    "failed packet display movement remains owned for cleanup" {
        val display = mockDisplay()
        every { display.teleport(any<Location>()) } throws IllegalStateException("movement failed")
        val world = mockk<World>(relaxed = true)
        val renderer = mockRenderer(display)
        val resources = OriginSceneResources(createDisplays = { renderer })

        withBukkitBlockData {
            shouldThrow<IllegalStateException> {
                resources.updateDisplay("teleport-failed", world, resolvedProp(), displayStep())
            }
        }
        resources.displayCount shouldBe 1
        resources.cleanup() shouldBe emptyList()
        verify(exactly = 1) { display.remove() }
    }

    "animal pose changes clear for movement and restore the original state" {
        val npc = mockNpc(20)
        val cat = mockitoMock<Cat>()
        every { npc.entity } returns cat
        whenever(cat.pose).thenReturn(BukkitPose.STANDING)
        whenever(cat.hasFixedPose()).thenReturn(false)
        whenever(cat.isLyingDown).thenReturn(true)
        whenever(cat.isHeadUp).thenReturn(false)

        val resources = OriginSceneResources()
        resources.setPose(npc, OriginScenePose.CAT_LIE)
        mockitoVerify(cat).setLyingDown(true)
        resources.clearMovementPose(npc)
        mockitoVerify(cat, times(2)).setLyingDown(false)

        resources.cleanup() shouldBe emptyList()
        mockitoVerify(cat, times(3)).setPose(BukkitPose.STANDING, false)
        mockitoVerify(cat, times(2)).setLyingDown(true)
    }

    "cat sit and lie poses are mutually exclusive and restore the original state" {
        val npc = mockNpc(21)
        val cat = mockitoMock<Cat>()
        var sitting = false
        every { npc.entity } returns cat
        whenever(cat.pose).thenReturn(BukkitPose.STANDING)
        whenever(cat.hasFixedPose()).thenReturn(false)
        whenever(cat.isSitting).thenReturn(false)
        whenever(cat.isLyingDown).thenReturn(false)
        whenever(cat.isHeadUp).thenReturn(false)
        doAnswer {
            sitting = it.getArgument<Boolean>(0)
            null
        }.whenever(cat).setSitting(any())

        val resources = OriginSceneResources()
        resources.setPose(npc, OriginScenePose.SIT)
        resources.setPose(npc, OriginScenePose.CAT_LIE)
        sitting shouldBe false
        resources.cleanup() shouldBe emptyList()
        sitting shouldBe false
    }
})

private class SmoothRotationRecorder {
    val turns = mutableListOf<Pair<Float, Float>>()
    private var latest: NpcRouteRotation? = null
    val turn: (NPC, Float, Float) -> NpcRouteRotation = { _, yaw, pitch ->
        turns += yaw to pitch
        mockk<NpcRouteRotation>(relaxed = true).also { lease ->
            every { lease.isLatestOwner } answers { latest === lease }
            latest = lease
        }
    }
}

private fun mockFacingNpc(id: Int, navigating: Boolean = false): NPC {
    val entity = mockitoMock<LivingEntity>()
    val world = mockk<World>(relaxed = true)
    val navigator = mockk<Navigator>()
    val location = Location(world, 0.0, 64.0, 0.0, 0f, 0f)
    every { navigator.isNavigating } returns navigating
    val npc = mockk<NPC>()
    every { npc.id } returns id
    every { npc.isSpawned } returns true
    every { npc.entity } returns entity
    every { npc.navigator } returns navigator
    every { npc.hasTrait(LookClose::class.java) } returns false
    whenever(entity.world).thenReturn(world)
    whenever(entity.location).thenReturn(location)
    whenever(entity.eyeLocation).thenReturn(Location(world, 0.0, 65.6, 0.0))
    whenever(entity.bodyYaw).thenReturn(0f)
    whenever(entity.pitch).thenReturn(0f)
    return npc
}

private fun mockNpc(id: Int): NPC = mockk {
    every { this@mockk.id } returns id
}

private fun mockDisplay(): PacketBlockDisplay = mockk(relaxed = true) {
    every { isValid } returns true
    every { teleport(any<Location>()) } just runs
}

private fun mockRenderer(display: PacketBlockDisplay): PaperPacketDisplays = mockk(relaxed = true) {
    every { spawnBlock(any(), any()) } returns display
}

private fun resolvedProp() = OriginSceneResolvedProp(
    x = 12.0,
    y = 64.0,
    z = -4.0,
    translationX = -0.25f,
    translationY = 0f,
    translationZ = -0.15f,
)

private fun displayStep(material: String = "IRON_BLOCK") = OriginSceneStep.BlockDisplay(
    key = "hammer",
    surface = null,
    anchor = "forge",
    material = material,
    origin = OriginScenePropOrigin.BOTTOM_CENTER,
    offset = OriginSceneVector.ZERO,
    scale = OriginSceneVector(0.5, 0.5, 0.5),
    rotationYDegrees = 90f,
    interpolationTicks = 4,
)

private fun <T> withBukkitBlockData(block: () -> T): T {
    val blockData = mockk<BlockData>()
    mockkStatic(Bukkit::class)
    return try {
        every { Bukkit.createBlockData(Material.IRON_BLOCK) } returns blockData
        block()
    } finally {
        unmockkStatic(Bukkit::class)
    }
}
