package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.command.Command
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player

class OriginFlightDebugTest : FreeSpec({
    val command = mockk<Command>()
    val label = "arcorigin"
    val args = arrayOf("debug")
    val report = "ArcOrigin version=test activeThrows=0"

    "reads a snapshot for the local console and an authorized player" {
        val console = mockk<ConsoleCommandSender>(relaxUnitFun = true)
        val admin = mockk<Player>(relaxUnitFun = true)
        every { admin.hasPermission("arc.origin.debug") } returns true
        val snapshot = mockk<() -> String>()
        every { snapshot() } returns report
        val handler = OriginFlightDebug(snapshot)

        handler.onCommand(console, command, label, args) shouldBe true
        handler.onCommand(admin, command, label, arrayOf("DEBUG")) shouldBe true
        handler.onTabComplete(console, command, label, arrayOf("")) shouldBe listOf("debug")
        handler.onTabComplete(admin, command, label, arrayOf("De")) shouldBe listOf("debug")
        verify(exactly = 1) { console.sendMessage(report) }
        verify(exactly = 1) { admin.sendMessage(report) }
        verify(exactly = 2) { snapshot() }
    }

    "hides the action and usage from senders without access" {
        val player = mockk<Player>(relaxUnitFun = true)
        every { player.hasPermission("arc.origin.debug") } returns false
        val remote = mockk<RemoteConsoleCommandSender>(relaxUnitFun = true)
        val handler = OriginFlightDebug { error("Unexpected snapshot") }

        for (sender in listOf(player, remote)) {
            handler.onCommand(sender, command, label, args) shouldBe true
            handler.onCommand(sender, command, label, emptyArray()) shouldBe true
            handler.onTabComplete(sender, command, label, arrayOf("")) shouldBe emptyList()
            handler.onTabComplete(sender, command, label, arrayOf("de")) shouldBe emptyList()
        }
        verify(exactly = 0) { player.sendMessage(any<String>()) }
        verify(exactly = 0) { remote.sendMessage(any<String>()) }
    }

    "offers only the debug action and returns usage on invalid input" {
        val console = mockk<ConsoleCommandSender>()
        val handler = OriginFlightDebug { error("Unexpected snapshot") }

        handler.onCommand(console, command, label, emptyArray()) shouldBe false
        handler.onCommand(console, command, label, arrayOf("status")) shouldBe false
        handler.onCommand(console, command, label, arrayOf("debug", "extra")) shouldBe false
        handler.onTabComplete(console, command, label, arrayOf("d", "")) shouldBe emptyList()
        handler.onTabComplete(console, command, label, arrayOf("x")) shouldBe emptyList()
    }
})
