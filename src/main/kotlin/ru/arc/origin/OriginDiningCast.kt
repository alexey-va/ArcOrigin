package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.core.LifecycleTaskScope
import ru.arc.logging.ArcLogging.warn
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/** A gesture borrows the visible body. The table, conversation or shift still owns all game state. */
internal data class DiningCue(
    val motion: DiningMotion, val start: Int, val ticks: Int, val owner: UUID? = null,
    val plate: JobPoint? = null, val dish: String = "",
) {
    fun key(now: Int) = ((now - start).coerceIn(0, ticks) * GESTURE_TICKS) / ticks
}

/** One clock for the room. A seat is usable only while its original Citizens passenger stays mounted. */
internal class OriginDiningCast(
    private val config: OriginDiningLifeConfig, private val item: (DiningProp) -> ItemStack?,
) : AutoCloseable {
    private class Seat(val at: OriginDiningPoint, val marker: ArmorStand) {
        var body: DiningGuestBody? = null
        var retry = 0
        fun retire() {
            val current = body
            body = null
            current?.close()
        }
    }

    private val seats = mutableMapOf<Int, Seat>()
    private var now = 0
    private val enabled get() = config.guestRange > .0 && config.guests.isNotEmpty()

    fun start(tasks: LifecycleTaskScope, available: (Int) -> Boolean) {
        if (enabled) tasks.runTimer(2L, 2L) { tick(available) }
    }

    fun seated(id: Int, at: OriginDiningPoint, marker: ArmorStand) {
        if (enabled && id in config.guests) seats.put(id, Seat(at, marker))?.retire()
    }

    fun unseat(id: Int) { seats.remove(id)?.retire() }

    fun play(id: Int, motion: DiningMotion, owner: UUID? = null, ticks: Int = config.gestureTicks,
             plate: JobPoint? = null, dish: String = "") {
        val body = seats[id]?.body ?: return
        body.cue = DiningCue(motion, now, ticks.coerceAtLeast(2), owner, plate, dish)
    }

    fun stop(id: Int, owner: UUID? = null) {
        val body = seats[id]?.body ?: return
        if (owner == null || body.cue?.owner == owner) body.cue = null
    }

    fun head(diner: FairMugDiner, viewer: Player?) = seats[diner.id]?.body?.takeIf {
        it.actor === diner.actor && (viewer == null || it.shownTo(viewer))
    }?.head

    fun forget(viewer: Player) = seats.values.forEach { it.body?.forget(viewer) }

    fun pairing(viewer: Player, actor: Player, tasks: LifecycleTaskScope) {
        val seat = seats.values.firstOrNull { it.body?.actor === actor } ?: return
        val body = seat.body ?: return
        if (body.pairing(viewer)) tasks.runLater(1L) {
            if (seat.body === body) body.refresh(viewer)
        }
    }

    private fun tick(available: (Int) -> Boolean) {
        now += 2
        if (seats.isEmpty()) return
        val scan = now % 8 == 0
        val viewers = if (scan) Bukkit.getOnlinePlayers().filter {
            !it.isDead && it.world.name == OriginDiningLayout.WORLD && !it.hasMetadata("NPC")
        } else null
        for ((id, seat) in seats) {
            if (seat.body == null && (viewers.isNullOrEmpty() || now < seat.retry)) continue
            try {
                val body = seat.body
                if (body != null) {
                    if (body.actor.isValid && body.actor.vehicle === seat.marker &&
                        (viewers == null || passenger(id, seat) === body.actor && body.reconcile(viewers))) {
                        body.update(now, available)
                    } else seat.retire()
                    continue
                }
                val at = seat.at
                val range = config.guestRange
                if (viewers == null || viewers.none { it.location.jobPoint().near(JobPoint(at.x, at.y, at.z), range) }) continue
                val actor = passenger(id, seat) ?: continue
                if (viewers.none { watching(it, actor, at, range) } ||
                    !Bukkit.getPluginManager().isPluginEnabled("packetevents")) continue
                val style = config.guests.getValue(id)
                val mug = if (style.tankard) item(config.mug)?.let { stack -> { stack } } else null
                val fork = if (config.fork.item.isBlank()) null else originModel(config.fork.item).let { stack -> { stack } }
                val front = OriginDiningLayout.centeredDishPoint(at, 1.0, .0).inWorld(actor.world)
                val covered = actor.world.isChunkLoaded(front.blockX shr 4, front.blockZ shr 4) && front.block.type.isOccluding
                val rig = DiningGuestRig(id, at, config, actorHead(actor), style.hat?.resolve(), mug, fork, covered)
                val guest = DiningGuestBody(actor, rig, now)
                seat.body = guest
                // The first complete frame is ready before the native mesh can be concealed.
                guest.update(now, available)
                if (!guest.reconcile(viewers)) seat.retire()
            } catch (failure: Exception) {
                seat.retire()
                seat.retry = now + 200
                warn("ORIGIN_DINING phase=GUEST_MODEL_FAILED npc={}", id, failure)
            }
        }
    }

    private fun passenger(id: Int, seat: Seat): Player? {
        if (!seat.marker.isValid) return null
        val npc = diningActor(id) ?: return null
        if (npc.uniqueId != config.guests.getValue(id).uuid) return null
        val actor = npc.entity as? Player ?: return null
        return actor.takeIf { it.uniqueId == npc.minecraftUniqueId && it.isValid && !it.isDead &&
            it.vehicle === seat.marker && it.isVisibleByDefault && !it.isInvisible }
    }

    override fun close() {
        seats.values.forEach(Seat::retire)
        seats.clear()
    }
}

