package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Sound
import org.bukkit.World
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail

/** Borrow the existing public desk only while both player stations are vacant. No separate animation task. */
internal class OriginIrisScene(
    private val layout: OriginCharmsLayout,
    private val world: World,
    displays: PaperPacketDisplays,
    private val actor: OriginScribeActor = OriginScribeActor(
        world, displays, layout.frame, OriginMaster.IRIS.npcId, OriginMaster.IRIS.uuid, layout.iris.home,
    ),
) : AutoCloseable {
    private val settings = layout.iris
    private val sequence = OriginIrisSequence(layout.scribe, settings)
    private val center = layout.scribe.book.inWorld(world)
    private val sight = PaperVisualAudience(settings.range, settings.range, settings.range)
    private var started: Long? = null
    private var closedBook = false
    private var due = 0L
    private var checkAudience = 0L
    private var previousAge = -1

    private fun viewers() = world.getNearbyPlayers(center, settings.range) {
        !it.isDead && it.gameMode != GameMode.SPECTATOR && !it.hasMetadata("NPC") &&
            layout.contains(it.location.jobPoint()) && sight.detail(it, center, 1.25) != VisualDetail.HIDDEN
    }

    fun tick(now: Long, desk: OriginJobScene) {
        if (now < due) return
        try {
            if (now >= checkAudience) {
                checkAudience = now + 8
                if (viewers().isEmpty()) {
                    if (started != null) interrupt(now, desk)
                    due = now + 10
                    return
                }
            }
            if (started == null) {
                if (!actor.start()) {
                    due = now + 80
                    return
                }
                started = now
                previousAge = -1
            }
            val age = (now - checkNotNull(started)).toInt()
            val frame = sequence.frame(age, closedBook)
            if (!actor.show(frame.pose)) {
                interrupt(now, desk)
                return
            }
            desk.show(frame.parts)
            val current = age * IRIS_TICKS / settings.duration
            val crossing = (previousAge + 1)..current
            val sound = when {
                52 in crossing -> Sound.ITEM_INK_SAC_USE
                76 in crossing || 106 in crossing -> Sound.ITEM_BOOK_PAGE_TURN
                124 in crossing -> Sound.BLOCK_BARREL_OPEN
                166 in crossing -> Sound.BLOCK_COPPER_HIT
                250 in crossing -> Sound.BLOCK_CHISELED_BOOKSHELF_INSERT_ENCHANTED
                282 in crossing -> Sound.BLOCK_BARREL_CLOSE
                else -> null
            }
            if (sound != null) {
                val at = when {
                    52 in crossing -> layout.scribe.ink
                    124 in crossing || 282 in crossing -> layout.scribe.drawerPull(.0)
                    166 in crossing -> frame.parts.first { it.key == "iris-foot" }.at
                    else -> layout.scribe.book
                }.inWorld(world)
                for (viewer in viewers()) viewer.playSound(at, sound, .24f, 1.08f)
            }
            previousAge = current
            if (age >= settings.duration) {
                actor.close()
                started = null
                closedBook = true
                due = now + settings.cooldown
            }
        } catch (failure: Exception) {
            warn("ORIGIN_CHARMS phase=IRIS_STOPPED tick={}", now, failure)
            due = now + 200
            close()
            desk.show(layout.scribe.idle)
        }
    }

    fun interrupt(now: Long, desk: OriginJobScene) {
        due = now + 60
        checkAudience = 0L
        if (started == null && !closedBook) return
        close()
        desk.show(layout.scribe.idle)
    }

    override fun close() {
        started = null
        closedBook = false
        try {
            actor.close()
        } catch (failure: Exception) {
            warn("ORIGIN_CHARMS phase=IRIS_RESET_FAILED", failure)
        }
    }
}
