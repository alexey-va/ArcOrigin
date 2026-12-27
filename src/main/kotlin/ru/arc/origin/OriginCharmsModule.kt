package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.PluginModule
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2

internal object OriginCharmsModule : PluginModule {
    override val name = "OriginCharms"
    override val priority = 86
    private var game: OriginCharmsGame? = null

    fun enabled(spawn: Config, charms: Config) =
        spawn.bool("enabled", false) && charms.bool("enabled", false) &&
            spawn.string("world") == CHARMS_WORLD && charms.string("world") == CHARMS_WORLD

    override fun init() {
        val plugin = ArcOriginPlugin.instance
        val source = ConfigManager.ofModule(plugin.legacyDataPath, "origin-charms.yml")
        if (!enabled(ConfigManager.ofModule(plugin.legacyDataPath, "origin-spawn.yml"), source)) return
        val world = Bukkit.getWorld(CHARMS_WORLD) ?: return
        val host = OriginCharmsGame(OriginCharmsLayout(source), world, plugin.propDisplays(), OriginCharmPay(), plugin = plugin)
        game = host
        try {
            host.open()
            Bukkit.getPluginManager().registerEvents(host, plugin)
        } catch (failure: Exception) {
            shutdown()
            throw failure
        }
    }

    fun available(): Boolean = game?.closed == false
    fun start(player: Player): Boolean = game?.beginShift(player) == true
    internal fun freeForGesture() = game?.freeForGesture() == true
    fun isWorking(playerId: UUID) = game?.isWorking(playerId) == true
    fun stop(player: Player) = game?.stop(player) == true

    override fun shutdown() {
        val old = game ?: return
        game = null
        HandlerList.unregisterAll(old)
        old.close()
    }
}

