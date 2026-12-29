package ru.arc.worldcontent

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.origin.OriginDiningModule
import ru.arc.paper.menu.PaperDialogClickContext

class BreweryTableDialogsTest : FreeSpec({
    val player = mockk<Player>(relaxed = true)
    val context = mockk<PaperDialogClickContext>()

    beforeEach {
        clearMocks(player, context)
        every { context.player } returns player
    }

    "food screen is native, priced, and has no close button" {
        val screen = BreweryTableDialogs.orderScreen(BreweryTableDialogs.Menu.FOOD)
        val body = screen.body.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it.text) }
        screen.id shouldBe "dining.food.order"
        body shouldContain "блюдо"
        screen.buttons.map { it.id.value } shouldContainExactly listOf("food_egg", "food_fish", "food_steak")
        screen.buttons.map { PlainTextComponentSerializer.plainText().serialize(it.label) } shouldContainExactly
            listOf("Яичница с травами · 300💰", "Запечённая рыба · 450💰", "Стейк с перцем · 650💰")
        screen.buttons.map { it.label.children().single().color() }.all { it == TextColor.color(0xFFFFFF) } shouldBe true
        screen.buttons.all { it.closeDialogBeforeAction } shouldBe true
    }

    "campfire screen offers three drinks" {
        val screen = BreweryTableDialogs.orderScreen(BreweryTableDialogs.Menu.DRINKS)
        screen.id shouldBe "dining.drinks.order"
        screen.buttons.map { it.id.value } shouldContainExactly
            listOf("drinks_herbal_tea", "drinks_berry_kvass", "drinks_spiced_mead")
        screen.buttons.map { PlainTextComponentSerializer.plainText().serialize(it.label) } shouldContainExactly
            listOf("Пиво · 250💰", "Красное вино · 400💰", "Медовуха · 600💰")
    }

    "restaurant includes meals and one drink" {
        val screen = BreweryTableDialogs.orderScreen(BreweryTableDialogs.Menu.RESTAURANT)
        screen.buttons.map { it.id.value } shouldContainExactly
            listOf("restaurant_egg", "restaurant_fish", "restaurant_steak", "restaurant_herbal_tea")
    }

    "courtyard combines all fixed food and drink choices" {
        val screen = BreweryTableDialogs.orderScreen(BreweryTableDialogs.Menu.COURTYARD)
        screen.id shouldBe "dining.courtyard.order"
        screen.buttons.map { it.id.value } shouldContainExactly
            listOf(
                "courtyard_egg",
                "courtyard_fish",
                "courtyard_steak",
                "courtyard_herbal_tea",
                "courtyard_berry_kvass",
                "courtyard_spiced_mead",
            )
    }

    "each callback rechecks the seat and submits one native order only while authorized" {
        mockkObject(OriginDiningModule)
        try {
            val menu = BreweryTableDialogs.Menu.FOOD
            val buttons = BreweryTableDialogs.orderScreen(menu).buttons
            every { OriginDiningModule.canOpen(player, menu) } returnsMany listOf(true, true, true, false)
            every { OriginDiningModule.order(player, menu, any()) } returns Unit
            buttons.forEach { it.onClick.handle(context) }
            buttons.first().onClick.handle(context)
            verify(exactly = 4) { OriginDiningModule.canOpen(player, menu) }
            BreweryTableDialogs.food.forEach { dish ->
                verify(exactly = 1) { OriginDiningModule.order(player, menu, dish) }
            }
        } finally {
            unmockkObject(OriginDiningModule)
        }
    }

    "a stale dialog on a stopped service cannot dispatch a player command" {
        BreweryTableDialogs.Menu.entries.forEach { menu ->
            OriginDiningModule.canOpen(player, menu) shouldBe false
            BreweryTableDialogs.orderScreen(menu).buttons.first().onClick.handle(context)
        }
        verify(exactly = 0) { player.performCommand(any()) }
    }
})
