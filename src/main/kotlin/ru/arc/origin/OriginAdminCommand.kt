package ru.arc.origin

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import ru.arc.observability.RuntimeHealthContribution

internal class OriginAdminCommand(
    private val version: String,
    private val health: () -> RuntimeHealthContribution,
    private val activeCycles: () -> Int?,
    private val details: () -> String,
) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        val action = args.singleOrNull()?.lowercase()
        if (action == "debug") {
            if (!localConsole(sender)) return true
            val status = health()
            val modules = status.dependencies
            val unavailable = modules.filterValues { !it }.keys.joinToString(",").ifEmpty { "none" }
            val ready = if (modules.isEmpty()) "unknown" else "${modules.values.count { it }}/${modules.size}"
            sender.sendMessage("ArcOrigin build=$version modules=${status.state} modules_ready=$ready " +
                "modules_blocked=${if (modules.isEmpty()) "unknown" else unavailable} " +
                "active_cycles=${activeCycles() ?: "unavailable"} ${details()}")
        } else if (canAdmin(sender)) {
            if (action != "admin") {
                sender.sendMessage("/arcorigin admin")
                return true
            }
            val modules = health().dependencies
            sender.sendMessage(if (modules.isEmpty()) "Origin · модули запускаются"
                else "Origin · готово модулей ${modules.values.count { it }} из ${modules.size}")
            if (modules["originambientscenes"] == true && sender.hasPermission("arc.admin") && activeCycles() != null)
                sender.sendMessage("/arc npccycle list — список сцен")
        }
        return true
    }

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        alias: String,
        args: Array<out String>,
    ): List<String> {
        if (args.size != 1 || !canAdmin(sender)) return emptyList()
        return (if (localConsole(sender)) listOf("admin", "debug") else listOf("admin"))
            .filter { it.startsWith(args[0], ignoreCase = true) }
    }

    private fun localConsole(sender: CommandSender) =
        sender is ConsoleCommandSender && sender !is RemoteConsoleCommandSender

    private fun canAdmin(sender: CommandSender) = localConsole(sender) ||
        (sender is Player && sender.isOnline && sender.hasPermission("arc.origin.admin"))
}
