package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class FairInputTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "the launcher points at its hay and malformed placements never reach a display" {
        val world = paper.addSimpleWorld("square")
        val launcher = fairLocation("21.5,67,24.5,90", world)
        val hay = fairLocation("8.5,67,24.5,90", world)
        (launcher.clone().add(launcher.direction.multiply(13.0)).distance(hay) < 1e-8) shouldBe true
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
