package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal fun originEntryButton(id: String, label: String, color: Int = 0xFFFFFF, action: () -> Unit = {}) =
    PaperDialogButton(
        id = PaperDialogActionId.of(id), label = waiterText(label, TextColor.color(color)),
        width = 155, closeDialogBeforeAction = true, onClick = { action() },
    )

/** Every shift starts with a short instruction, comparable terms and the same primary action. */
internal fun originEntryBody(intro: String, rows: List<Pair<Component, Component>>, notes: List<String> = emptyList()) =
    buildList {
        add(PaperDialogBody(waiterText(intro), 310))
        add(DialogTables.body(rows, null, DialogTables.Frame.COMMON, 310, DialogTables.Columns.VALUE_WIDE))
        notes.forEach { add(PaperDialogBody(waiterText(it), 310)) }
    }

internal enum class OriginDeskJob(val code: String, val title: String, val instruction: String) {
    CHARMS("charms", "Зачарователь", "Справа зачаруй три вещи с помощью книг и лазурита. Слева напиши три книги пером. Нажми на готовую вещь или книгу, чтобы отдать заказ."),
    GUILD("guild", "Комплектовщик",
        "Выбери по списку три товара из шести.\nПодбери ленту по образцу и поставь печать."),
    MINTING("minting", "Чеканщик",
        "Выбери клеймо по заказу.\nДважды нажми на рычаг, когда бегунок\nв золотой зоне. Забери готовый знак."),
    WAITER("waiter", "Официант", "Прими заказ у гостя, приготовь и принеси блюдо. В конце вымой посуду."),
    WORKSHOP("workshop", "Мебельщик", "Выбери чертёж и собери мебель у свободного верстака. Материалы уже в мастерской."),
}

internal fun originDeskScreen(
    job: OriginDeskJob, working: Boolean, policy: OriginSideJobRewardPolicy,
    activate: () -> Unit, secondary: () -> Unit = {}, minutes: Long = 10L, furnitureShop: (() -> Unit)? = null,
    packed: Boolean = true,
): PaperDialogScreen {
    val station = when (job) {
        OriginDeskJob.GUILD -> "Верстак Криса у книжных полок"
        OriginDeskJob.MINTING -> "Стол Стеллы у окон"
        else -> null
    }
    val endless = job == OriginDeskJob.CHARMS || station != null
    val craft = job == OriginDeskJob.WORKSHOP
    val title = waiterText("Смена · ${job.title}", TextColor.color(0xFFB277))
    val finishColor = if (station == null) 0xFF8275 else 0x9BD48D
    val primary = when {
        working && endless -> originEntryButton("${job.code}_finish", "Закончить смену", finishColor, activate)
        working -> originEntryButton("waiter_continue", "Моя смена", 0x9BD48D, activate)
        else -> originEntryButton("${job.code}_start", "Выйти на смену", 0x9BD48D, activate)
    }
    val other = when (job) {
        OriginDeskJob.CHARMS -> originEntryButton("charms_catalog", "Каталог чар", action = secondary)
        OriginDeskJob.MINTING -> originEntryButton("minting_professions", "Профессии", action = secondary)
        OriginDeskJob.WAITER -> originEntryButton("waiter_deposit", "Сдать продукты", action = secondary)
        OriginDeskJob.WORKSHOP -> furnitureShop?.let { originEntryButton("workshop_shop", "Магазин мебели", action = it) }
        OriginDeskJob.GUILD -> null
    } ?: originEntryButton("desk_later", "Не сейчас")
    if (station != null) {
        val guild = GuildLayout(packed)
        val details = guild.panel(
            waiterText(station, TextColor.color(0xFFB277)),
            waiterText(job.instruction),
            Component.empty(),
            waiterText("Смена без таймера · ").append(waiterText("${policy.rewardPerOrder}💰", TextColor.color(0x9BD48D)))
                .append(waiterText(" за заказ")),
            waiterText("Общий лимит — ${policy.dailyOrderLimit} заказов в день."),
            waiterText("Дальше — тренировка без оплаты."),
        )
        val controls = originRightClick.append(waiterText(" по предмету     "))
            .append(originControl("f", "F", '\uE5B5')).append(waiterText(" — выход и расчёт"))
        return PaperDialogScreen(
            id = "shift.${job.code}", title = guild.heading(title), externalTitle = title,
            body = listOf(details, PaperDialogBody(controls, GUILD_PANEL_WIDTH)),
            buttons = listOf(
                guild.icon(primary, if (working) 0xF9060 else 0xF9073, 143),
                guild.icon(other, if (job == OriginDeskJob.MINTING) GUILD_PROFESSIONS_ICON else 0xF9063, 143),
            ),
            columns = 2,
        )
    }
    val rows = listOf(
        waiterText("Смена") to waiterText(when {
            endless -> "До выхода · F"
            craft -> "Одна сборка"
            else -> "$minutes мин"
        }),
        waiterText(if (craft) "Подарок" else "За заказ") to waiterText(
            if (craft) "Случайная мебель" else "${policy.rewardPerOrder}💰", TextColor.color(0x9BD48D)),
    )
    val notes = when {
        endless -> listOf("ЛКМ или ПКМ по подсвеченным деталям. Заказы идут один за другим.",
            "Общий лимит — ${policy.dailyOrderLimit} заказов в день. Дальше можно тренироваться бесплатно.")
        craft -> listOf("Собирать с подарком можно раз в сутки.")
        else -> listOf("Оплата при завершении смены. Общий лимит — ${policy.dailyOrderLimit} заказов в день.")
    }
    return PaperDialogScreen(id = "shift.${job.code}", title = title, body = originEntryBody(job.instruction, rows, notes),
        buttons = listOf(primary, other), columns = 2)
}