/** No Citizens events: all four native enchantment services keep their existing controls. */
internal class OriginCharmsGame(
    private val layout: OriginCharmsLayout,
    private val world: World,
    private val displays: PaperPacketDisplays,
    private val pay: OriginCharmPay,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    plugin: org.bukkit.plugin.Plugin? = null,
    private val iris: OriginIrisScene? = if (layout.iris.enabled && plugin?.server?.pluginManager?.isPluginEnabled("Citizens") == true)
        OriginIrisScene(layout, world, displays) else null,
    private val busy: (UUID) -> Boolean = ::originBusyElsewhere,
) : Listener, AutoCloseable {
    private class Shift(val player: Player, val scene: OriginJobScene) {
        val id = UUID.randomUUID()
        val deck = OriginJobDeck(CharmOrder.entries)
        val bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS)
        var case: OriginCharmsCase? = null
        var lastTap = -100L
        var nextHint = 0L
        var finished = 0
        var creditedAt: Long? = null
        var trainingShown: Boolean? = null
        val glint = OriginJobGlint()
    }

    private val station = OriginJobScene(displays, world, layout.frame)
    private val scribeIdle = OriginJobScene(displays, world, layout.frame)
    private val kaspar = if (plugin?.server?.pluginManager?.isPluginEnabled("Citizens") == true)
        OriginKasparScene(layout, world, displays) else null
    private val idle = OriginJobScene(displays, world, layout.frame)
    private val shifts = mutableMapOf<UUID, Shift>()
    private val controls = plugin?.let { OriginJobControls(it, displays) { player -> click(player) } }
    private val separator = Component.text(" · ", NamedTextColor.GRAY)
    private var tick = 0L
    var closed = false
        private set

    fun open() {
        station.show(layout.bench.furniture + layout.scribe.furniture)
        scribeIdle.show(layout.scribe.idle)
        idle.show(layout.bench.idle)
        tasks.runTimer(layout.frame.toLong(), layout.frame.toLong()) {
            tick += layout.frame
            kaspar?.tick(tick)
            if (shifts.isEmpty()) {
                iris?.tick(tick, scribeIdle)
                return@runTimer
            }
            for (shift in shifts.values.toList()) {
                if (!inHall(shift.player)) stop(shift.player)
                else guarded(shift) { update(shift) }
            }
        }
    }

    fun freeForGesture() = shifts.isEmpty() && !closed
    fun isWorking(id: UUID) = id in shifts
    internal fun currentCase(id: UUID) = shifts[id]?.case

    private fun inHall(player: Player) = !closed && player.isOnline && !player.isDead && player.gameMode != GameMode.SPECTATOR &&
        player.world.uid == world.uid && layout.contains(player.location.jobPoint())

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun onInteract(event: PlayerInteractEvent) {
        if (!event.isJobClick()) return
        // Even when Spawn disallows breaking, a hit on a private prop is still a valid gesture.
        if (click(event.player)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && click(event.player, swing = true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwap(event: PlayerSwapHandItemsEvent) {
        // ARC owns Shift + F (personal menu, mount or claim). Never swap either real hand on exit.
        if (event.player.isSneaking || !isWorking(event.player.uniqueId)) return
        if (!inHall(event.player)) {
            stop(event.player)
            return
        }
        event.isCancelled = true
        stop(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) { stop(event.player) }

    @EventHandler
    fun onChangeWorld(event: PlayerChangedWorldEvent) { stop(event.player) }

    @EventHandler
    fun onDeath(event: PlayerDeathEvent) { stop(event.entity, silent = true) }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) { stop(event.player, silent = true) }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onUnload(event: WorldUnloadEvent) {
        if (event.world.uid == world.uid) close()
    }

    private fun aimed(shift: Shift, case: OriginCharmsCase): JobPart? {
        val eye = shift.player.eyeLocation
        val from = eye.jobPoint()
        if (!case.facesReader(from)) return null
        val direction = eye.direction
        val ray = JobPoint(direction.x, direction.y, direction.z)
        val part = shift.scene.parts.mapNotNull { part -> part.hit(from, ray)?.let { part to it } }
            .minByOrNull { it.second }?.first ?: return null
        val distance = (part.at - from).dot(ray)
        if (distance <= 0.0 || world.rayTraceBlocks(eye, direction, distance, FluidCollisionMode.NEVER, true) != null) return null
        return part
    }

    private fun click(player: Player, swing: Boolean = false): Boolean {
        val shift = shifts[player.uniqueId] ?: return false
        if (!inHall(player)) return false
        if (swing && shift.lastTap == tick) return true // paired swing after the target has disappeared
        val case = shift.case ?: return false
        val part = aimed(shift, case) ?: return false
        val from = player.eyeLocation.jobPoint()
        val inReach = from.near(part.at, layout.reach)
        if (!inReach) {
            player.sendActionBar(layout.line(if (case.scribing) "scribe-approach" else "approach"))
            return true
        }
        if (tick - shift.lastTap >= layout.clickGap) {
            shift.lastTap = tick
            guarded(shift) { tap(shift, part) }
        }
        return true
    }

    /** Called only by the master's confirmation. Reserve before checking the shared daily balance. */
    fun beginShift(player: Player): Boolean {
        val id = player.uniqueId
        if (!inHall(player)) {
            player.sendActionBar(layout.line("hall"))
            return false
        }
        if (isWorking(id) || busy(id)) {
            player.sendActionBar(layout.line("busy"))
            return false
        }
        val shift = Shift(player, OriginJobScene(displays, world, layout.frame, id))
        shifts[id] = shift
        guarded(shift) {
            // Both desks belong to one shift. Give Iris back before even the first asynchronous admission.
            if (shifts.size == 1) iris?.interrupt(tick, scribeIdle)
            player.sendActionBar(layout.line("pending"))
            pay.begin(player, shift.id, ready = {
                guarded(shift) {
                    if (!inHall(player)) {
                        stop(player, silent = true)
                        if (player.isOnline) player.sendActionBar(layout.line("hall"))
                    } else if (shift.case == null) {
                        next(shift)
                        player.showBossBar(shift.bar)
                    }
                }
            }, refused = { if (shifts[id] === shift) stop(player, silent = true) })
        }
        return shifts[id] === shift
    }

    private fun resting(case: OriginCharmsCase) = if (case.scribing) scribeIdle else idle

    private fun next(shift: Shift) {
        shift.creditedAt = null
        val scribing = shift.finished / CHARM_BATCH % 2 == 1
        val case = OriginCharmsCase(layout, shift.deck.draw(), scribing = scribing)
        val id = shift.player.uniqueId
        val previous = shift.case
        if (previous?.scribing != scribing) {
            previous?.let { resting(it).setVisibleFor(id, true) }
            resting(case).setVisibleFor(id, false)
        }
        shift.case = case
        shift.trainingShown = null
        render(shift, case, true)
    }

    private fun tap(shift: Shift, part: JobPart) {
        val case = shift.case ?: return
        val player = shift.player
        val at = part.at.inWorld(world)
        if (!case.tap(part.target ?: return)) {
            if (case.stage == CharmStage.BOOK) {
                player.sendActionBar(layout.line("wrong", order = case.order))
                shift.nextHint = tick + 26
                player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_HIT, .38f, .65f)
            }
            return
        }
        if (case.stage == CharmStage.DELIVERED) {
            shift.finished++
            pay.completed(player.uniqueId, shift.id, case.id) { coins ->
                if (shifts[player.uniqueId] === shift && shift.case === case && shift.creditedAt == null) {
                    shift.creditedAt = tick
                    val message = if (coins == 0) layout.line("delivered").append(separator).append(layout.line("training"))
                        else layout.line("credited", coins)
                    player.sendActionBar(message)
                }
            }
            if (shifts[player.uniqueId] !== shift) return
        }
        val sound = when (case.stage) {
            CharmStage.PAGE -> Sound.ITEM_INK_SAC_USE
            CharmStage.WRITING, CharmStage.LAPIS -> Sound.ITEM_BOOK_PAGE_TURN
            CharmStage.ENCHANTING -> Sound.BLOCK_AMETHYST_BLOCK_CHIME
            else -> Sound.ENTITY_ITEM_PICKUP
        }
        player.playSound(at, sound, if (case.scribing) .28f else .40f, 1.17f)
        render(shift, case, true)
    }

    private fun update(shift: Shift) {
        val case = shift.case ?: return
        val player = shift.player
        val before = case.stage
        val animate = case.animating
        case.advance()
        val contact = layout.transfer * .3
        if (case.stage == CharmStage.ENCHANTING && case.elapsed >= contact && case.elapsed - layout.frame < contact) {
            val at = layout.bench.lapis.offset(dy = -.09).inWorld(world)
            player.spawnParticle(Particle.ENCHANT, at, 3, .06, .025, .06, .04)
            player.playSound(at, Sound.BLOCK_COPPER_HIT, .36f, 1.12f)
        }
        if (case.stage == CharmStage.DELIVERED) {
            if (animate) shift.scene.show(case.parts())
            val receipt = shift.creditedAt
            if (receipt != null) {
                if (tick - receipt >= layout.result) next(shift)
            } else if (case.elapsed >= 300) {
                stop(player, silent = true)
                player.sendActionBar(layout.line("failed"))
            }
            return
        }
        if (before == CharmStage.BINDING && case.stage == CharmStage.HANDOVER) {
            player.playSound(case.focus().inWorld(world), Sound.BLOCK_CHISELED_BOOKSHELF_INSERT_ENCHANTED, .42f, 1.13f)
        }
        if (before == CharmStage.ENCHANTING && case.stage == CharmStage.HANDOVER) {
            val at = case.focus().inWorld(world)
            player.playSound(at, Sound.BLOCK_ENCHANTMENT_TABLE_USE, .35f, 1.15f)
        }
        render(shift, case, before != case.stage, animate)
    }

    private fun render(shift: Shift, case: OriginCharmsCase, changed: Boolean, animate: Boolean = false) {
        if (changed || animate) {
            shift.scene.show(case.parts())
            shift.bar.progress(case.progress)
        }
        val interactive = shift.scene.parts.any { it.target != null }
        val id = shift.player.uniqueId
        if (!interactive) {
            if (changed) controls?.clear(id)
        } else if (changed || controls?.current(shift.player) == false) {
            controls?.show(shift.player, case.id, shift.scene.parts, layout.reach)
        }
        val from = shift.player.eyeLocation.jobPoint()
        val focus = if (interactive) {
            aimed(shift, case)?.takeIf { from.near(it.at, layout.reach) }?.target
        } else null
        shift.scene.focus(focus)
        if (changed) shift.glint.clear()
        if (interactive) case.glint(focus)?.let { shift.glint.guide(shift.player, it.inWorld(world)) }
        if (case.stage == CharmStage.DELIVERED) {
            if (shift.creditedAt == null) shift.player.sendActionBar(layout.line("delivered"))
            return
        }
        if (!changed && tick < shift.nextHint) return
        shift.nextHint = tick + 10
        val training = pay.training(shift.player.uniqueId)
        if (training != shift.trainingShown) {
            shift.trainingShown = training
            val order = layout.line(if (case.scribing) "copy" else "order-${case.order.key}", order = case.order)
            val index = layout.line("batch", shift.finished % CHARM_BATCH + 1)
            val title = index.append(separator).append(order)
            shift.bar.name(if (training) layout.line("training").append(separator).append(title) else title)
        }
        val key = when {
            case.stage == CharmStage.HANDOVER -> if (case.scribing) "give-book" else "give-${case.order.key}"
            case.stage == CharmStage.PAGE && case.written != 0 -> "last-page"
            else -> case.stage.name.lowercase()
        }
        var cue = layout.line(key, order = case.order)
        if (case.scribing) {
            if (!case.facesReader(from) || !from.near(case.focus(), layout.reach)) cue = layout.line("scribe-approach")
        } else if (case.stage != CharmStage.ENCHANTING) {
            val eye = shift.player.eyeLocation
            // Once at the bench keep the next action visible when turning between the shelf and press.
            val target = layout.bench.bays[1]
            val delta = target - eye.jobPoint()
            val look = eye.direction
            val angle = atan2(look.z * delta.x - look.x * delta.z, look.x * delta.x + look.z * delta.z)
            val modifier = when {
                !eye.jobPoint().near(case.focus(), layout.reach) -> "approach"
                !layout.bench.facesReader(eye.jobPoint()) -> if ("front" in layout.text) "front" else "approach"
                delta.dot(delta) < .55 -> "back"
                abs(angle) > 2.45 -> "behind"
                case.stage == CharmStage.BOOK && angle > .8 -> "left"
                case.stage == CharmStage.BOOK && angle < -.8 -> "right"
                else -> null
            }
            if (modifier != null) cue = layout.line(modifier)
        }
        shift.player.sendActionBar(cue.append(separator).append(layout.line("exit")))
    }

    private fun guarded(shift: Shift, action: () -> Unit) {
        if (shifts[shift.player.uniqueId] !== shift) return
        try {
            action()
        } catch (failure: Exception) {
            warn("ORIGIN_CHARMS phase=STOPPED player={} case={}", shift.player.uniqueId, shift.case?.id, failure)
            stop(shift.player, silent = true)
            shift.player.sendActionBar(layout.line("failed"))
        }
    }

    fun stop(player: Player, silent: Boolean = false): Boolean {
        val shift = shifts.remove(player.uniqueId) ?: return false
        try {
            controls?.clear(player.uniqueId)
            shift.scene.close()
            if (!closed) shift.case?.let { resting(it).setVisibleFor(player.uniqueId, true) }
            player.hideBossBar(shift.bar)
            if (!silent && player.isOnline) player.sendActionBar(layout.line("stop", shift.finished))
        } finally {
            pay.finish(player.uniqueId, shift.id)
        }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        tasks.close()
        try {
            shifts.values.toList().forEach { stop(it.player, silent = true) }
        } finally {
            iris?.close()
            kaspar?.close()
            scribeIdle.close()
            idle.close()
            station.close()
            controls?.close()
            pay.close()
        }
    }
}
