package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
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
import ru.arc.util.TextUtils
import java.util.UUID
import kotlin.math.abs

internal const val GUILD_WORLD = "rc_origin_spawn"
// Native ItemsAdder HEAD model above the barrier at (48,72,20). Never search for a block above it.
internal val GUILD_TABLE = JobPoint(48.5, 73.151, 20.5)
private val chris = JobPoint(48.5, 72.0, 19.213)

private const val GUILD_HIT_RADIUS = .335

/** Two samples can be correct. Keep both outlines, but draw attention to only one at a time. */
internal fun guildGlint(parts: List<JobPart>, aimed: Int?): JobPoint? {
    fun JobPart.available() = target != null && glow == OriginJobFocus.NEXT
    if (aimed != null && parts.any { it.available() && it.target == aimed }) return null
    val part = parts.firstOrNull { it.available() } ?: return null
    return part.at.offset(dy = if (part.target == GUILD_SEAL) .28 else .14)
}

internal object OriginGuildModule : PluginModule {
    override val name = "OriginGuild"
    override val priority = 87
    private var game: OriginGuildGame? = null

    fun enabled(spawn: Config, guild: Config) =
        spawn.bool("enabled", false) && guild.bool("enabled", false) &&
            spawn.string("world") == GUILD_WORLD && guild.string("world") == GUILD_WORLD

    override fun init() {
        val plugin = ArcOriginPlugin.instance
        val path = plugin.legacyDataPath
        val config = ConfigManager.ofModule(path, "origin-guild.yml")
        if (!enabled(ConfigManager.ofModule(path, "origin-spawn.yml"), config)) return
        val world = Bukkit.getWorld(GUILD_WORLD) ?: return
        val host = OriginGuildGame(config, world, plugin.propDisplays(), OriginCharmPay.forGuild(), plugin = plugin)
        game = host
        try {
            host.open()
            Bukkit.getPluginManager().registerEvents(host, plugin)
        } catch (failure: Exception) {
            shutdown()
            throw failure
        }
    }

    fun available() = game?.closed == false
    fun start(player: Player) = game?.start(player) == true
    internal fun freeForGesture() = game?.freeForGesture() == true
    fun isWorking(playerId: UUID) = game?.isWorking(playerId) == true
    fun pausePaperwork() { game?.pausePaperwork() }
    fun stop(player: Player) = game?.stop(player) == true

    override fun shutdown() {
        val host = game ?: return
        game = null
        HandlerList.unregisterAll(host)
        host.close()
    }
}

