package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player

/** One non-stackable opportunity per occupied place. It never follows a sentence across seats. */
internal class PilloryReply(val player: Player, val thrower: Player, val item: PilloryThrow, now: Long) {
    val until = now + 5_000L
    private var refreshAt = now
    private var showingThrow = false
    private var showingSpeech = false
    var thrown = false
    var spoken = false

    fun hint(now: Long, canThrow: Boolean, canSpeak: Boolean) {
        if (showingThrow == canThrow && showingSpeech == canSpeak && now < refreshAt) return
        showingThrow = canThrow
        showingSpeech = canSpeak
        refreshAt = if (canThrow || canSpeak) now + 2_500L else until
        player.sendActionBar(pilloryReplyHint(player.locale().language == "en", canThrow, canSpeak))
    }

    fun clear() {
        if ((showingThrow || showingSpeech) && player.isOnline) player.sendActionBar(Component.empty())
    }
}

internal fun pilloryReplyHint(english: Boolean, throwBack: Boolean, speak: Boolean): Component {
    if (!throwBack && !speak) return Component.empty()
    val text = Component.text().color(TextColor.color(0xFFDA85))
    if (throwBack) {
        text.append(originControl("lmb", if (english) "LMB" else "ЛКМ", '\uE53B'))
            .append(Component.text(if (english) " Throw back" else " Бросить в ответ"))
    }
    if (throwBack && speak) text.append(Component.text("  ·  ", NamedTextColor.GRAY))
    if (speak) {
        text.append(originControl("f", "F", '\uE5B5'))
            .append(Component.text(if (english) " Talk back" else " Огрызнуться"))
    }
    return text.build()
}
