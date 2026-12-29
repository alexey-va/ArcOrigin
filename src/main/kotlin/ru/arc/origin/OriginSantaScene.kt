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
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.logging.ArcLogging.warn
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

internal fun santaGiftLabel(claimed: Boolean): Component {
    val title = if (claimed) "Подарок получен" else "Подарок Санты"
    val hint = if (claimed) Component.text("Завтра в 00:00 МСК") else {
        originRightClick.append(Component.text(" · Забрать"))
    }
    return Component.text().append(Component.text(title, TextColor.color(0xFFDA85), TextDecoration.BOLD))
        .appendNewline().append(hint.color(TextColor.color(0xEFFCFA))).build()
}

/** One box at the foot of the stage. Its projections and claim status belong to a single viewer. */
internal class OriginSantaScene(
    private val world: World,
    private val settings: OriginSantaSettings,
    private val displays: PaperPacketDisplays,
) : AutoCloseable {
    private val actor = settings.actor
    private val at = Location(world, actor.x, actor.y, actor.z)
    private val parcels = OriginSantaParcels(settings.presents)
    private val labelAt = parcels.label(world)
    private val handles = mutableMapOf<SantaPart, PacketItemDisplay>()
    private val labels = mutableMapOf<Boolean, PacketTextDisplay>()
    private val viewers = mutableMapOf<UUID, Boolean>()
    private val approaching = mutableSetOf<UUID>()
    private val projected = mutableSetOf<UUID>()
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
    val size get() = handles.size + labels.size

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
        for (claimed in listOf(false, true)) {
            val label = displays.spawnText(labelAt, santaGiftLabel(claimed))
            labels[claimed] = label
            label.isVisibleByDefault = false
            label.billboard = Display.Billboard.CENTER
            label.brightness = ORIGIN_TEXT_LIGHT
            label.lineWidth = 240
            label.isShadowed = true
            label.backgroundColor = Color.fromARGB(164, 12, 24, 25)
            label.pauseWhenNotObserved = false
            label.viewRange = .35f
            // Lift only the lettering above the fir's lowest gold string. Keep the hit box and sparkle on the bow.
            label.transformation = Transformation(Vector3f(0f, .29f, 0f), Quaternionf(), Vector3f(.98f), Quaternionf())
        }
        // The stage owns attacks and throws. Only an uncancelled main-hand use should claim an item.
        inputs = OriginJobControls(ArcOriginPlugin.instance, displays, SpatialInputProfile.ENTITY_RIGHT, ::activate)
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
            if (viewers.isNotEmpty() || tick % 8 == 0) audience()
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

    private fun audience() {
        val prior = day
        if (clock % 20L <= 1L || viewers.isEmpty()) day = OriginSantaGift.today()
        val nearby = mutableSetOf<UUID>()
        val input = inputs ?: return
        var greeting: OriginSantaPose? = null
        var nearest = settings.greetRange * settings.greetRange
        for (player in world.getNearbyPlayers(at, 16.0)) {
            if (!eligible(player)) continue
            val id = player.uniqueId
            val eye = player.eyeLocation
            nearby.add(id)
            if (id !in viewers || prior != day) showStatus(id, OriginSantaGift.claimed(player, day))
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
            if (eye.distanceSquared(labelAt) < 36.0 && !OriginPilloryModule.usingStage(id) && !OriginPortalsModule.snowInput(id)) {
                projected.add(id)
                if (!input.current(player)) input.showBoxes(player, id, parcels.controls, settings.reach)
            } else if (projected.remove(id)) input.clear(id)
        }
        for (id in viewers.keys - nearby) leave(id)
        greeting?.let { motion.wave(clock, it, settings.waveCooldownTicks) }
    }

    private fun showStatus(id: UUID, claimed: Boolean) {
        if (viewers.put(id, claimed) == claimed) return
        labels[!claimed]?.hideFrom(id)
        labels[claimed]?.showTo(id)
    }

    private fun activate(player: Player): Boolean {
        val id = player.uniqueId
        if (failed || OriginPortalsModule.snowInput(id) || id !in projected || !eligible(player) || OriginPilloryModule.usingStage(id)) return false
        val eye = player.eyeLocation
        val ray = eye.direction
        val distance = parcels.distance(eye.jobPoint(), JobPoint(ray.x, ray.y, ray.z), settings.reach) ?: return false
        if (world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null) return false
        when (OriginSantaGift.give(player)) {
            OriginSantaGift.Result.GIVEN -> {
                showStatus(id, true)
                if (canGreetPublicly(player)) motion.offer(clock)
                val ribbon = labelAt.clone().subtract(0.0, .14, 0.0)
                player.playSound(ribbon, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .65f, 1.24f)
                player.spawnParticle(Particle.SNOWFLAKE, ribbon, 16, .23, .14, .23, .052)
                player.spawnParticle(Particle.FIREWORK, ribbon, 7, .2, .06, .2, .035)
                player.sendActionBar(Component.text("Пряник Санты ×3", NamedTextColor.GOLD))
            }
            OriginSantaGift.Result.CLAIMED -> {
                showStatus(id, true)
                player.sendActionBar(Component.text("Следующий подарок в 00:00 МСК", NamedTextColor.AQUA))
            }
            OriginSantaGift.Result.FULL ->
                player.sendActionBar(Component.text("Освободи место в инвентаре и нажми ещё раз", NamedTextColor.YELLOW))
            OriginSantaGift.Result.UNAVAILABLE ->
                player.sendActionBar(Component.text("Не удалось проверить подарок. Обратись к модератору", NamedTextColor.RED))
        }
        return true
    }

    fun leave(id: UUID) {
        returns.leave(id)
        viewers.remove(id)?.let { labels[it]?.hideFrom(id) }
        approaching.remove(id)
        if (projected.remove(id)) inputs?.clear(id)
    }

    override fun close() {
        returns.close()
        val input = inputs
        inputs = null
        input?.close()
        projected.clear()
        approaching.clear()
        viewers.clear()
        labels.values.forEach(PacketDisplay::remove)
        labels.clear()
        handles.values.forEach(PacketDisplay::remove)
        handles.clear()
    }
}
