package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.logging.ArcLogging.warn
import ru.arc.origin.OriginSantaGift.Status
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.SpatialInputProfile
import java.util.UUID
import java.util.concurrent.CancellationException

/** A gift can interrupt the wave. Recoil overlays either gesture without restarting or freezing it. */
internal class OriginSantaMotion {
    private var start = 0L
    private var greeting: OriginSantaPose? = null
    private var offering: OriginSantaPose? = null
    private var nextGreeting = 0L
    private var lastHit: Pair<Long, PilloryThrow>? = null

    fun wave(tick: Long, look: OriginSantaPose, cooldown: Int) {
        if (tick < nextGreeting || gesture(tick) != OriginSantaPose.REST) return
        start = tick
        greeting = look
        offering = null
        nextGreeting = tick + cooldown
    }

    fun offer(tick: Long) {
        if (offering != null && tick - start < OriginSantaPose.GIFT_TICKS) return
        offering = gesture(tick)
        greeting = null
        start = tick
        nextGreeting = maxOf(nextGreeting, tick + OriginSantaPose.GIFT_TICKS + 20)
    }

    fun hit(tick: Long, item: PilloryThrow) {
        lastHit = tick to item
    }

    fun pose(tick: Long): OriginSantaPose {
        val pose = gesture(tick)
        val (contact, item) = lastHit ?: return pose
        return pose.recoil(tick - contact, item)
    }

    private fun gesture(tick: Long): OriginSantaPose {
        val elapsed = (tick - start).coerceIn(0, 100).toInt()
        return offering?.let { OriginSantaPose.offer(elapsed, it) }
            ?: greeting?.let { OriginSantaPose.wave(elapsed, it) } ?: OriginSantaPose.REST
    }
}

internal fun canGreetPublicly(player: Player) =
    !player.isInvisible && !player.isSleeping && player.getMetadata("vanished").none { it.asBoolean() }

internal fun santaGiftLabel(claimed: Boolean, compact: Boolean = false): Component {
    if (compact) return if (claimed) Component.text("Подарок получен", NamedTextColor.AQUA)
        else originRightClick.append(Component.text(" · Забрать подарок", TextColor.color(0xFFDA85)))
    val title = if (claimed) "Подарок получен" else "Подарок Санты"
    val hint = if (claimed) Component.text("Завтра в 00:00 МСК") else {
        originRightClick.append(Component.text(" · Забрать"))
    }
    return Component.text().append(Component.text(title, TextColor.color(0xFFDA85), TextDecoration.BOLD))
        .appendNewline().append(hint.color(TextColor.color(0xEFFCFA))).build()
}

