package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays

internal data class GuideGreetingSettings(
    val range: Double = 11.5,
    val cooldownTicks: Int = 64,
    val reminderTicks: Int = 240,
    val bubbleTicks: Int = 60,
    val bubbleHeight: Double = 4.18,
    val line: String = "Привет! В какой мир?",
)

/** One physical wave for a group of arrivals. Only those arrivals receive the invitation. */
internal class OriginGuideGreeting(private val visibleTo: (Player) -> Boolean) : AutoCloseable {
    private val visits = mutableMapOf<Player, Long>()
    private val readers = mutableSetOf<Player>()
    private var clock = 0L
    private var readingUntil = 0L
    private var bubble: OriginSpeechBubble? = null
    private var group: PacketDisplayAudienceGroup? = null

    val displayCount get() = if (bubble?.visible == true) 2 else 0

    fun advance() {
        clock += OriginArtisan.FRAME
        if (clock >= readingUntil && readers.isNotEmpty()) clearBubble()
    }

    fun present(player: Player) = player in visits

    fun scan(
        actor: LivingEntity, at: Location, audience: Set<Player>, wavingTo: Player?,
        ready: Boolean, settings: GuideGreetingSettings,
    ): Player? {
        val range2 = settings.range * settings.range
        val exit = settings.range + 1.5
        fun here(player: Player) = player.isOnline && !player.isDead && player.world === at.world &&
            player.gameMode != GameMode.SPECTATOR && canGreetPublicly(player)
        fun visible(player: Player) = visibleTo(player) && actor.isTrackedBy(player) && player.hasLineOfSight(actor)
        visits.keys.removeIf {
            it !in audience || !here(it) || it.location.distanceSquared(at) > exit * exit ||
                ((it === wavingTo || it in readers) && !visible(it))
        }
        readers.retainAll(visits.keys)
        if (!ready) return null

        // A player arriving during a click, a turn or cooldown stays eligible on the next scan.
        // Never keep a queue of players who may already have left the square.
        var target: Player? = null
        var priority = -1
        var nearest = range2
        for (player in audience) {
            val reminder = visits[player]
            if ((reminder != null && clock < reminder) || !here(player)) continue
            val distance = player.location.distanceSquared(at)
            if (distance > range2 || !visible(player)) continue
            if (reminder == null) readers += player
            val rank = when {
                reminder != null -> 0
                player.isGuideNewcomer() -> 2
                else -> 1
            }
            if (rank > priority || rank == priority && distance < nearest) {
                target = player
                priority = rank
                nearest = distance
            }
        }
        if (target == null) return null
        if (readers.isNotEmpty()) {
            readingUntil = clock + settings.bubbleTicks
            for (player in readers) visits[player] = clock + settings.reminderTicks
        } else {
            // A single, silent second wave for anyone still looking for a world.
            visits.replaceAll { _, due -> if (due <= clock) Long.MAX_VALUE else due }
        }
        return target
    }

    fun show(renderer: PaperPacketDisplays, feet: JobPoint, world: World, settings: GuideGreetingSettings) {
        try {
            if (readers.isEmpty()) {
                if (bubble != null) clearBubble()
                return
            }
            val current = bubble
            if (current == null) {
                val recipients = renderer.createAudienceGroup { it in readers && visibleTo(it) }
                group = recipients
                val anchor = feet.offset(dy = settings.bubbleHeight).inWorld(world)
                // The world guide is read from the arrival point, about ten blocks away.
                val speech = OriginSpeechBubble(renderer, anchor, recipients, magnification = 2.1f)
                bubble = speech
                speech.say(settings.line, settings.bubbleTicks)
            } else {
                repeat(OriginArtisan.FRAME) { current.tick() }
                if (!current.visible) clearBubble()
            }
        } catch (failure: Exception) {
            clearBubble()
            warn("ORIGIN_SCENE phase=GUIDE_BUBBLE_FAILED", failure)
        }
    }

    fun dismiss(player: Player) {
        visits[player] = Long.MAX_VALUE
        if (readers.remove(player) && readers.isEmpty()) clearBubble()
    }

    fun forget(player: Player) {
        visits.remove(player)
        if (readers.remove(player) && readers.isEmpty()) clearBubble()
    }

    private fun clearBubble() {
        readers.clear()
        val previous = bubble
        bubble = null
        val audience = group
        group = null
        try {
            try { previous?.close() } finally { audience?.close() }
        } catch (failure: Exception) {
            warn("ORIGIN_SCENE phase=GUIDE_BUBBLE_RELEASE_FAILED", failure)
        }
    }

    override fun close() {
        visits.clear()
        clearBubble()
    }
}
