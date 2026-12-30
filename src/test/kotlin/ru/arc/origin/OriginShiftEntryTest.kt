package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.paper.menu.PaperDialogClickContext

class OriginShiftEntryTest : StringSpec({
    val plain = PlainTextComponentSerializer.plainText()
    val policy = OriginSideJobRewardPolicy(74, 37, 50)
    fun caption(label: Component) = buildString {
        plain.serialize(label).codePoints().forEach {
            if (Character.getType(it) != Character.PRIVATE_USE.toInt()) appendCodePoint(it)
        }
    }
    fun icons(label: Component) = label.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TextComponent>()
        .filter { it.font()?.asString() == "arc:dialog_button_icons" }.sumOf { it.content().codePoints().count().toInt() }

    "every master requires one explicit primary action and preserves the other service" {
        for (job in OriginDeskJob.entries) {
            var starts = 0
            var secondary = 0
            val screen = originDeskScreen(job, false, policy, { starts++ }, { secondary++ }, 8)
            exportShiftPreview(job.code + "-entry", screen)
            starts shouldBe 0
            val first = screen.buttons.first()
            caption(first.label) shouldBe "Выйти на смену"
            first.id.value shouldBe "${job.code}_start"
            screen.buttons.size shouldBe 2
            val lines = screen.body.joinToString { plain.serialize(it.text) }
            lines.contains("37💰") shouldBe (job != OriginDeskJob.WORKSHOP)
            lines.contains("74") shouldBe (job != OriginDeskJob.WORKSHOP)
            if (job == OriginDeskJob.WAITER) lines.contains("8 мин") shouldBe true
            screen.buttons.last().onClick.handle(mockk<PaperDialogClickContext>())
            starts shouldBe 0
            secondary shouldBe if (job in setOf(OriginDeskJob.WAITER, OriginDeskJob.CHARMS, OriginDeskJob.MINTING)) 1 else 0
            first.onClick.handle(mockk<PaperDialogClickContext>())
            starts shouldBe 1
        }
    }

    "a worker can cash out at the master and cannot start another shift from the active card" {
        for (job in listOf(OriginDeskJob.CHARMS, OriginDeskJob.GUILD, OriginDeskJob.MINTING)) {
            val screen = originDeskScreen(job, true, policy, {})
            screen.buttons.first().id.value shouldBe "${job.code}_finish"
            screen.buttons.none { it.id.value.endsWith("_start") } shouldBe true
        }
    }

    "the assigned furniture merchant has separate buttons for work and shopping" {
        var starts = 0
        var shopping = 0
        fun open(master: OriginMaster, vendor: Int?) = originDeskScreen(
            OriginDeskJob.WORKSHOP, false, policy,
            activate = { starts++ },
            furnitureShop = if (master.hostsFurnitureShop(vendor)) ({ shopping++ }) else null,
        )

        val merchant = open(OriginMaster.MILENA, 458)
        merchant.buttons.map { it.id.value } shouldBe listOf("workshop_start", "workshop_shop")
        merchant.buttons.map { plain.serialize(it.label) } shouldBe listOf("Выйти на смену", "Магазин мебели")
        merchant.buttons.last().onClick.handle(mockk<PaperDialogClickContext>())
        starts shouldBe 0
        shopping shouldBe 1
        merchant.buttons.first().onClick.handle(mockk<PaperDialogClickContext>())
        starts shouldBe 1
        shopping shouldBe 1

        open(OriginMaster.MILENA, null).buttons.last().id.value shouldBe "desk_later"
        open(OriginMaster.MILENA, 459).buttons.last().id.value shouldBe "desk_later"
        open(OriginMaster.LARS, 459).buttons.last().id.value shouldBe "workshop_shop"
        OriginMaster.IRIS.hostsFurnitureShop(402) shouldBe false
    }

    "Grigory explains sale and cancellation before the three services, with and without the pack" {
        for (packed in listOf(true, false)) {
            val selected = mutableListOf<String>()
            val screen = originGuildScreen(packed) { selected += it }
            if (packed) exportShiftPreview("guild-directory", screen)
            screen.columns shouldBe 1
            screen.buttons.map { it.id.value } shouldBe listOf("guild_deposit", "guild_professions", "guild_shop")
            screen.buttons.map { caption(it.label) } shouldBe listOf("Продать ресурсы", "Устроиться на работу", "Лавка усилений")
            screen.buttons.map { icons(it.label) } shouldBe List(3) { if (packed) 1 else 0 }
            screen.buttons.all { it.closeDialogBeforeAction } shouldBe true
            val info = screen.body.single().text
            info.iterable(ComponentIteratorType.DEPTH_FIRST).any { it.font()?.asString() == "arc:dialog_panel_navy" } shouldBe packed
            val text = caption(info)
            text.contains("лоток у покупателя") shouldBe true
            text.contains("Закрой окно, чтобы продать товар") shouldBe true
            text.contains("«Забрать всё» до закрытия") shouldBe true
            text.contains("Выбери профессию") shouldBe true
            selected.isEmpty() shouldBe true
            screen.buttons.forEach { it.onClick.handle(mockk<PaperDialogClickContext>()) }
            selected shouldBe listOf("deposit", "professions", "shop")
        }
        OriginMaster.entries.filter { it.sharedDesk }.map { it.npcId } shouldBe listOf(390, 439)
        OriginMaster.entries.map { it.uuid }.distinct().size shouldBe OriginMaster.entries.size
    }

    "both guild desks show their own task, one mouse prompt and a separate exit key" {
        OriginMaster.CHRIS.job shouldBe OriginDeskJob.GUILD
        OriginMaster.STELLA.job shouldBe OriginDeskJob.MINTING
        for (job in listOf(OriginDeskJob.GUILD, OriginDeskJob.MINTING)) {
            val screen = originDeskScreen(job, false, policy, {})
            val text = caption(screen.body.first().text).replace('\n', ' ')
            val expected = if (job == OriginDeskJob.GUILD) {
                listOf("Верстак Криса у книжных полок", "три товара из шести", "ленту по образцу", "поставь печать")
            } else {
                listOf("Стол Стеллы у окон", "клеймо по заказу", "Дважды нажми на рычаг", "в золотой зоне", "Забери готовый знак")
            }
            expected.forEach { text.contains(it) shouldBe true }
            text.contains("без таймера") shouldBe true
            text.contains("без оплаты") shouldBe true
            val hints = screen.body.flatMap { it.text.iterable(ComponentIteratorType.DEPTH_FIRST) }
                .filterIsInstance<TranslatableComponent>()
            hints.map { it.key() } shouldBe listOf("arc.ui.control.rmb", "arc.ui.control.f")
            hints.map { it.fallback() } shouldBe listOf("ПКМ", "F")
            hints.map { (it.arguments().single().value() as TextComponent).content() } shouldBe listOf("\uE53C", "\uE5B5")
            screen.buttons.map { icons(it.label) } shouldBe listOf(1, 1)
        }
    }

    "Stella opens professions without starting or ending the shift" {
        for (working in listOf(false, true)) {
            var changes = 0
            var careers = 0
            val screen = originDeskScreen(OriginDeskJob.MINTING, working, policy, { changes++ }, { careers++ }, packed = false)
            val professions = screen.buttons.last()
            professions.id.value shouldBe "minting_professions"
            plain.serialize(professions.label) shouldBe "Профессии"
            professions.onClick.handle(mockk<PaperDialogClickContext>())
            careers shouldBe 1
            changes shouldBe 0
            screen.buttons.first().onClick.handle(mockk<PaperDialogClickContext>())
            careers shouldBe 1
            changes shouldBe 1
        }
    }

    "pack status takes precedence over the proxy permission" {
        val player = mockk<Player>()
        every { player.resourcePackStatus } returns Status.SUCCESSFULLY_LOADED
        player.hasGuildPack() shouldBe true
        every { player.resourcePackStatus } returns null
        every { player.hasPermission("arc.apply-rp") } returns true
        player.hasGuildPack() shouldBe true
        every { player.resourcePackStatus } returns Status.DECLINED
        player.hasGuildPack() shouldBe false
    }
})
