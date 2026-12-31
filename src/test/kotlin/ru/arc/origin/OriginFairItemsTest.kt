package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.DyeColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class OriginFairItemsTest : StringSpec({
    beforeSpec { Tasks.install(TestTaskScheduler()) }
    afterSpec { Tasks.reset() }

    "seventeen native recipes use only normal ingredients and keep their color and controls" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val recipes = fairRecipes()
                recipes.map { it.key }.distinct().size shouldBe 17
                val plane = recipes.first()
                val choice = plane.choiceList.single() as RecipeChoice.ExactChoice
                choice.test(ItemStack.of(Material.PAPER, 7)) shouldBe true
                choice.test(ItemStack.of(Material.PAPER).apply { editMeta { it.displayName(Component.text("Voucher")) } }) shouldBe false
                choice.test(originPlaneVisual()) shouldBe false
                choice.test(originPaperPlane()) shouldBe false
                isOriginPlane(plane.result) shouldBe true
                isFairToy(originPlaneVisual()) shouldBe false
                paperNote(plane.result) shouldBe ""
                plane.result.itemMeta.itemModel.toString() shouldBe "arc_fair:paper_plane"
                val colors = recipes.drop(1).map { recipe ->
                    val color = checkNotNull(originChalkColor(recipe.result))
                    val type = Material.valueOf(color.name + "_DYE")
                    recipe.choiceList.map { (it as RecipeChoice.ExactChoice).choices.single().type } shouldBe
                        listOf(Material.BONE_MEAL, type)
                    recipe.result.itemMeta.itemModel.toString() shouldBe "arc_fair:chalk/" + color.name.lowercase()
                    isOriginPlane(recipe.result) shouldBe false
                    color
                }
                colors.toSet() shouldBe DyeColor.entries.toSet()
                for (recipe in recipes) {
                    val item = recipe.result
                    item.amount shouldBe 1
                    isFairToy(item) shouldBe true
                    val lore = checkNotNull(item.lore())
                    lore.first().children().size shouldBe 0
                    (lore + checkNotNull(item.itemMeta.displayName())).forEach { line ->
                        line.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                    }
                }
            }
        }
    }

    "save splits one sheet, refuses stale hands and never overwrites a full inventory" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val player = paper.server.addPlayer()
                val bag = player.inventory
                bag.clear()
                bag.heldItemSlot = 0
                val sheets = originPaperPlane().apply { amount = 5 }
                bag.setItemInMainHand(sheets.clone())
                savePaperNote(player, 0, sheets, "  На башне!  ") shouldBe true
                bag.itemInMainHand.amount shouldBe 1
                paperNote(bag.itemInMainHand) shouldBe "На башне!"
                paperNote(checkNotNull(bag.getItem(1))) shouldBe ""
                bag.getItem(1)?.amount shouldBe 4
                savePaperNote(player, 0, sheets, "Просрочено") shouldBe false
                paperNote(bag.itemInMainHand) shouldBe "На башне!"
                bag.heldItemSlot = 1
                for (slot in 2 until 36) bag.setItem(slot, ItemStack.of(Material.STONE, 64))
                val before = bag.itemInMainHand.clone()
                savePaperNote(player, 1, before, "Нет места") shouldBe false
                bag.itemInMainHand shouldBe before
                bag.getItem(35)?.amount shouldBe 64
                bag.heldItemSlot = 0
                savePaperNote(player, 0, bag.itemInMainHand.clone(), "") shouldBe true
                bag.itemInMainHand shouldBe originPaperPlane()
                val named = originPaperPlane().apply { editMeta { it.displayName(Component.text("Сокол")) } }
                bag.setItemInMainHand(named.clone())
                savePaperNote(player, 0, named, "Привет!") shouldBe true
                bag.itemInMainHand.itemMeta.displayName() shouldBe named.itemMeta.displayName()
                paperNote(bag.itemInMainHand) shouldBe "Привет!"
            }
        }
    }

    "note is bounded literal text, private glyphs and bidi do not become controls" {
        cleanPaperNote("\uE53C §\n\u202e<click:run_command> \r") shouldBe "<click:run_command>"
        cleanPaperNote("ю".repeat(75)) shouldBe "ю".repeat(PAPER_NOTE_LENGTH)
        for (en in listOf(false, true)) for (pack in listOf(false, true)) {
            val dialog = paperNoteScreen("Hello!", en, pack) { _, _ -> error("no submit") }
            dialog.id shouldBe "fair.paper_plane"
            dialog.inputs.single().maxLength shouldBe PAPER_NOTE_LENGTH
            dialog.inputs.single().initial shouldBe "Hello!"
            dialog.buttons.single().closeDialogBeforeAction shouldBe true
            dialog.exitButton?.closeDialogBeforeAction shouldBe true
        }
    }

    "chalk owns the gesture over a drift, a vanilla sheet leaves snow in charge" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld(GUILD_WORLD)
                val player = paper.server.addPlayer()
                player.teleport(Location(world, 4.5, 65.0, 4.5))
                val display = mockk<PaperPacketDisplays>(relaxed = true)
                val snow = world.getBlockAt(4, 64, 5).apply { type = Material.SNOW }
                val chalk = originChalk(DyeColor.LIGHT_BLUE)
                OriginFairToys(world, display, display).use { toys ->
                    OriginSnowGame(world, display, { if (it == snow) 1 else null }) { null }.use { game ->
                        game.toys = toys
                        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                            player.gameMode = mode
                            player.inventory.setItemInMainHand(chalk.clone())
                            game.protect(player, snow) shouldBe true
                            game.input(player.uniqueId) shouldBe false
                            val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, chalk,
                                snow, BlockFace.UP, EquipmentSlot.HAND)
                            toys.onBlock(event)
                            game.onBlock(event)
                            toys.input(player.uniqueId) shouldBe true
                            game.input(player.uniqueId) shouldBe false
                            game.protect(player, snow) shouldBe true
                            player.inventory.itemInMainHand shouldBe chalk
                            player.inventory.clear()
                            repeat(3) { toys.tick() }
                            toys.input(player.uniqueId) shouldBe false
                        }
                        val sheet = ItemStack.of(Material.PAPER)
                        player.inventory.setItemInMainHand(sheet)
                        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, sheet,
                            snow, BlockFace.UP, EquipmentSlot.HAND)
                        val before = event.useInteractedBlock()
                        toys.onBlock(event)
                        toys.input(player.uniqueId) shouldBe false
                        player.inventory.itemInMainHand shouldBe sheet
                        event.useInteractedBlock() shouldBe before
                    }
                }
                verify(exactly = 0) { display.spawnItem(any(), any()) }
            }
        }
    }
})
