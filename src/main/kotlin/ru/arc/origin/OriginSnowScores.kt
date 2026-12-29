package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** A public figure can have a moving head without a native carrier. Null retires that exact incarnation. */
internal class SnowTarget(
    val key: Any,
    val carrier: LivingEntity? = null,
    val player: Player? = null,
    val crown: () -> Location?,
)

internal data class SnowContact(val distance: Double, val target: SnowTarget)

internal fun Player.canPlaySnow(world: World) = this.world === world && isOnline && !isDead &&
    gameMode != GameMode.SPECTATOR && !hasMetadata("NPC") && canGreetPublicly(this) &&
    Bukkit.getPlayer(uniqueId) === this

internal fun snowHitsLabel(hits: Int): Component =
    Component.text(hits.toString(), TextColor.color(0xF5FDFF), TextDecoration.BOLD)
        .append(Component.text(" ❄", TextColor.color(0x76DBFF)).decoration(TextDecoration.BOLD, false))

/** Vanilla draws the vignette and thaws it automatically. Never enter the fully frozen damage state. */
internal fun snowChill(hits: Int, maximum: Int): Int =
    ((maximum - 4).coerceAtLeast(0) * hits.coerceIn(0, 5)) / 5

internal class OriginSnowScores(private val displays: PaperPacketDisplays) : AutoCloseable {
    private class Score(val target: SnowTarget, val label: PacketTextDisplay, val lift: Float) {
        var count = 0
        var expires = 0L
        var pulse = 0
        var chill = 0
        var prior = 0

        fun size(scale: Float) {
            label.transformation = Transformation(Vector3f(0f, lift, 0f), Quaternionf(), Vector3f(scale), Quaternionf())
        }

        fun close() {
            label.remove()
            val player = target.player ?: return
            // Do not remove another source of frost.
            if (chill > 0 && player.isOnline && player.freezeTicks in 1..chill) {
                player.freezeTicks = (prior - (chill - player.freezeTicks)).coerceAtLeast(0)
            }
        }
    }

    private val scores = mutableMapOf<Any, Score>()

    private fun open(target: SnowTarget, at: Location): Score {
        val label = displays.spawnText(at, Component.empty())
        try {
            label.billboard = Display.Billboard.VERTICAL
            label.brightness = ORIGIN_TEXT_LIGHT
            label.isShadowed = true
            label.backgroundColor = Color.fromARGB(148, 14, 42, 63)
            label.viewRange = 30f / 64f
            label.teleportDuration = 1
            label.interpolationDuration = 2
            label.pauseWhenNotObserved = false
            val body = target.carrier
            when (body) {
                is Player -> label.attachTo(body)
                null -> Unit
                else -> label.attachTo(body, Vector(.0, body.height, .0))
            }
            // Leave room for the player's two native rows or the NPC's profession and name.
            val lift = when {
                target.player != null -> .96f
                target.key is OriginSantaScene -> .26f
                else -> 1.05f
            }
            return Score(target, label, lift)
        } catch (failure: Exception) {
            label.remove()
            throw failure
        }
    }

    fun hit(target: SnowTarget, now: Long) {
        val at = target.crown() ?: return
        val old = scores[target.key]
        val current = old?.takeIf { it.expires > now && it.target.player === target.player }
        if (old != null && (current == null || old.target.carrier !== target.carrier || old.target.crown() == null)) {
            scores.remove(target.key)?.close()
        }
        // The same Citizens actor can appear as its native player or as articulated parts.
        val score = scores.getOrPut(target.key) { open(target, at).also { it.count = current?.count ?: 0 } }
        score.count++
        score.expires = now + 30_000L
        score.label.text(snowHitsLabel(score.count))
        score.size(1.23f)
        score.pulse = 4
        val player = target.player ?: return
        val chill = snowChill(score.count, player.maxFreezeTicks)
        val actual = player.freezeTicks
        if (actual < chill) {
            score.prior = if (actual > score.chill) actual else (score.prior - (score.chill - actual)).coerceAtLeast(0)
            player.freezeTicks = chill
            score.chill = chill
        }
    }

    fun tick(now: Long) {
        scores.values.removeIf { score ->
            val at = score.target.crown()
            if (now >= score.expires || at == null) {
                score.close()
                true
            } else {
                if (score.target.carrier == null) score.label.teleport(at)
                if (score.pulse > 0 && --score.pulse == 0) score.size(.97f)
                if (score.chill > 0) {
                    val actual = score.target.player?.freezeTicks ?: 0
                    if (actual !in 1..score.chill) {
                        score.chill = 0
                        score.prior = 0
                    } else {
                        score.prior = (score.prior - (score.chill - actual)).coerceAtLeast(0)
                        score.chill = actual
                    }
                }
                false
            }
        }
    }

    fun leave(id: UUID) { scores.remove(id)?.close() }

    override fun close() {
        scores.values.forEach { it.close() }
        scores.clear()
    }
}