/** One personal prompt for the closest pile. Only the stage tree drives Santa's gesture. */
internal class OriginSantaScene(
    private val world: World,
    private val settings: OriginSantaSettings,
    private val displays: PaperPacketDisplays,
) : AutoCloseable {
    private val actor = settings.actor
    private val at = Location(world, actor.x, actor.y, actor.z)
    private class Visit(val stop: OriginSantaStop, var day: Long, val status: Status, var feedbackAfter: Long = 0)
    private class ParcelModels(val plain: PacketItemDisplay, val outlined: PacketItemDisplay)

    private val stops = OriginSantaStop.from(settings)
    private val labels = mutableMapOf<OriginSantaStop, Map<Status, PacketTextDisplay>>()
    private val models = mutableMapOf<OriginPlazaProp, ParcelModels>()
    private val visits = mutableMapOf<UUID, Visit>()
    private val handles = mutableMapOf<SantaPart, PacketItemDisplay>()
    private val approaching = mutableSetOf<UUID>()
    private val motion = OriginSantaMotion()
    private val returns = OriginSantaReturn(world, actor, displays) { player, point ->
        OriginPortalsModule.respond(this, player, point)
    }
    private var inputs: OriginJobControls? = null
    private var lastPose = OriginSantaPose.REST
    private var clock = 0L
    private var day = OriginSantaGift.today()
    private var failed = false
    private val active get() = !failed && inputs != null
    val size get() = handles.size + models.size + labels.values.sumOf { it.size }

    fun open() {
        for (part in SantaPart.entries) {
            val item = originModel("arc_frost:santa/" + part.model)
            val model = displays.spawnItem(at, item)
            handles[part] = model
            model.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
            model.brightness = null
            model.viewRange = 1f
            model.pauseWhenNotObserved = false
            model.interpolationDuration = 2
            model.interpolationDelay = -1
            model.transformation = lastPose.transform(part, actor)
        }
        for (stop in stops) {
            val labelAt = stop.parcels.first().label(world)
            val variants = mutableMapOf<Status, PacketTextDisplay>()
            labels[stop] = variants
            for (status in listOf(Status.READY, Status.CLAIMED)) {
                val label = displays.spawnText(labelAt, santaGiftLabel(status == Status.CLAIMED, stop.tree != OriginGiftTree.SANTA))
                variants[status] = label
                label.isVisibleByDefault = false
                label.billboard = Display.Billboard.CENTER
                label.brightness = ORIGIN_TEXT_LIGHT
                label.lineWidth = 240
                label.isShadowed = true
                label.isSeeThrough = stop.labelThroughLeaves
                label.backgroundColor = Color.fromARGB(164, 12, 24, 25)
                label.pauseWhenNotObserved = false
                label.viewRange = .35f
                // Clear the fir's low string without offsetting the clickable boxes or the sparkle.
                label.transformation = Transformation(Vector3f(0f, .29f, 0f), Quaternionf(), Vector3f(.98f), Quaternionf())
            }
        }
        // The stage owns attacks and throws. Only an uncancelled main-hand use should claim an item.
        inputs = OriginJobControls(ArcOriginPlugin.instance, displays, SpatialInputProfile.ENTITY_RIGHT, ::activate)
    }

    fun bindParcel(prop: OriginPlazaProp, plain: PacketItemDisplay, at: Location, stack: ItemStack) {
        val outlined = displays.spawnItem(at, stack)
        models[prop] = ParcelModels(plain, outlined)
        outlined.isVisibleByDefault = false
        outlined.itemDisplayTransform = plain.itemDisplayTransform
        outlined.brightness = plain.brightness
        outlined.viewRange = plain.viewRange
        outlined.displayWidth = plain.displayWidth
        outlined.displayHeight = plain.displayHeight
        outlined.transformation = plain.transformation
        outlined.glowColorOverride = Color.fromRGB(OriginJobFocus.NEXT)
        outlined.isGlowing = true
    }

    internal fun hitDistance(from: JobPoint, aim: JobPoint, reach: Double): Double? =
        if (active) lastPose.hitDistance(actor, from, aim, reach) else null

    internal fun near(point: JobPoint, distance: Double) = at.jobPoint().near(point, distance)
    internal fun crown() = if (active) at.clone().add(.0, 1.5 * actor.scale, .0) else null

    internal fun onHit(item: PilloryThrow?, player: Player) {
        if (!active) return
        motion.hit(clock, item ?: PilloryThrow.TOMATO)
        returns.challenge(player)
    }

    fun tick(tick: Int) {
        if (!active) return
        clock++
        if (tick % 2 != 0) return
        try {
            if (visits.isNotEmpty() || approaching.isNotEmpty() || tick % 8 == 0) audience()
            val pose = returns.frame(motion.pose(clock))
            if (pose != lastPose) {
                for ((part, display) in handles) {
                    if (part != SantaPart.BASE) display.transformation = pose.transform(part, actor)
                }
                lastPose = pose
            }
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            // A broken optional scene must never cancel the portal task.
            warn("Origin Santa interaction disabled until reload: {}", failure.message ?: failure.javaClass.simpleName)
            failed = true
            close()
        }
    }

    private fun eligible(player: Player) = player.world.uid == world.uid && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && !player.hasMetadata("NPC") && Bukkit.getPlayer(player.uniqueId) === player

    private fun busy(id: UUID) = OriginPilloryModule.usingStage(id) || OriginPortalsModule.snowInput(id) ||
        originBusyElsewhere(id)

    private fun audience() {
        if (clock % 20L <= 1L || visits.isEmpty()) day = OriginSantaGift.today()
        val nearby = mutableSetOf<UUID>()
        val input = inputs ?: return
        var greeting: OriginSantaPose? = null
        var nearest = settings.greetRange * settings.greetRange
        for (player in world.players) {
            if (!eligible(player)) continue
            val id = player.uniqueId
            val eye = player.eyeLocation
            val distance = eye.distanceSquared(at)
            if (distance > (settings.greetRange + 1) * (settings.greetRange + 1)) approaching.remove(id)
            if (distance <= nearest && id !in approaching && canGreetPublicly(player)) {
                val look = OriginSantaPose.look(actor, eye.jobPoint())
                if (look != null && world.rayTraceBlocks(eye, at.toVector().subtract(eye.toVector()),
                        kotlin.math.sqrt(distance), FluidCollisionMode.NEVER, true) == null) {
                    greeting = look
                    nearest = distance
                    approaching.add(id)
                }
            }
            val stop = stops.closestGift(eye) ?: continue
            if (busy(id)) continue
            val current = visits[id]
            val entering = current?.stop != stop || !input.current(player)
            // A see-through label may clear the model, but must disappear behind real blocks.
            if ((entering || stop.labelThroughLeaves) && !visible(eye, stop)) continue
            if (entering) {
                if (current?.stop != stop) clearVisit(id)
                input.showBoxes(player, id, stop.controls, settings.reach)
            }
            nearby += id
            if (current?.stop != stop || current.day != day) {
                val status = OriginSantaGift.status(player, stop.tree, day)
                showStatus(id, stop, status, day)
            }
        }
        for (id in visits.keys - nearby) clearVisit(id)
        greeting?.let { motion.wave(clock, it, settings.waveCooldownTicks) }
    }

    private fun visible(eye: Location, stop: OriginSantaStop): Boolean = stop.parcels.any { parcel ->
        val aim = parcel.label(world).subtract(0.0, .35, 0.0).toVector().subtract(eye.toVector())
        val range = aim.length()
        range < .01 || world.rayTraceBlocks(eye, aim, range, FluidCollisionMode.NEVER, true) == null
    }

    private fun showStatus(id: UUID, stop: OriginSantaStop, status: Status, date: Long) {
        val prior = visits[id]
        if (prior?.stop == stop && prior.status == status) {
            prior.day = date
            return
        }
        prior?.let { labels[it.stop]?.get(it.status)?.hideFrom(id) }
        visits[id] = Visit(stop, date, status)
        labels[stop]?.get(status)?.showTo(id)
        highlight(id, stop, status == Status.READY)
    }

    private fun highlight(id: UUID, stop: OriginSantaStop, available: Boolean) {
        for (parcel in stop.parcels) {
            val model = models[parcel.prop] ?: continue
            if (available) {
                model.plain.hideFrom(id)
                model.outlined.showTo(id)
            } else {
                model.outlined.hideFrom(id)
                model.plain.showTo(id)
            }
        }
    }

    private fun activate(player: Player): Boolean {
        val id = player.uniqueId
        val visit = visits[id] ?: return false
        if (!active || !eligible(player) || busy(id)) return false
        val eye = player.eyeLocation
        val ray = eye.direction
        val stop = visit.stop
        val (parcel, distance) = stop.hit(eye.jobPoint(), JobPoint(ray.x, ray.y, ray.z), settings.reach) ?: return false
        if (world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null) return false
        val date = OriginSantaGift.today()
        day = date
        if (visit.status == Status.CLAIMED && visit.day == date && visit.feedbackAfter > clock) return true
        val result = OriginSantaGift.give(player, stop.tree, date)
        val message = when (result) {
            is OriginSantaGift.Result.Given -> {
                showStatus(id, stop, Status.CLAIMED, date)
                if (stop.tree == OriginGiftTree.SANTA && canGreetPublicly(player)) motion.offer(clock)
                val ribbon = parcel.label(world).subtract(0.0, .14, 0.0)
                player.playSound(ribbon, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .65f, 1.24f)
                player.spawnParticle(Particle.SNOWFLAKE, ribbon, 16, .23, .14, .23, .052)
                player.spawnParticle(Particle.FIREWORK, ribbon, 7, .2, .06, .2, .035)
                result.reward.receipt()
            }
            OriginSantaGift.Result.Claimed -> {
                showStatus(id, stop, Status.CLAIMED, date)
                Component.text("У этой ёлки новый подарок в 00:00 МСК", NamedTextColor.AQUA)
            }
            OriginSantaGift.Result.Full ->
                Component.text("Освободи место в инвентаре и нажми ещё раз", NamedTextColor.YELLOW)
            OriginSantaGift.Result.Unavailable -> {
                showStatus(id, stop, OriginSantaGift.status(player, stop.tree, date), date)
                Component.text("Не удалось выдать подарок. Обратись к модератору", NamedTextColor.RED)
            }
        }
        if (result is OriginSantaGift.Result.Given || visit.feedbackAfter <= clock) {
            visits[id]?.feedbackAfter = clock + 35
            player.sendActionBar(message)
        }
        return true
    }

    private fun clearVisit(id: UUID) {
        val visit = visits.remove(id) ?: return
        labels[visit.stop]?.get(visit.status)?.hideFrom(id)
        if (visit.status == Status.READY) highlight(id, visit.stop, false)
        inputs?.clear(id)
    }

    fun leave(id: UUID) {
        returns.leave(id)
        approaching.remove(id)
        clearVisit(id)
    }

    override fun close() {
        returns.close()
        val input = inputs
        inputs = null
        input?.close()
        visits.keys.toList().forEach(::clearVisit)
        approaching.clear()
        labels.values.forEach { it.values.forEach(PacketDisplay::remove) }
        labels.clear()
        models.values.forEach { it.outlined.remove() }
        models.clear()
        handles.values.forEach(PacketDisplay::remove)
        handles.clear()
    }
}