// A pack applied by the proxy may have no status yet on this backend.
internal fun Player.hasGuildPack() = when (resourcePackStatus) {
    Status.SUCCESSFULLY_LOADED -> true
    null -> hasPermission("arc.apply-rp")
    else -> false
}

private const val GUILD_PROFESSIONS_ICON = 0x10A017
private const val GUILD_PANEL_WIDTH = 300

private class GuildLayout(packed: Boolean) {
    private val theme = if (packed) DialogDecoration.library() else null

    fun heading(title: Component): Component {
        if (theme == null) return title
        val label = DialogHeading.H3.apply(title.color(NamedTextColor.WHITE))
        val heading = theme.headingBody(label, 248, DialogDecoration.HeadingStyle.DIAMOND)
        // The native header centres the title together with a 10 px gap and the 20 px warning button.
        return DialogTextLayout.spacing.padding(30).append(heading.text)
    }

    fun panel(vararg lines: Component): PaperDialogBody {
        if (theme == null) return PaperDialogBody(Component.join(JoinConfiguration.newlines(), *lines), GUILD_PANEL_WIDTH)
        return DialogTables.filledBody(
            lines.map { listOf(it) }, null, GUILD_PANEL_WIDTH, listOf(1), DialogTables.PanelSkin.NAVY,
        )
    }

    fun icon(button: PaperDialogButton, point: Int, width: Int): PaperDialogButton {
        val label = theme?.iconButtonLabel(button.label, width, point) ?: button.label
        return button.copy(label = label, width = width)
    }
}

internal fun originGuildScreen(packed: Boolean = true, select: (String) -> Unit): PaperDialogScreen {
    val guild = GuildLayout(packed)
    fun service(id: String, label: String, icon: Int) =
        guild.icon(originEntryButton("guild_$id", label) { select(id) }, icon, 182)
    val gold = TextColor.color(0xF4D87A)
    val amber = TextColor.color(0xFFB277)
    val title = waiterText("Гильдия работ", amber)
    val info = guild.panel(
        waiterText("Положи товар в лоток у покупателя."),
        waiterText("Закрой окно", gold).append(waiterText(", чтобы продать товар.")),
        waiterText("Для отмены нажми ").append(waiterText("«Забрать всё»", gold)).append(waiterText(" до закрытия.")),
        Component.empty(),
        waiterText("Выбери профессию", amber).append(waiterText(". За работу по ней")),
        waiterText("ты получишь монеты и опыт."),
    )
    return PaperDialogScreen(
        id = "guild.directory", title = guild.heading(title), externalTitle = title, body = listOf(info),
        buttons = listOf(
            service("deposit", "Продать ресурсы", 0x10A01E),
            service("professions", "Устроиться на работу", GUILD_PROFESSIONS_ICON),
            service("shop", "Лавка усилений", 0x10A013),
        ),
        columns = 1,
    )
}
