package ru.arc.origin

import net.kyori.adventure.bossbar.BossBar
import org.bukkit.entity.Player
import java.util.UUID

/** A private bar survives competing action bars and follows the actual, hit-adjusted deadline. */
internal class PilloryCountdowns(private val settings: PillorySettings) : AutoCloseable {
    private class View(val player: Player, val duration: Long, val bar: BossBar) {
        var seconds = -1L
        var kind: PilloryKind? = null
    }

    private val views = mutableMapOf<UUID, View>()

    fun show(player: Player, record: PillorySentence, now: Long) {
        if (views[record.id]?.player !== player) remove(record.id)
        val view = views.getOrPut(record.id) {
            val title = settings.line("timer", player.locale().language, record, now)
            val bar = BossBar.bossBar(title, 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS)
            player.sendMessage(title)
            player.showBossBar(bar)
            View(player, (record.until - now).coerceAtLeast(1), bar)
        }
        val remaining = (record.until - now).coerceAtLeast(0)
        val seconds = (remaining + 999) / 1000
        if (view.seconds == seconds && view.kind == record.kind) return
        view.seconds = seconds
        view.kind = record.kind
        view.bar.name(settings.line("timer", player.locale().language, record, now))
        view.bar.progress((remaining.toFloat() / view.duration).coerceIn(0f, 1f))
    }

    fun remove(id: UUID) {
        views.remove(id)?.let { it.player.hideBossBar(it.bar) }
    }

    override fun close() = views.keys.toList().forEach(::remove)
}
