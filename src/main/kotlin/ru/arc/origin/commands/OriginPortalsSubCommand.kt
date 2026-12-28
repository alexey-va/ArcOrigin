package ru.arc.origin.commands

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.origin.OriginPortalId
import ru.arc.origin.OriginPortalsModule
import ru.arc.origin.originPortalMoveYaw
import ru.arc.util.TextUtils
import java.util.Locale

/** Administrative relocation of an Origin portal. */
object OriginPortalsSubCommand : OriginCommandHandler {
    const val USAGE = "/arc originportals move <survival|mining|vanilla|gallery_exit|furniture_entry|adventure_guild|casino|farm|mine|lumbermill>"

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = sender as? Player ?: run {
            sender.sendMessage(TextUtils.mm("<red>Эта команда доступна только игрокам.", true))
            return true
        }
        if (args.size != 2 || !args[0].equals("move", ignoreCase = true)) {
            sendOriginUsage(sender, USAGE)
            return true
        }
        if (!player.hasPermission(ADMIN_PERMISSION)) {
            sender.sendMessage(TextUtils.mm("<red>Недостаточно прав для перемещения портала."))
            return true
        }
        val id = OriginPortalId.parse(args[1]) ?: run {
            sender.sendMessage(TextUtils.mm("<red>Неизвестный портал: <white>${args[1]}", true))
            sendOriginUsage(sender, USAGE)
            return true
        }
        val location = player.location
        OriginPortalsModule.move(id, location).thenAccept { moved ->
            if (!moved) {
                sender.sendMessage(TextUtils.mm("<red>Не удалось сохранить координаты портала.", true))
                return@thenAccept
            }
            val yaw = originPortalMoveYaw(id, location.yaw)
            sender.sendMessage(
                TextUtils.mm(
                    "<green>Портал <white>${id.key}<green> перемещён на <white>%.3f %.3f %.3f <green>(yaw %.1f).".format(
                        Locale.ROOT, location.x, location.y, location.z, yaw,
                    ),
                    true,
                ),
            )
        }
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> {
        if (sender !is Player || !sender.hasPermission(ADMIN_PERMISSION)) return emptyList()
        return when (args.size) {
            1 -> listOf("move").originTabComplete(args[0])
            2 -> if (args[0].equals("move", ignoreCase = true)) {
                OriginPortalId.entries.map { it.key }.originTabComplete(args[1])
            } else {
                emptyList()
            }
            else -> emptyList()
        }
    }

    private const val ADMIN_PERMISSION = "arc.origin.portals.admin"
}
