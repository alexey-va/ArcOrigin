package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player

internal const val PAPER_CHARGE_STEPS = 12

private val englishRightClick = originControl("rmb", "RMB", '\uE53C')
private val paperMeters = List(PAPER_CHARGE_STEPS + 1) { filled ->
    val color = if (filled == PAPER_CHARGE_STEPS) 0xA6ED88 else 0x65E1D1
    Component.text("▌".repeat(filled), TextColor.color(color))
        .append(Component.text("▌".repeat(PAPER_CHARGE_STEPS - filled), TextColor.color(0x61778B)))
}

internal fun paperHoldHint(player: Player, aimAway: Boolean = false): Component {
    val button = if (player.locale().language == "en") englishRightClick else originRightClick
    val hint = if (aimAway) snowHint("Зажми, глядя в воздух", "Hold while aiming at open air", player)
        else snowHint("Держи дольше — бросишь дальше", "Hold longer to throw farther", player)
    return button.appendSpace().append(hint)
}

internal fun paperChargeHint(player: Player, step: Int): Component =
    snowHint("Сила", "Power", player).appendSpace().append(paperMeters[step.coerceIn(paperMeters.indices)])
