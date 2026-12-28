package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Warning
import org.bukkit.World
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.function.Predicate

class OriginBranContactTest {
    @Test
    fun `the real trainer click blocks ambient hits until the player's challenge has gone`() {
        MockBukkitTestRuntime.open().use { paper ->
            paper.loadSimplePlugin(ControlledArcOriginPlugin::class.java)
            // Simple plugin descriptors lack the authors used in the legacy cooldown listener warning.
            paper.server.warningState = Warning.WarningState.OFF
            paper.createSimplePlugin("Citizens")
            val player = paper.addPlayer("BranGuest")
            player.inventory.setItemInMainHand(ItemStack.of(Material.IRON_SWORD))
            val world = mockk<World>()
            every { world.name } returns player.world.name
            val point = OriginTrainingDummyPoint(71.63546, 70.0, 72.61048, 129f, -4f)
            val settings = OriginTrainingDummyConfig(player.world.name, 364, 355, point, .9, 1024.0, 15000L, 8, 360L,
                72000000L, 20, 60)
            val dummy = mockk<ArmorStand>(relaxed = true)
            every { dummy.location } answers { point.inWorld(world) }
            every { dummy.world } returns world
            every { dummy.isValid } returns true
            val target = mockk<NPC>()
            every { target.uniqueId } returns UUID.fromString("3db12f72-6862-4838-832a-40aea1685dfe")
            every { target.entity } returns dummy
            every { target.isSpawned } returns true
            val actor = mockk<NPC>()
            val body = mockk<Player>(relaxed = true)
            every { body.world } returns world
            every { actor.id } returns Artisan.BRAN.id
            every { actor.uniqueId } returns Artisan.BRAN.uuid
            every { actor.entity } returns body
            every { actor.isSpawned } returns true
            val registry = mockk<NPCRegistry>()
            every { registry.getById(364) } returns target
            every { registry.getById(355) } returns actor
            val anchor = point.inWorld(world).add(.0, 1.1, .0)
            val strike = anchor.clone().add(-.16, .12, -.05)
            var watching = false
            every { world.getNearbyPlayers(any<Location>(), any<Double>(), any<Predicate<in Player>>()) } answers {
                if (watching && thirdArg<Predicate<in Player>>().test(player)) listOf(player) else emptyList()
            }
            Tasks.install(TestTaskScheduler())
            mockkObject(OriginTrainingDummyConfig.Companion)
            mockkStatic(CitizensAPI::class)
            try {
                every { CitizensAPI.hasImplementation() } returns true
                every { CitizensAPI.getNPCRegistry() } returns registry
                every { OriginTrainingDummyConfig.load(false) } returns settings
                OriginTrainingDummyModule.init()
                fun open() = OriginTrainingDummyModule.practiceOpen(anchor, 2.0)
                assertTrue(open())
                assertTrue(OriginTrainingDummyModule.practiceContact(actor, strike))
                watching = true
                assertFalse(open())
                watching = false
                val click = NPCRightClickEvent(actor, player)
                paper.callEvent(click)
                assertTrue(click.isCancelled)
                assertFalse(open())
                assertFalse(OriginTrainingDummyModule.practiceContact(actor, strike))
                OriginTrainingDummyModule.onQuit(mockk<PlayerQuitEvent> { every { this@mockk.player } returns player })
                assertTrue(open())
                every { CitizensAPI.hasImplementation() } returns false
                assertFalse(open())
                every { CitizensAPI.hasImplementation() } returns true
                every { target.uniqueId } returns UUID.randomUUID()
                assertFalse(open())
                assertFalse(OriginTrainingDummyModule.practiceContact(actor, strike))
                verify(exactly = 1) { dummy.playHurtAnimation(0f) }
                verify(exactly = 0) {
                    dummy.damage(any<Double>(), any<Entity>())
                    dummy.health = any()
                    body.attack(any())
                }
            } finally {
                OriginTrainingDummyModule.shutdown()
                unmockkStatic(CitizensAPI::class)
                unmockkObject(OriginTrainingDummyConfig.Companion)
                Tasks.reset()
            }
        }
    }
}
