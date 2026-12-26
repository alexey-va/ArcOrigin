package ru.arc.origin

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.event.UserDisconnectEvent
import com.github.retrooper.packetevents.netty.channel.ChannelHelper
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.protocol.player.User
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerClearTitles
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleSubtitle
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleText
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleTimes
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.warn
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Call once on Paper after the thrower's mug actually touches a character. */
internal class FairMugHit : AutoCloseable {
    private val warned = AtomicBoolean()
    private var closed = false
    private val titles = try {
        if (Bukkit.getPluginManager().isPluginEnabled("packetevents")) FairMugHitTitles(::report) else null
    } catch (failure: Exception) {
        report(failure)
        null
    }

    fun show(owner: Player) {
        if (closed || !owner.isOnline) return
        // Same private cue as a normal firearm hit, even when a banner occupies the crosshair.
        try {
            owner.playSound(owner.eyeLocation, Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, .64f, 1.65f)
        } catch (failure: Exception) {
            report(failure)
        }
        try {
            titles?.show(owner)
        } catch (failure: Exception) {
            report(failure)
        }
    }

    private fun report(failure: Throwable) {
        if (warned.compareAndSet(false, true)) warn("ORIGIN_FAIR phase=MUG_HIT_FEEDBACK_FAILED", failure)
    }

    override fun close() {
        if (closed) return
        closed = true
        titles?.close()
    }
}

/** PacketEvents is optional. Only title traffic and confirmed throws allocate connection state. */
private class FairMugHitTitles(private val report: (Throwable) -> Unit) :
    PacketListenerAbstract(PacketListenerPriority.MONITOR) {
    private val slots = ConcurrentHashMap<User, FairMugHitSlot>()
    @Volatile private var closed = false

    init {
        PacketEvents.getAPI().eventManager.registerListener(this)
    }

    private fun slot(user: User) = slots.computeIfAbsent(user) { FairMugHitSlot(it::sendPacketSilently) }

    fun show(owner: Player) {
        val user = PacketEvents.getAPI().playerManager.getUser(owner) ?: return
        val current = slot(user)
        val ping = owner.ping
        onChannel(user) { if (!closed && slots[user] === current) current.flash(ping) }
    }

    override fun onPacketSend(event: PacketSendEvent) {
        if (event.isCancelled) return
        val type = event.packetType
        if (type == PacketType.Play.Server.CLEAR_TITLES) {
            val current = slots[event.user] ?: return
            if (WrapperPlayServerClearTitles(event).reset) slots.remove(event.user) else current.clear()
            return
        }
        if (type != PacketType.Play.Server.SET_TITLE_TIMES && type != PacketType.Play.Server.SET_TITLE_TEXT &&
            type != PacketType.Play.Server.SET_TITLE_SUBTITLE) return
        val current = if (closed) slots[event.user] ?: return else slot(event.user)
        when (type) {
            PacketType.Play.Server.SET_TITLE_TIMES -> with(WrapperPlayServerSetTitleTimes(event)) {
                current.times(fadeInTicks, stayTicks, fadeOutTicks)
            }
            PacketType.Play.Server.SET_TITLE_TEXT -> current.title()
            PacketType.Play.Server.SET_TITLE_SUBTITLE -> current.subtitle(WrapperPlayServerSetTitleSubtitle(event).subtitle)
        }
    }

    override fun onUserDisconnect(event: UserDisconnectEvent) {
        slots.remove(event.user)
    }

    private fun onChannel(user: User, action: () -> Unit) = CompletableFuture.completedFuture(Unit).thenRunAsync(
        { if (ChannelHelper.isOpen(user.channel)) action() },
        { task -> ChannelHelper.runInEventLoop(user.channel, task) },
    ).whenComplete { _, failure -> if (failure != null) report(failure) }

    fun close() {
        closed = true
        val drains = slots.map { (user, current) ->
            onChannel(user) { if (slots[user] === current) current.release() }
        }
        CompletableFuture.allOf(*drains.toTypedArray()).whenComplete { _, _ ->
            PacketEvents.getAPI().eventManager.unregisterListener(this)
            slots.clear()
        }
    }
}

/** Channel-confined. Let the client fade the cross. Yield before the next foreign packet, never on a timer. */
internal class FairMugHitSlot(
    private val send: (PacketWrapper<*>) -> Unit,
    private val now: () -> Long = System::nanoTime,
) {
    private data class Times(val fadeIn: Int = 10, val stay: Int = 70, val fadeOut: Int = 20) {
        val duration = (fadeIn.toLong() + stay + fadeOut) * TICK_NS
    }

    private var saved = Times()
    private var titleEnd: Long? = null
    private var pendingSubtitle = false
    private var markerEnd: Long? = null

    fun flash(ping: Int) {
        val time = now()
        val grace = 2 * TICK_NS + ping.coerceIn(0, 500) * 500_000L
        if (pendingSubtitle || titleEnd?.let { time - it < grace } == true) return
        send(WrapperPlayServerSetTitleTimes(0, 3, 1))
        markerEnd = time + 4 * TICK_NS + grace
        send(WrapperPlayServerSetTitleText(CROSS))
    }

    fun release(replacesTimes: Boolean = false) {
        val end = markerEnd ?: return
        markerEnd = null
        // Changing times restarts a visible title. Retire only our own still-visible glyph first.
        if (now() - end < 0) send(WrapperPlayServerClearTitles(false))
        if (!replacesTimes) send(WrapperPlayServerSetTitleTimes(saved.fadeIn, saved.stay, saved.fadeOut))
    }

    fun times(fadeIn: Int, stay: Int, fadeOut: Int) {
        release(replacesTimes = fadeIn >= 0 && stay >= 0 && fadeOut >= 0)
        saved = Times(if (fadeIn < 0) saved.fadeIn else fadeIn, if (stay < 0) saved.stay else stay,
            if (fadeOut < 0) saved.fadeOut else fadeOut)
        val time = now()
        if (titleEnd?.let { time - it < 0 } == true) titleEnd = time + saved.duration
    }

    fun title() {
        release()
        pendingSubtitle = false
        titleEnd = now() + saved.duration
    }

    fun subtitle(text: Component) {
        release()
        pendingSubtitle = text != Component.empty() && titleEnd?.let { now() - it < 0 } != true
    }

    fun clear() {
        release()
        titleEnd = null
        pendingSubtitle = false
    }

    private companion object {
        const val TICK_NS = 50_000_000L
        val CROSS = Component.text("×", NamedTextColor.WHITE).font(Key.key("arc:hit_marker"))
            .shadowColor(ShadowColor.none()).decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false)
    }
}