/** Chris admits workers from any side. Only the free aisle in front gives a clear view of all four samples. */
internal class OriginGuildGame(
    source: Config,
    private val world: World,
    private val displays: PaperPacketDisplays,
    private val pay: OriginCharmPay,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    plugin: org.bukkit.plugin.Plugin? = null,
    private val busy: (UUID) -> Boolean = ::originBusyElsewhere,
) : Listener, AutoCloseable {
    private class Shift(val player: Player, val scene: OriginJobScene) {
        val id = UUID.randomUUID()
        val deck = GuildDeck()
        val bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS)
        var case: OriginGuildCase? = null
        var finished = 0
        var receipt: Long? = null
        var lastTap = -10L
        var nextHint = 0L
        var training: Boolean? = null
        val glint = OriginJobGlint()
    }

    private val text: Map<String, String> = source.map("text")
    private val shifts = mutableMapOf<UUID, Shift>()
    private val paperwork = if (plugin != null && source.bool("paperwork.enabled", false) &&
        Bukkit.getPluginManager().isPluginEnabled("Citizens")) OriginGuildPaperwork(source, world, displays, chris) else null
    private val controls = plugin?.let { OriginJobControls(it, displays) { player -> click(player) } }
    var closed = false
        private set
    private var tick = 0L

    private fun line(key: String, n: Int = 0) = TextUtils.mm(text.getValue(key).replace("{n}", n.toString()))
    private fun orderLine(key: String, case: OriginGuildCase) = TextUtils.mm(text.getValue(key)
        .replace("{to}", text.getValue(case.order.name.lowercase()))
        .replace("{goods}", case.needed.joinToString(" и ") { text.getValue(it.name.lowercase()) }))

    fun open() {
        tasks.runTimer(GUILD_FRAME.toLong(), GUILD_FRAME.toLong()) {
            tick += GUILD_FRAME
            if (shifts.isEmpty()) {
                paperwork?.tick(tick)
                return@runTimer
            }
            for (shift in shifts.values.toList()) guarded(shift) {
                if (!nearChris(shift.player)) stop(shift.player) else update(shift)
            }
        }
    }

    fun freeForGesture() = shifts.isEmpty() && !closed
    fun isWorking(id: UUID) = id in shifts
    fun pausePaperwork() { paperwork?.interrupt(tick) }
    internal fun currentCase(id: UUID) = shifts[id]?.case

    private fun nearChris(player: Player) = !closed && player.isOnline && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && player.world.uid == world.uid &&
        player.location.jobPoint().let { it.y in 71.8..73.8 && it.near(chris, 5.0) }

    fun start(player: Player): Boolean {
        val id = player.uniqueId
        if (closed || player.world.uid != world.uid) return false
        if (!nearChris(player)) {
            player.sendActionBar(line("approach"))
            return false
        }
        if (isWorking(id) || busy(id)) {
            player.sendActionBar(line("busy"))
            return false
        }
        pausePaperwork()
        val shift = Shift(player, OriginJobScene(displays, world, GUILD_FRAME, id))
        shifts[id] = shift
        guarded(shift) {
            player.sendActionBar(line("pending"))
            pay.begin(player, shift.id, ready = {
                guarded(shift) {
                    if (!nearChris(player)) stop(player, silent = true)
                    else if (shift.case == null) {
                        next(shift)
                        player.showBossBar(shift.bar)
                    }
                }
            }, refused = { if (shifts[id] === shift) stop(player, silent = true) })
        }
        return shifts[id] === shift
    }

    private fun next(shift: Shift) {
        shift.receipt = null
        shift.case = shift.deck.draw()
        shift.training = null
        paint(shift, checkNotNull(shift.case))
    }

    private fun directionHint(player: Player): String? {
        val feet = player.location.jobPoint()
        val delta = GUILD_TABLE - feet
        return when {
            abs(delta.x) > 1.5 || delta.z !in -3.0..-.5 -> "front"
            delta.z > -.87 -> "back"
            player.eyeLocation.direction.z > -.1 -> "look"
            else -> null
        }
    }

    private fun center(part: JobPart) = if (part.target == GUILD_SEAL) part.at.offset(dy = .11) else part.at

    private fun controlsFor(shift: Shift, case: OriginGuildCase) {
        val input = controls ?: return
        if (case.moving || case.sealed) return input.clear(shift.player.uniqueId)
        val boxes = shift.scene.parts.filter { it.target != null }.associate { part ->
            val p = center(part)
            val r = GUILD_HIT_RADIUS
            part.key to OriginWorkshopAabb(p.x - r, p.y - r, p.z - r, p.x + r, p.y + r, p.z + r)
        }
        input.showBoxes(shift.player, case.id, boxes, 4.25)
    }

    /** Compare centre-line misses so a generous target never steals a click from its neighbour. */
    private fun aimed(shift: Shift): JobPart? {
        val eye = shift.player.eyeLocation
        val from = eye.jobPoint()
        val direction = eye.direction
        val ray = JobPoint(direction.x, direction.y, direction.z)
        var best: JobPart? = null
        var miss = GUILD_HIT_RADIUS * GUILD_HIT_RADIUS
        var depth = 0.0
        for (part in shift.scene.parts) {
            if (part.target == null) continue
            val point = center(part)
            val d = point - from
            val t = d.dot(ray)
            val distanceSquared = d.dot(d)
            if (t <= 0 || distanceSquared > 4.25 * 4.25) continue
            val distance = distanceSquared - t * t
            if (distance <= miss) {
                miss = distance
                best = part
                depth = t
            }
        }
        if (best == null || world.rayTraceBlocks(eye, direction, depth, FluidCollisionMode.NEVER, true) != null) return null
        return best
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun onInteract(event: PlayerInteractEvent) {
        if (!event.isJobClick()) return
        if (click(event.player)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && click(event.player, swing = true)) event.isCancelled = true
    }

    private fun click(player: Player, swing: Boolean = false): Boolean {
        val shift = shifts[player.uniqueId] ?: return false
        if (!nearChris(player) || directionHint(player) != null) return false
        if (swing && shift.lastTap == tick) return true // paired swing after the target has disappeared
        val case = shift.case ?: return false
        val part = aimed(shift) ?: return false
        if (tick - shift.lastTap < 4) return true
        shift.lastTap = tick
        guarded(shift) {
            if (!case.tap(checkNotNull(part.target))) {
                player.playSound(part.at.inWorld(world), Sound.BLOCK_NOTE_BLOCK_BASS, .36f, .83f)
                player.sendActionBar(orderLine("wrong", case))
                shift.nextHint = tick + 20
            } else {
                paint(shift, case)
                if (case.sealed) {
                    // F may arrive before the ledger acknowledges this already sealed order.
                    shift.finished++
                    pay.completed(player.uniqueId, shift.id, case.id) { coins ->
                        if (shifts[player.uniqueId] !== shift || shift.case !== case || shift.receipt != null) return@completed
                        shift.receipt = tick
                        player.sendActionBar(if (coins == 0) line("sent") else line("credited", coins))
                    }
                } else player.playSound(part.at.inWorld(world), Sound.ITEM_BUNDLE_INSERT, .5f, 1.3f)
            }
        }
        return true
    }

    private fun update(shift: Shift) {
        val case = shift.case ?: return
        val player = shift.player
        if (case.sealed || case.moving) {
            case.advance()
            if (case.sealed) {
                if (case.elapsed == 8) player.playSound(GUILD_TABLE.inWorld(world), Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .4f, .8f)
                val receipt = shift.receipt
                if (receipt != null && case.elapsed >= 26 && tick - receipt >= 18) next(shift)
                else if (case.elapsed >= 300 && receipt == null) {
                    stop(player, silent = true)
                    player.sendActionBar(line("failed"))
                } else if (case.elapsed <= 22) shift.scene.show(case.parts(GUILD_TABLE))
            } else paint(shift, case)
            return
        }
        val hint = directionHint(player)
        if (controls?.current(player) == false) controlsFor(shift, case)
        val focus = if (hint == null) aimed(shift)?.target else null
        shift.scene.focus(focus)
        if (hint == null) guildGlint(shift.scene.parts, focus)?.let { shift.glint.guide(player, it.inWorld(world)) }
        if (tick >= shift.nextHint) cue(shift, case, hint)
    }

    private fun paint(shift: Shift, case: OriginGuildCase) {
        shift.scene.focus(null)
        if (!case.moving && !case.sealed) shift.glint.clear()
        shift.scene.show(case.parts(GUILD_TABLE))
        controlsFor(shift, case)
        shift.bar.progress(case.progress)
        if (!case.moving || case.elapsed == 0) cue(shift, case, directionHint(shift.player))
    }

    private fun cue(shift: Shift, case: OriginGuildCase, hint: String?) {
        shift.nextHint = tick + 16
        val training = pay.training(shift.player.uniqueId)
        if (shift.training != training) {
            shift.training = training
            val rate = if (training) line("training") else line("rate", pay.amount)
            shift.bar.name(line("count", shift.finished).appendSpace().appendSpace().append(rate)
                .appendSpace().appendSpace().append(line("exit")))
        }
        shift.player.sendActionBar(when {
            hint != null -> line(hint)
            case.moving || case.sealed -> line("packing")
            case.ready -> line("seal")
            else -> orderLine("order", case)
        })
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwap(event: PlayerSwapHandItemsEvent) {
        if (event.player.isSneaking || !isWorking(event.player.uniqueId)) return
        if (nearChris(event.player)) event.isCancelled = true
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
    fun onUnload(event: WorldUnloadEvent) { if (event.world.uid == world.uid) close() }

    private fun guarded(shift: Shift, action: () -> Unit) {
        if (shifts[shift.player.uniqueId] !== shift) return
        try {
            action()
        } catch (failure: Exception) {
            warn("ORIGIN_GUILD phase=STOPPED player={} case={}", shift.player.uniqueId, shift.case?.id, failure)
            stop(shift.player, silent = true)
            shift.player.sendActionBar(line("failed"))
        }
    }

    fun stop(player: Player, silent: Boolean = false): Boolean {
        val shift = shifts.remove(player.uniqueId) ?: return false
        try {
            controls?.clear(player.uniqueId)
            shift.scene.close()
            player.hideBossBar(shift.bar)
            if (!silent && player.isOnline) player.sendActionBar(line("stop", shift.finished))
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
            paperwork?.close()
            shifts.values.toList().forEach { stop(it.player, silent = true) }
        } finally {
            controls?.close()
            pay.close()
        }
    }
}
