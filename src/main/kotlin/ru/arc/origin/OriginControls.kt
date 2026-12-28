package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration

internal fun originControl(key: String, fallback: String, glyph: Char): Component {
    val icon = Component.text(glyph, NamedTextColor.WHITE).font(Style.DEFAULT_FONT)
        .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false)
    return Component.translatable("arc.ui.control.$key", fallback, icon)
}

internal val originRightClick = originControl("rmb", "ПКМ", '\uE53C')
internal val originShift = originControl("shift", "Shift", '\uE53D')
