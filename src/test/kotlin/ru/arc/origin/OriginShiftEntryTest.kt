package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.PaperDialogClickContext

class OriginShiftEntryTest : StringSpec({
    val plain = PlainTextComponentSerializer.plainText()
    val policy = OriginSideJobRewardPolicy(74, 37, 50)
    "every master requires one explicit primary action and preserves the other service" {
        for (job in OriginDeskJob.entries) {
            var starts = 0
            var secondary = 0
            val screen = originDeskScreen(job, false, policy, { starts++ }, { secondary++ }, 8)
            exportShiftPreview(job.code + "-entry", screen)
            starts shouldBe 0
            val first = screen.buttons.first()
            plain.serialize(first.label) shouldBe "Выйти на смену"
            first.id.value shouldBe "${job.code}_start"
            screen.buttons.size shouldBe 2
            val lines = screen.body.joinToString { plain.serialize(it.text) }
            lines.contains("37💰") shouldBe (job != OriginDeskJob.WORKSHOP)
            lines.contains("74") shouldBe (job != OriginDeskJob.WORKSHOP)
            if (job == OriginDeskJob.WAITER) lines.contains("8 мин") shouldBe true
            screen.buttons.last().onClick.handle(mockk<PaperDialogClickContext>())
            starts shouldBe 0
            secondary shouldBe if (job in setOf(OriginDeskJob.WAITER, OriginDeskJob.CHARMS)) 1 else 0
            first.onClick.handle(mockk<PaperDialogClickContext>())
            starts shouldBe 1
        }
    }

    "a worker can cash out at the master and cannot start another shift from the active card" {
        for (job in listOf(OriginDeskJob.CHARMS, OriginDeskJob.GUILD)) {
            val screen = originDeskScreen(job, true, policy, {})
            screen.buttons.first().id.value shouldBe "${job.code}_finish"
            screen.buttons.none { it.id.value.endsWith("_start") } shouldBe true
        }
    }

    "the guild keeps hand-in first and removes directions for closed workshops" {
        val selected = mutableListOf<String>()
        val screen = originGuildScreen(true, true) { selected += it }
        exportShiftPreview("guild-directory", screen)
        screen.buttons.forEach { it.onClick.handle(mockk<PaperDialogClickContext>()) }
        selected shouldBe listOf("deposit", "professions", "packages", "pottery", "boosts", "shop")
        originGuildScreen(false, false) {}.buttons.map { it.id.value } shouldBe
            listOf("guild_deposit", "guild_professions", "guild_boosts", "guild_shop")
        OriginMaster.entries.filter { it.sharedDesk }.map { it.npcId } shouldBe listOf(390, 439)
        OriginMaster.entries.map { it.uuid }.distinct().size shouldBe OriginMaster.entries.size
    }
})
