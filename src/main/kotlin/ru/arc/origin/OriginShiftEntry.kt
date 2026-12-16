package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import ru.arc.paper.menu.DialogTables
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
    GUILD("guild", "Комплектовщик", "Положи в посылку два товара из списка и поставь печать. Всё на столе перед Крисом."),
    WAITER("waiter", "Официант", "Прими заказ у гостя, приготовь и принеси блюдо. В конце вымой посуду."),
    WORKSHOP("workshop", "Мебельщик", "Выбери чертёж и собери мебель у свободного верстака. Материалы уже в мастерской."),
}

internal fun originDeskScreen(
    job: OriginDeskJob, working: Boolean, policy: OriginSideJobRewardPolicy,
    activate: () -> Unit, secondary: () -> Unit = {}, minutes: Long = 10L, furnitureShop: (() -> Unit)? = null,
): PaperDialogScreen {
    val endless = job == OriginDeskJob.CHARMS || job == OriginDeskJob.GUILD
    val craft = job == OriginDeskJob.WORKSHOP
    val title = waiterText("Смена · ${job.title}", TextColor.color(0xFFB277))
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
    val buttons = buildList {
        if (working && endless) add(originEntryButton("${job.code}_finish", "Закончить смену", 0xFF8275, activate))
        else if (working) add(originEntryButton("waiter_continue", "Моя смена", 0x9BD48D, activate))
        else add(originEntryButton("${job.code}_start", "Выйти на смену", 0x9BD48D, activate))
        val otherService = when (job) {
            OriginDeskJob.CHARMS -> originEntryButton("charms_catalog", "Каталог чар", action = secondary)
            OriginDeskJob.WAITER -> originEntryButton("waiter_deposit", "Сдать продукты", action = secondary)
            OriginDeskJob.WORKSHOP -> furnitureShop?.let { originEntryButton("workshop_shop", "Магазин мебели", action = it) }
            OriginDeskJob.GUILD -> null
        }
        add(otherService ?: originEntryButton("desk_later", "Не сейчас"))
    }
    return PaperDialogScreen(id = "shift.${job.code}", title = title, body = originEntryBody(job.instruction, rows, notes), buttons = buttons, columns = 2)
}

internal fun originGuildScreen(orders: Boolean, pottery: Boolean, select: (String) -> Unit): PaperDialogScreen {
    fun service(id: String, label: String, color: Int = 0xFFFFFF) =
        originEntryButton("guild_$id", label, color) { select(id) }
    return PaperDialogScreen(
        id = "guild.directory", title = waiterText("Гильдия работ", TextColor.color(0xFFB277)),
        body = listOf(PaperDialogBody(waiterText("Сдай ресурсы Григорию или выбери занятие. К рабочему месту тебя проведут огоньки."), 310)),
        buttons = buildList {
            add(service("deposit", "Сдать ресурсы", 0x9BD48D))
            add(service("professions", "Профессии", 0x9BD48D))
            if (orders) add(service("packages", "Посылки · Крис", 0xF4D87A))
            if (pottery) add(service("pottery", "Гончарная", 0xF4D87A))
            add(service("boosts", "Мои усиления"))
            add(service("shop", "Лавка Арины"))
        }, columns = 2,
    )
}
