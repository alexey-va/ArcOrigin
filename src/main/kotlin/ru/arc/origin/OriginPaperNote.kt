package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.origin.menu.OriginMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

private val messageId = PaperDialogInputId.of("note")

internal fun paperNoteScreen(
    initial: String, english: Boolean, packed: Boolean, save: (Player, String) -> Unit,
): PaperDialogScreen {
    fun text(ru: String, en: String) = Component.text(if (english) en else ru)
    val title = text("Записка на крыле", "A note on the wing").color(NamedTextColor.WHITE)
    val label = text("Сохранить записку", "Save note").color(TextColor.color(0x9BD48D))
    val action = if (packed) DialogDecoration.library().iconButtonLabel(label, 240, 0xF9060) ?: label else label
    return PaperDialogScreen(
        id = "fair.paper_plane", title = title,
        body = listOf(PaperDialogBody(text("Записку прочтёт тот, кто поймает самолётик.",
            "Whoever catches the plane can read your note.").color(TextColor.color(0xBCE7F4)), 276)),
        inputs = listOf(PaperDialogTextInput(messageId, text("Текст", "Note"), initial, 276, PAPER_NOTE_LENGTH)),
        buttons = listOf(PaperDialogButton(PaperDialogActionId.of("save_note"), action,
            width = 240, closeDialogBeforeAction = true, onClick = {
                val note = it.text(messageId)
                if (note != null) save(it.player, cleanPaperNote(note))
            })),
        exitButton = OriginMenus.closeButton,
    )
}

/** Split exactly one sheet only after the form has been accepted and its original hand rechecked. */
internal fun savePaperNote(player: Player, slot: Int, expected: ItemStack, text: String): Boolean {
    val bag = player.inventory
    if (bag.heldItemSlot != slot || !isOriginPlane(expected) || bag.itemInMainHand != expected) return false
    val note = cleanPaperNote(text)
    if (note == paperNote(expected)) return true
    val written = expected.asOne().apply { setPaperNote(note) }
    if (expected.amount > 1) {
        val empty = bag.firstEmpty()
        if (empty !in 0 until bag.storageContents.size) {
            player.sendActionBar(snowHint("Освободи ячейку для самолётика с запиской",
                "Free a slot for the plane with a note", player))
            return false
        }
        bag.setItem(empty, expected.clone().apply { amount-- })
    }
    bag.setItemInMainHand(written)
    return true
}
