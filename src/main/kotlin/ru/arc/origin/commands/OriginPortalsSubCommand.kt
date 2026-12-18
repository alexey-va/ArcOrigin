package ru.arc.origin.commands

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.origin.OriginPortalId
import ru.arc.origin.OriginPortalEnterResult
import ru.arc.origin.OriginPortalsModule
import ru.arc.origin.originPortalMoveYaw
import ru.arc.util.TextUtils
import java.util.Locale

/** `/arc originportals move <portal>` is administrative; the explicit enter action is public. */
object OriginPortalsSubCommand : OriginCommandHandler {
    const val USAGE = "/arc originportals <enter islands|move <survival|mining|vanilla|gallery_exit|islands|furniture_entry|adventure_guild|casino|farm|mine|lumbermill>>"

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = sender as? Player ?: run {
            sender.sendMessage(TextUtils.mm("<red>Эта команда доступна только игрокам.", true))
            return true
        }
        if (args.size == 2 && args[0].equals("enter", ignoreCase = true)) {
            val id = OriginPortalId.parse(args[1])
            if (id != OriginPortalId.SLIMEFUN) {
                sender.sendMessage(TextUtils.mm("<white></white> <red>Эта команда открывает только портал «Острова»."))
                return true
            }
            val result = OriginPortalsModule.enter(id, player)
            when (result) {
                OriginPortalEnterResult.REQUESTED -> Unit
                OriginPortalEnterResult.PORTAL_DISABLED -> sender.sendMessage(
                    TextUtils.mm("<white></white> <red>Портал «Острова» пока закрыт."),
                )
                OriginPortalEnterResult.WRONG_WORLD -> sender.sendMessage(
                    TextUtils.mm("<white></white> <red>Перейти на острова можно только из зала Origin."),
                )
                OriginPortalEnterResult.TOO_FAR -> sender.sendMessage(
                    TextUtils.mm("<white></white> <red>Подойдите ближе к порталу «Острова»."),
                )
                OriginPortalEnterResult.ALREADY_PENDING -> sender.sendMessage(
                    TextUtils.mm("<white></white> <yellow>Запрос перехода уже выполняется."),
                )
                OriginPortalEnterResult.COOLDOWN -> sender.sendMessage(
                    TextUtils.mm("<white></white> <yellow>Подождите немного перед повторным запросом перехода."),
                )
                OriginPortalEnterResult.TRANSFER_UNAVAILABLE -> sender.sendMessage(
                    TextUtils.mm("<white></white> <red>Не удалось отправить запрос на переход. Попробуйте позже."),
                )
                OriginPortalEnterResult.UNSUPPORTED_DESTINATION -> sender.sendMessage(
                    TextUtils.mm("<white></white> <red>Этот портал не поддерживает переход на другой сервер."),
                )
            }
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
                "<green>Портал <white>${id.commandKey}<green> перемещён на <white>%.3f %.3f %.3f <green>(yaw %.1f).".format(Locale.ROOT,
                    location.x,
                    location.y,
                    location.z,
                    yaw,
                ),
                true,
            ),
        )
        }
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> =
        if (sender !is Player) emptyList() else when (args.size) {
            1 -> buildList {
                add("enter")
                if (sender.hasPermission(ADMIN_PERMISSION)) add("move")
            }.originTabComplete(args[0])
            2 -> when {
                args[0].equals("move", ignoreCase = true) && sender.hasPermission(ADMIN_PERMISSION) ->
                    OriginPortalId.entries.map { it.commandKey }.originTabComplete(args[1])
                args[0].equals("enter", ignoreCase = true) -> listOf(OriginPortalId.SLIMEFUN.commandKey).originTabComplete(args[1])
                else -> emptyList()
            }
            else -> emptyList()
        }

    fun isPublicAction(args: Array<String>): Boolean =
        args.size == 2 && args[0].equals("enter", ignoreCase = true) &&
            OriginPortalId.SLIMEFUN.matchesCommandKey(args[1])

    private const val ADMIN_PERMISSION = "arc.origin.portals.admin"
}
