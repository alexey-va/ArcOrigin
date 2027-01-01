package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class OriginPotDepositTest : StringSpec({
    "only deposits in decorated pots in the enabled spawn world are cancelled, in either hand" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val spawn = paper.addSimpleWorld("test_spawn")
                val pot = spawn.getBlockAt(1, 70, 1).apply { type = Material.DECORATED_POT }
                val flowerPot = spawn.getBlockAt(2, 70, 1).apply { type = Material.FLOWER_POT }
                val otherPot = paper.addSimpleWorld("other").getBlockAt(1, 70, 1).apply { type = Material.DECORATED_POT }
                val player = paper.addPlayer("Visitor")
                val stack = ItemStack.of(Material.DIAMOND, 3)
                val config = mockk<OriginSpawnConfig>(relaxed = true)
                every { config.worldName } returns spawn.name
                every { config.enabled } returns true
                val manager = paper.server.pluginManager
                manager.registerEvents(OriginSpawnModule, paper.createSimplePlugin("Origin"))
                fun click(
                    block: Block = pot,
                    hand: EquipmentSlot = EquipmentSlot.HAND,
                    item: ItemStack? = stack,
                    action: Action = Action.RIGHT_CLICK_BLOCK,
                ) = PlayerInteractEvent(player, action, item, block, BlockFace.UP, hand).also(manager::callEvent)

                try {
                    OriginSpawnModule.apply(config)
                    for (hand in listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
                        val event = click(hand = hand)
                        event.useInteractedBlock() shouldBe Event.Result.DENY
                        event.useItemInHand() shouldBe Event.Result.DENY
                        stack.amount shouldBe 3
                    }
                    click(flowerPot).useInteractedBlock() shouldBe Event.Result.ALLOW
                    click(otherPot).useInteractedBlock() shouldBe Event.Result.ALLOW
                    click(item = null).useInteractedBlock() shouldBe Event.Result.ALLOW
                    click(action = Action.LEFT_CLICK_BLOCK).useInteractedBlock() shouldBe Event.Result.ALLOW

                    every { config.enabled } returns false
                    OriginSpawnModule.apply(config)
                    click().useInteractedBlock() shouldBe Event.Result.ALLOW
                } finally {
                    OriginSpawnModule.shutdown()
                }
            }
        }
    }
})
