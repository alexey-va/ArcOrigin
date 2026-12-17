package ru.arc.origin

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player

internal class OriginFlightDebug(private val snapshot: () -> String) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        if (!canDebug(sender)) return true
        if (!args.singleOrNull().equals(ACTION, ignoreCase = true)) return false
        sender.sendMessage(snapshot())
        return true
    }

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        alias: String,
        args: Array<out String>,
    ): List<String> {
        if (!canDebug(sender) || args.size != 1) return emptyList()
        return if (ACTION.startsWith(args[0], ignoreCase = true)) listOf(ACTION) else emptyList()
    }

    private fun canDebug(sender: CommandSender): Boolean =
        sender is ConsoleCommandSender || (sender is Player && sender.hasPermission(PERMISSION))

    private companion object {
        const val ACTION = "debug"
        const val PERMISSION = "arc.origin.debug"
    }
}
