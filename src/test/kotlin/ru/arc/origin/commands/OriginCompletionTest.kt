package ru.arc.origin.commands

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.origin.api.ArcOriginCommands.CommandId

class OriginCompletionTest : StringSpec({
    "portal relocation completion requires the existing administrative permission" {
        val player = mockk<Player>()
        every { player.hasPermission(any<String>()) } returns false
        OriginPortalsSubCommand.tabComplete(player, arrayOf("")) shouldBe emptyList()
        OriginPortalsSubCommand.tabComplete(player, arrayOf("move", "")) shouldBe emptyList()
        val commands = OriginCommandService()
        commands.isPublicAction(CommandId.ORIGIN_PORTALS, arrayOf("move", "survival")) shouldBe false
        every { player.hasPermission("arc.origin.portals.admin") } returns true
        OriginPortalsSubCommand.tabComplete(player, arrayOf("m")) shouldBe listOf("move")
        OriginPortalsSubCommand.tabComplete(player, arrayOf("move", "sur")) shouldBe listOf("survival")
        OriginPortalsSubCommand.tabComplete(player, arrayOf("move", "furn")) shouldBe listOf("furniture_entry")
        OriginPortalsSubCommand.tabComplete(player, arrayOf("enter", "")) shouldBe emptyList()
    }

    "brewery choices require the order action and stop at its terminal argument" {
        val player = mockk<Player>()
        BrewerySubCommand.tabComplete(player, arrayOf("unknown", "")) shouldBe emptyList()
        BrewerySubCommand.tabComplete(player, arrayOf("ORDER", "fo")) shouldBe listOf("food")
        BrewerySubCommand.tabComplete(player, arrayOf("order", "food", "")) shouldBe emptyList()
        BrewerySubCommand.tabComplete(mockk<CommandSender>(), arrayOf("")) shouldBe emptyList()
    }
})