private fun watching(viewer: Player, actor: Player, seat: OriginDiningPoint, range: Double) =
    viewer.world === actor.world && viewer.location.jobPoint().near(JobPoint(seat.x, seat.y, seat.z), range) &&
        actor.isTrackedBy(viewer) && viewer.canSee(actor)

/** Keep the mounted target and its hitbox. Nearby viewers see the outline on the seated figure. */
private class DiningGuestBody(val actor: Player, private val rig: DiningGuestRig, now: Int) : AutoCloseable {
    private val config = rig.config
    private val viewers = mutableSetOf<Player>()
    private val displays = ArcOriginPlugin.instance.propDisplays()
    private val tracking = OriginScribeTracking(actor.entityId)
    private val outline = OriginFigureOutline(displays, actor.world, 2, grouped = true, visible = ::shownTo)
    private val audience by lazy { displays.createAudienceGroup { shownTo(it) && it !in outline } }
    private val model = OriginJobScene(displays, actor.world, 2, displayRange = 32f / 64f,
        poseAt = OriginFigurePoses(displays)::part, audienceAt = { audience })
    private val idle = OriginJobDeck(if (rig.style.tankard) listOf(DiningMotion.SIP, DiningMotion.TOAST, DiningMotion.PONDER)
        else listOf(DiningMotion.WIPE, DiningMotion.PONDER, DiningMotion.LISTEN))
    private var next = now + (16..config.guestRest.first.coerceAtLeast(16)).random()
    private var yaw = .0
    private var pitch = .0
    private var resting = false
    var cue: DiningCue? = null
    val head get() = model.parts.firstOrNull { it.key == "head" }

    fun update(now: Int, available: (Int) -> Boolean) {
        if (cue?.key(now) == GESTURE_TICKS) {
            cue = null
            next = now + config.guestRest.random()
        }
        if (cue == null && now >= next) {
            if (available(rig.id)) cue = DiningCue(idle.draw(), now, config.gestureTicks)
            else next = now + 20
        }
        val action = cue
        // Ease the chair-relative gaze across the yaw seam without rotating the legs.
        val turn = Math.IEEEremainder((actor.yaw - rig.seat.yaw).toDouble(), 360.0).coerceIn(-84.0, 84.0)
        val tilt = actor.pitch.toDouble().coerceIn(-32.0, 40.0)
        val dy = (turn - yaw).coerceIn(-12.0, 12.0)
        val dp = (tilt - pitch).coerceIn(-9.0, 9.0)
        if (resting && action == null && dy == .0 && dp == .0) return
        yaw += dy
        pitch += dp
        val direction = rig.heading - Math.toRadians(yaw)
        val look = rig.eyes.offset(sin(direction), -kotlin.math.tan(Math.toRadians(pitch)) - .035, cos(direction))
        model.show(rig.frame(action?.motion ?: DiningMotion.REST, action?.key(now) ?: 0, look, yaw * .39,
            action?.plate, action?.dish.orEmpty()))
        outline.show(model.parts)
        resting = action == null
    }

    fun reconcile(online: List<Player>): Boolean {
        for (viewer in viewers.toList()) {
            if (viewer !in online || !watching(viewer, actor, rig.seat, config.guestRange + 2.0) || !tracking.selected(viewer)) {
                viewers.remove(viewer)
                try { tracking.set(viewer, actor, false) } finally { outline.remove(viewer) }
            } else outline.update(viewer)
        }
        for (viewer in online) {
            if (viewer in viewers || !watching(viewer, actor, rig.seat, config.guestRange)) continue
            outline.bind(viewer, actor)
            if (tracking.set(viewer, actor, true)) viewers.add(viewer) else outline.remove(viewer)
        }
        return viewers.isNotEmpty()
    }

    fun shownTo(viewer: Player) = viewer in viewers && tracking.admitted(viewer)

    fun pairing(viewer: Player): Boolean {
        if (viewer !in viewers) return false
        tracking.pairing(viewer)
        return true
    }

    fun refresh(viewer: Player) {
        if (viewer in viewers && actor.isTrackedBy(viewer)) tracking.set(viewer, actor, true)
    }

    fun forget(viewer: Player) {
        viewers.remove(viewer)
        tracking.forget(viewer)
        outline.remove(viewer)
    }

    override fun close() {
        fun release(action: () -> Unit) {
            try { action() } catch (failure: Exception) {
                warn("ORIGIN_DINING phase=GUEST_MODEL_CLEANUP_FAILED npc={}", rig.id, failure)
            }
        }
        release(model::close)
        release { audience.close() }
        viewers.forEach { release { tracking.set(it, actor, false) } }
        viewers.clear()
        release(outline::close)
        release(tracking::close)
    }
}
