package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal fun pilloryPlaceDialog(
    settings: PillorySettings,
    record: PillorySentence,
    occupied: Set<PilloryKind>,
    language: String,
    now: Long,
    choose: (Player, PilloryKind) -> Unit,
): PaperDialogScreen {
    fun place(kind: PilloryKind) = settings.line(kind.id, language)
        .colorIfAbsent(NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false)

    // Native buttons always dispatch. Keep unavailable places in the read-only status panel.
    val unavailable = listOf(record.kind) + PilloryKind.entries.filter { it != record.kind && it in occupied }
    val status = unavailable.map { kind ->
        val label = if (kind == record.kind) {
            Component.text("✔ ", TextColor.color(0x9BD48D)).append(settings.line("place-current", language))
        } else settings.line("place-occupied", language).colorIfAbsent(TextColor.color(0xE8DFD2))
        label.decoration(TextDecoration.ITALIC, false) to place(kind)
    }
    return PaperDialogScreen(
        id = "pillory.place",
        title = Component.text(record.name, TextColor.color(0xFFB277))
            .append(Component.text(" · ", NamedTextColor.WHITE))
            .append(Component.text(record.remaining(now), TextColor.color(0xF4D87A)))
            .decoration(TextDecoration.ITALIC, false),
        body = listOf(DialogTables.factsBody(status, DialogTables.FactsLayout.ROWS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.COCOA, 210, 1, fitContent = true))),
        buttons = PilloryKind.entries.filterNot { it in unavailable }.map { kind ->
            PaperDialogButton(
                id = PaperDialogActionId.of("pillory_${kind.id}"),
                label = place(kind),
                width = 200,
                closeDialogBeforeAction = true,
                onClick = { choose(it.player, kind) },
            )
        },
    )
}
