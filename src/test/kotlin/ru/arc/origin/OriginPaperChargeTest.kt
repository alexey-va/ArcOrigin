package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation
import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PlayerStopUsingItemEvent
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Item
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MainHand
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class OriginPaperChargeTest : StringSpec({
    beforeSpec { Tasks.install(TestTaskScheduler()) }
    afterSpec { Tasks.reset() }

    "the real model supports silent native use, including a named stack crafted before charging existed" {
        withPlanes {
            val generic = ItemStack.of(Material.PAPER)
            for (other in listOf(generic, originPlaneVisual(), originChalk(org.bukkit.DyeColor.CYAN))) {
                other.hasData(DataComponentTypes.CONSUMABLE) shouldBe false
                other.needsPlaneHold() shouldBe false
            }
            // MockBukkit's ItemStackMock.clone drops raw components on recipe and inventory
            // copies. Check the original stack here and the inventory round trip on Paper.
            val plane = originPaperPlane()
            val component = checkNotNull(plane.getData(DataComponentTypes.CONSUMABLE))
            component.animation() shouldBe ItemUseAnimation.NONE
            component.sound().asString() shouldBe "minecraft:intentionally_empty"
            component.hasConsumeParticles() shouldBe false
            plane.hasData(DataComponentTypes.FOOD) shouldBe false
            val old = originPaperPlane("Береги записку").apply {
                unsetData(DataComponentTypes.CONSUMABLE)
                amount = 4
                editMeta { it.displayName(Component.text("Почта")) }
            }
            old.needsPlaneHold() shouldBe true
            player.inventory.setItem(1, old.clone())
            game.slot(PlayerItemHeldEvent(player, 0, 1))
            val upgraded = checkNotNull(player.inventory.getItem(1))
            upgraded shouldBe old
            upgraded.enablePlaneHold()
            upgraded.needsPlaneHold() shouldBe false
            upgraded.getData(DataComponentTypes.CONSUMABLE)?.animation() shouldBe ItemUseAnimation.NONE
            player.inventory.setItemInMainHand(upgraded)
            savePaperNote(player, 0, upgraded, "Бросай!") shouldBe true
            paperNote(sheet) shouldBe "Бросай!"
        }
    }

    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
        "$mode keeps a held sheet, launches on release exactly once and ignores a trailing swing" {
            withPlanes(mode) {
                val held = sheet.clone()
                press()
                val off = PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR,
                    null, null, BlockFace.SELF, EquipmentSlot.OFF_HAND)
                game.onBlock(off)
                off.useItemInHand() shouldBe Event.Result.DENY
                repeat(PAPER_CHARGE_TICKS + 6) {
                    game.tick()
                    game.input(player.uniqueId) shouldBe true
                }
                game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
                sheet shouldBe held
                verify(exactly = 0) { displays.spawnItem(any(), any()) }
                val release = release(40)
                game.onRelease(release)
                game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
                game.tick()
                game.onRelease(release)
                game.tick()
                verify(exactly = 1) { displays.spawnItem(any(), any()) }
                sheet shouldBe held.apply { amount-- }
            }
        }

        "$mode accepts a zero-tick tap over the drift, and a normal left click is still immediate" {
            withPlanes(mode) {
                val drift = world.getBlockAt(8, 69, 10)
                OriginSnowGame(world, displays, { if (it == drift) 2 else null }) { null }.use { snow ->
                    snow.toys = game
                    val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, sheet,
                        drift, BlockFace.UP, EquipmentSlot.HAND)
                    game.onBlock(event)
                    snow.onBlock(event)
                    event.useInteractedBlock() shouldBe Event.Result.DENY
                    event.useItemInHand() shouldBe Event.Result.ALLOW
                    snow.input(player.uniqueId) shouldBe false
                    beginUse()
                    release(0)
                    game.tick()
                    sheet.amount shouldBe 2
                    repeat(7) { game.tick() }
                    game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
                    sheet.amount shouldBe 1
                    verify(exactly = 2) { displays.spawnItem(any(), any()) }
                }
            }
        }
    }

    "an old key-up cannot spend another stack after cancellation, replacement or a world interaction" {
        withPlanes {
            val original = sheet.clone()
            for (cause in listOf("scroll", "swap", "dialog", "teleport", "replacement", "consume", "lost use")) {
                press()
                val pending = cause in listOf("scroll", "swap", "dialog", "teleport")
                if (pending) release(18)
                when (cause) {
                    "scroll" -> game.slot(PlayerItemHeldEvent(player, 0, 1))
                    "swap" -> game.swapped(PlayerSwapHandItemsEvent(player, ItemStack.empty(), sheet))
                    "dialog" -> game.inventory(mockk<InventoryOpenEvent> { every { getPlayer() } returns this@withPlanes.player })
                    "teleport" -> game.teleport(PlayerTeleportEvent(player, player.location, player.location))
                    "replacement" -> player.inventory.setItemInMainHand(originPaperPlane("Чужая записка"))
                    "consume" -> {
                        val event = PlayerItemConsumeEvent(player, sheet, EquipmentSlot.HAND)
                        game.onConsume(event)
                        event.isCancelled shouldBe true
                    }
                    "lost use" -> player.clearActiveItem()
                }
                repeat(3) { game.tick() }
                game.onRelease(PlayerStopUsingItemEvent(player, original, 24))
                game.tick()
                game.input(player.uniqueId) shouldBe false
                if (cause == "replacement") {
                    paperNote(sheet) shouldBe "Чужая записка"
                    player.inventory.setItemInMainHand(original.clone())
                } else sheet shouldBe original
            }
            verify(exactly = 0) { displays.spawnItem(any(), any()) }
        }
    }

    "entity use reserves the gesture but never invents a release when the client consumes the click" {
        withPlanes {
            val original = sheet.clone()
            fun interact() {
                val event = PlayerInteractEntityEvent(player, mockk(), EquipmentSlot.HAND)
                game.onUse(event)
                event.isCancelled shouldBe true
                game.input(player.uniqueId) shouldBe true
                game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
            }
            repeat(2) {
                interact()
                repeat(2) { game.tick() }
                game.input(player.uniqueId) shouldBe false
            }
            player.nextActionBar() shouldBe paperHoldHint(player, aimAway = true)
            player.nextActionBar() shouldBe null
            sheet shouldBe original
            verify(exactly = 0) { displays.spawnItem(any(), any()) }
            interact()
            game.tick()
            press() // Native item-use packet followed the entity interaction a tick later.
            game.tick()
            release(7)
            game.tick()
            sheet.amount shouldBe 2
            verify(exactly = 1) { displays.spawnItem(any(), any()) }
        }
    }

    "dropping one sheet cannot launch a second with the swing from the same key" {
        for (cancelled in listOf(false, true)) withPlanes {
            val original = sheet.clone()
            press()
            game.tick()
            val drop = mockk<Item> { every { itemStack } returns original.asOne() }
            val remaining = original.clone().apply { amount-- }
            player.inventory.setItemInMainHand(remaining)
            game.dropped(PlayerDropItemEvent(player, drop).apply { isCancelled = cancelled })
            if (cancelled) player.inventory.setItemInMainHand(original)
            game.onBlock(PlayerInteractEvent(player, Action.LEFT_CLICK_AIR, sheet, null, BlockFace.SELF, EquipmentSlot.HAND))
            game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
            release(15)
            repeat(3) { game.tick() }
            sheet shouldBe if (cancelled) original else remaining
            verify(exactly = 0) { displays.spawnItem(any(), any()) }
            game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
            verify(exactly = 1) { displays.spawnItem(any(), any()) }
        }
    }

    "a blocked release leaves the whole signed stack in hand" {
        withPlanes {
            val before = sheet.clone()
            press()
            world.obstruction = RayTraceResult(Vector(.0, .0, .0))
            release(24)
            game.tick()
            sheet shouldBe before
            verify(exactly = 0) { displays.spawnItem(any(), any()) }
        }
    }
})

