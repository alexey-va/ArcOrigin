package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.player.PlayerInputEvent
import ru.arc.config.Config
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class FairInputTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "the Spawn allow-list can park four acts without losing the legacy or empty selection" {
        val config = mockk<Config>()
        every { config.stringListOrNull("fair.acts") } returns listOf("catapult", "tavern")
        fairSelection(config) shouldBe setOf("catapult", "tavern")
        every { config.stringListOrNull("fair.acts") } returns null
        fairSelection(config) shouldBe setOf("goose", "log", "catapult", "tavern", "goblin", "privy")
        every { config.stringListOrNull("fair.acts") } returns emptyList()
        fairSelection(config) shouldBe emptySet()
        every { config.stringListOrNull("fair.acts") } returns listOf("mispelled")
        shouldThrow<IllegalArgumentException> { fairSelection(config) }
    }

    "the launcher points at its hay and malformed placements never reach a display" {
        val world = paper.addSimpleWorld("square")
        val launcher = fairLocation("21.5,67,24.5,90", world)
        val hay = fairLocation("8.5,67,24.5,90", world)
        (launcher.clone().add(launcher.direction.multiply(13.0)).distance(hay) < 1e-8) shouldBe true
        FairCatapultModel.checkPath(launcher, hay)
        val large = fairLocation("-14.65,68,78.35,-164.64311", world)
        FairCatapultModel.checkPath(large, fairLocation("10.85,67,-14.5,-164.64311", world))
        for (range in listOf(-80.0, 0.0, 9.0, 101.0)) {
            shouldThrow<IllegalArgumentException> {
                FairCatapultModel.checkPath(large, large.clone().add(large.direction.multiply(range)))
            }
        }
        for (invalid in listOf("0,0,0", "NaN,67,0,0", "0,NaN,0,0", "0,67,0,720", "0,500,0,0")) {
            shouldThrow<IllegalArgumentException> { fairLocation(invalid, world) }
        }
    }

    "either hand gesture picks the nearest visible target once in both game modes" {
        val world = mockk<World>(relaxed = true)
        val eye = Location(world, .0, 68.6, .0)
        val actor = mockk<Player>(relaxed = true)
        val id = UUID.randomUUID()
        every { actor.uniqueId } returns id
        every { actor.world } returns world
        every { actor.eyeLocation } answers { eye.clone() }
        val fair = mockk<FairPlay>(relaxed = true)
        val act = mockk<FairAct>(relaxUnitFun = true)
        every { fair.owner(id) } returns act
        every { fair.eligible(actor) } returns true
        val front = FairTarget("near", eye.clone().add(.0, .0, 2.0), .4, .4, .3)
        val back = FairTarget("far", eye.clone().add(.0, .0, 3.0), .5, .5, .3)
        every { fair.targets(actor) } returns listOf(act to back, act to front)
        every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
        FairInput(mockk(relaxed = true), fair).use { input ->
            var t = 1
            fun click(action: Action, slot: EquipmentSlot = EquipmentSlot.HAND) {
                val event = mockk<PlayerInteractEvent>(relaxUnitFun = true)
                every { event.player } returns actor
                every { event.action } returns action
                every { event.hand } returns slot
                every { event.clickedBlock } returns null
                input.onBlock(event)
            }
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                every { actor.gameMode } returns mode
                for (action in listOf(Action.LEFT_CLICK_AIR, Action.RIGHT_CLICK_AIR)) {
                    input.tick(t, emptyList())
                    click(action, EquipmentSlot.OFF_HAND)
                    input.used(id) shouldBe false
                    click(action)
                    click(action)
                    input.used(id) shouldBe true
                    t += 4
                }
            }
            verify(exactly = 4) { act.click(actor, "near") }
            verify(exactly = 0) { act.click(actor, "far") }
            every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns RayTraceResult(Vector(.0, 68.6, .5))
            input.tick(t, emptyList())
            click(Action.LEFT_CLICK_AIR)
            verify(exactly = 1) { act.click(actor, "") }
            verify(exactly = 4) { act.click(actor, "near") }
        }
    }

    "a mug is thrown on either click even when looking at an interactable block" {
        val world = paper.addSimpleWorld("bar")
        val actor = mockk<Player>(relaxed = true)
        val id = UUID.randomUUID()
        val fair = mockk<FairPlay>(relaxed = true)
        val act = mockk<FairAct>(relaxUnitFun = true)
        every { actor.uniqueId } returns id
        every { actor.eyeLocation } returns Location(world, .0, 71.62, .0)
        every { actor.world } returns world
        every { fair.owner(id) } returns act
        every { fair.occupied(id) } returns true
        every { fair.eligible(actor) } returns true
        every { fair.targets(actor) } returns emptyList()
        every { act.freeAim(id) } returns true
        val block = world.getBlockAt(0, 71, 2).apply { type = Material.BARREL }
        FairInput(mockk(relaxed = true), fair).use { input ->
            for ((i, action) in listOf(Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_BLOCK).withIndex()) {
                input.tick(i * 6, emptyList())
                val event = mockk<PlayerInteractEvent>(relaxUnitFun = true)
                every { event.player } returns actor
                every { event.action } returns action
                every { event.hand } returns EquipmentSlot.HAND
                every { event.clickedBlock } returns block
                input.onBlock(event)
                input.onBlock(event)
            }
            verify(exactly = 2) { act.click(actor, "") }
            verify(exactly = 0) { fair.leave(id) }
        }
    }

    "the empty hand control follows aim, jump launches only the waiting rider on a fresh press" {
        val world = paper.addSimpleWorld("field")
        val bounds = fairAimBox(Location(world, 1.0, 69.0, 8.0))
        for (yaw in listOf(-175f, 35f, 90f)) for (pitch in listOf(-90f, -20f, 0f, 87f)) {
            val eye = Location(world, 1.0, 69.0, 8.0, yaw, pitch)
            fairAimBox(eye) shouldBe bounds
            val front = eye.clone().add(eye.direction.multiply(.75))
            (front.x in bounds.minX..bounds.maxX && front.y in bounds.minY..bounds.maxY &&
                front.z in bounds.minZ..bounds.maxZ) shouldBe true
        }
        val id = UUID.randomUUID()
        val actor = mockk<Player>(relaxed = true)
        val ride = mockk<FairCatapult>(relaxUnitFun = true)
        val fair = mockk<FairPlay>(relaxed = true)
        val event = mockk<PlayerInputEvent>(relaxed = true)
        every { actor.uniqueId } returns id
        every { event.player } returns actor
        every { event.input.isJump } returns true
        every { fair.owner(id) } returns ride
        every { fair.eligible(actor) } returns true
        every { ride.freeAim(id) } returns true
        FairInput(mockk(relaxed = true), fair).use { input ->
            input.onInput(event)
            every { actor.currentInput.isJump } returns true
            input.onInput(event)
            every { actor.currentInput.isJump } returns false
            every { ride.freeAim(id) } returns false
            input.onInput(event)
            verify(exactly = 1) { ride.click(actor, "") }
        }
    }

    "forced ejection at altitude guards a catapult rider but never a bystander" {
        val player = paper.addPlayer("Ejected")
        val carrier = mockk<org.bukkit.entity.ArmorStand>(relaxed = true)
        val fair = mockk<FairPlay>(relaxed = true)
        val event = mockk<EntityDismountEvent>(relaxed = true)
        every { event.entity } returns player
        every { event.dismounted } returns carrier
        every { event.isCancellable } returns false
        every { fair.owner(player.uniqueId) } returns mockk<FairCatapult>()
        FairInput(mockk(relaxed = true), fair).use { input ->
            fun fall(cancelled: Boolean) {
                val hit = mockk<EntityDamageEvent>(relaxUnitFun = true)
                every { hit.entity } returns player
                every { hit.cause } returns EntityDamageEvent.DamageCause.FALL
                input.onFall(hit)
                verify(exactly = if (cancelled) 1 else 0) { hit.isCancelled = true }
            }
            every { fair.isSeat(player.uniqueId, carrier) } returns false
            input.onDismount(event)
            fall(false)
            every { fair.isSeat(player.uniqueId, carrier) } returns true
            player.fallDistance = 32f
            input.onDismount(event)
            player.fallDistance shouldBe 0f
            input.tick(46, emptyList())
            fall(true)
            fall(false)
        }
    }

    "only an unresolved emergency descent carries protection through quit or shutdown" {
        val world = paper.addSimpleWorld("landing")
        val fair = mockk<FairPlay>(relaxed = true)
        val rider = paper.addPlayer("Rider")
        val closing = paper.addPlayer("Closing")
        val visitor = paper.addPlayer("Visitor")
        for (player in listOf(rider, closing, visitor)) player.teleport(Location(world, .5, 120.0, .5))
        FairInput(mockk(relaxed = true), fair).use { input ->
            input.guardLanding(rider.uniqueId)
            input.guardLanding(closing.uniqueId)
            val quit = mockk<PlayerQuitEvent>()
            every { quit.player } returns visitor
            input.onQuit(quit)
            every { quit.player } returns rider
            input.onQuit(quit)
            rider.getPotionEffect(PotionEffectType.SLOW_FALLING)?.duration shouldBe 240
        }
        closing.getPotionEffect(PotionEffectType.SLOW_FALLING)?.duration shouldBe 240
        visitor.hasPotionEffect(PotionEffectType.SLOW_FALLING) shouldBe false
    }

    "a failed landing protects only the first fall and expires after sixty ticks" {
        val player = paper.addPlayer("Rider")
        val fair = mockk<FairPlay>(relaxed = true)
        FairInput(mockk(relaxed = true), fair).use { input ->
            fun damage(cause: EntityDamageEvent.DamageCause, cancelled: Boolean) {
                val event = mockk<EntityDamageEvent>(relaxUnitFun = true)
                every { event.entity } returns player
                every { event.cause } returns cause
                input.onFall(event)
                verify(exactly = if (cancelled) 1 else 0) { event.isCancelled = true }
            }
            input.guardLanding(player.uniqueId)
            damage(EntityDamageEvent.DamageCause.FIRE, false)
            damage(EntityDamageEvent.DamageCause.FALL, true)
            damage(EntityDamageEvent.DamageCause.FALL, false)
            input.guardLanding(player.uniqueId)
            input.tick(61, emptyList())
            damage(EntityDamageEvent.DamageCause.FALL, false)
        }
    }
})