private class PlaneFixture(
    val player: PlayerMock,
    val world: SnowStreet,
    val displays: PaperPacketDisplays,
    val game: OriginFairToys,
) {
    val sheet get() = player.inventory.itemInMainHand

    fun press() {
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, sheet, null, BlockFace.SELF, EquipmentSlot.HAND)
        game.onBlock(event)
        event.useItemInHand() shouldBe Event.Result.ALLOW
        beginUse()
    }

    fun beginUse() {
        player.startUsingItem(EquipmentSlot.HAND)
    }

    fun release(ticks: Int): PlayerStopUsingItemEvent {
        val event = PlayerStopUsingItemEvent(player, sheet, ticks)
        game.onRelease(event)
        player.clearActiveItem()
        return event
    }
}

private fun withPlanes(mode: GameMode = GameMode.SURVIVAL, run: PlaneFixture.() -> Unit) {
    failOnUnsupportedMockBukkitOperation {
        MockBukkitTestRuntime.open().use { paper ->
            val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
            val player = object : PlayerMock(paper.server, "Pilot") {
                override fun isChunkSent(chunkKey: Long) = true
                override fun getBodyYaw() = location.yaw
                override fun getMainHand() = MainHand.RIGHT

                // LivingEntityMock.startUsingItem reads private mob equipment, while
                // PlayerMock equips items in PlayerInventory. Supply the native use phase.
                private var active: ItemStack? = null
                override fun startUsingItem(hand: EquipmentSlot) { active = inventory.getItem(hand).clone() }
                override fun hasActiveItem() = active != null
                override fun getActiveItemHand() = EquipmentSlot.HAND
                override fun getActiveItem() = active ?: ItemStack.empty()
                override fun clearActiveItem() { active = null }
            }.also(paper.server::addPlayer)
            player.teleport(Location(world, 8.5, 70.0, 6.5))
            player.gameMode = mode
            player.inventory.heldItemSlot = 0
            player.inventory.setItemInMainHand(originPaperPlane("Привет!").apply { amount = 3 })
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            OriginFairToys(world, displays, displays).use { game ->
                PlaneFixture(player, world, displays, game).run()
            }
        }
    }
}
