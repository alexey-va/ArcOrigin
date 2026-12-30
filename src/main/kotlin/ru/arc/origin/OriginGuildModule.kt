package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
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
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.util.TextUtils
import java.util.UUID

internal const val GUILD_WORLD = "rc_origin_spawn"
// Native ItemsAdder HEAD model above the barrier at (48,72,20). Never search for a block above it.
internal val GUILD_TABLE = JobPoint(48.5, 73.151, 20.5)

private const val GUILD_REACH = 4.25

/** Keep all legal choices outlined, but draw attention to only one at a time. */
internal fun guildGlint(parts: List<JobPart>, aimed: Int?): JobPoint? {
    fun JobPart.available() = target != null && glow != null
    if (aimed != null && parts.any { it.available() && it.target == aimed }) return null
    val part = parts.firstOrNull { it.available() } ?: return null
    return part.at.offset(dy = if (part.target == GUILD_SEAL) .28 else .14)
}

private val guildControls = TagResolver.resolver(
    Placeholder.component("click", originRightClick),
    Placeholder.component("exit_key", originControl("f", "F", '\uE5B5')),
)

internal fun guildText(template: String) = TextUtils.mm(template, guildControls)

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
    fun startStella(player: Player) = game?.start(player, GuildStation.MINTING) == true
    fun isPacking(id: UUID) = game?.station(id) == GuildStation.PACKING
    fun isMinting(id: UUID) = game?.station(id) == GuildStation.MINTING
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

/** One shift, input guard and settlement path for both guild benches. */
internal class OriginGuildGame(
    source: Config,
    private val world: World,
    private val displays: PaperPacketDisplays,
    private val pay: OriginCharmPay,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    plugin: org.bukkit.plugin.Plugin? = null,
    private val busy: (UUID) -> Boolean = ::originBusyElsewhere,
) : Listener, AutoCloseable {
    private class Shift(val player: Player, val scene: OriginJobScene, val bench: GuildBench) {
        val id = UUID.randomUUID()
        val draw: () -> GuildWork = when (bench.station) {
            GuildStation.PACKING -> GuildDeck()::draw
            GuildStation.MINTING -> StellaDeck()::draw
        }
        val bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS)
        var case: GuildWork? = null
        var finished = 0
        var receipt: Long? = null
        var lastTap = -10L
        var nextHint = 0L
        var training: Boolean? = null
        val glint = OriginJobGlint()
        val minting get() = bench.station == GuildStation.MINTING
    }

    private val text: Map<String, String> = source.map("text")
    private val shifts = mutableMapOf<UUID, Shift>()
    private val benches = GuildStation.entries.associateWith { GuildBench(source, it) }
    private val audiences = mutableMapOf<GuildStation, PacketDisplayAudienceGroup>()
    private fun publicScene(station: GuildStation) =
        OriginJobScene(displays, world, station.frame, displayRange = 18f / 64f) { audiences.getValue(station) }

    private val furniture = GuildStation.entries.associateWith(::publicScene)
    private val idle = GuildStation.entries.associateWith(::publicScene)
    private val paperwork = if (plugin != null && source.bool("paperwork.enabled", false) &&
        Bukkit.getPluginManager().isPluginEnabled("Citizens")) {
        OriginGuildPaperwork(source, world, displays, GuildStation.PACKING.master)
    } else null
    private val controls = plugin?.let { OriginJobControls(it, displays) { player -> click(player) } }
    var closed = false
        private set
    private var tick = 0L

    private fun line(key: String, n: Int = 0) = guildText(text.getValue(key).replace("{n}", n.toString()))
    private fun orderLine(key: String, case: GuildWork): Component {
        val template = text.getValue(key)
        return guildText(when (case) {
            is OriginGuildCase -> template
                .replace("{to}", text.getValue(case.order.name.lowercase()))
                .replace("{goods}", case.needed.joinToString(", ") { text.getValue(it.name.lowercase()) })
                .replace("{bands}", text.getValue("bands-${case.ribbon.bands}"))
            is OriginStellaCase -> template
                .replace("{die}", text.getValue("die-${case.requested.name.lowercase()}"))
                .replace("{n}", (case.strikes + 1).toString())
        })
    }

    fun open() {
        for ((station, bench) in benches) {
            // Gate the whole public workbench at its centre, keeping world light local to each part.
            audiences[station] = displays.createDetailGroup(
                PaperVisualAudience(14.0, 14.0, 14.0), bench.table.inWorld(world), 2.1,
            )
            furniture.getValue(station).show(bench.furniture)
            idle.getValue(station).show(bench.idle)
        }
        tasks.runTimer(1L, 1L) {
            tick++
            if (tick % GUILD_FRAME == 0L && freeForGesture()) paperwork?.tick(tick)
            if (shifts.isEmpty()) return@runTimer
            for (shift in shifts.values.toList()) guarded(shift) {
                if (!near(shift.player, shift.bench)) stop(shift.player)
                else if (tick % shift.bench.station.frame == 0L) update(shift)
            }
        }
    }

    fun freeForGesture() = !closed && shifts.values.all { it.minting }
    fun isWorking(id: UUID) = id in shifts
    fun station(id: UUID) = shifts[id]?.bench?.station
    fun pausePaperwork() { paperwork?.interrupt(tick) }
    internal fun currentCase(id: UUID) = shifts[id]?.case

    private fun near(player: Player, bench: GuildBench) = !closed && player.isOnline && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && player.world.uid == world.uid &&
        player.location.jobPoint().let { it.y in 71.8..73.8 && (it.near(bench.station.master, 5.0) || it.near(bench.floor, 4.25)) }

    fun start(player: Player, station: GuildStation = GuildStation.PACKING): Boolean {
        val id = player.uniqueId
        val bench = benches.getValue(station)
        if (closed || player.world.uid != world.uid) return false
        if (!near(player, bench) || !player.location.jobPoint().near(station.master, 5.0)) {
            player.sendActionBar(line(if (station == GuildStation.PACKING) "approach" else "mint-approach"))
            return false
        }
        if (isWorking(id) || busy(id)) {
            player.sendActionBar(line("busy"))
            return false
        }
        if (station == GuildStation.PACKING) pausePaperwork()
        val shift = Shift(player, OriginJobScene(displays, world, station.frame, id), bench)
        shifts[id] = shift
        guarded(shift) {
            player.sendActionBar(line("pending"))
            pay.begin(player, shift.id, ready = {
                guarded(shift) {
                    if (!near(player, bench)) stop(player, silent = true)
                    else if (shift.case == null) {
                        idle.getValue(station).setVisibleFor(id, false)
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
        shift.case = shift.draw()
        shift.training = null
        paint(shift, checkNotNull(shift.case))
    }

    private fun directionHint(shift: Shift): String? {
        val player = shift.player
        val look = player.eyeLocation.direction
        return shift.bench.directionHint(player.location.jobPoint(), JobPoint(look.x, look.y, look.z))
    }

    private fun center(part: JobPart) = if (part.target == GUILD_SEAL) part.at.offset(dy = .11) else part.at
    private fun radius(part: JobPart) = if (part.target == GUILD_SEAL) .29 else
        (maxOf(part.width, part.height, part.depth) * .5 + .07).coerceIn(.18, .30)

    private fun controlsFor(shift: Shift, case: GuildWork) {
        val input = controls ?: return
        val boxes = shift.scene.parts.filter { it.target != null }.associate { part ->
            val p = center(part)
            val r = radius(part)
            part.key to OriginWorkshopAabb(p.x - r, p.y - r, p.z - r, p.x + r, p.y + r, p.z + r)
        }
        input.showBoxes(shift.player, case.id, boxes, GUILD_REACH)
    }

    /** Compare centre-line misses so a generous target never steals a click from its neighbour. */
    private fun aimed(shift: Shift): JobPart? {
        val eye = shift.player.eyeLocation
        val from = eye.jobPoint()
        val direction = eye.direction
        val ray = JobPoint(direction.x, direction.y, direction.z)
        var best: JobPart? = null
        var miss = Double.POSITIVE_INFINITY
        var depth = .0
        for (part in shift.scene.parts) {
            if (part.target == null) continue
            val d = center(part) - from
            val t = d.dot(ray)
            val distanceSquared = d.dot(d)
            if (t <= 0 || distanceSquared > GUILD_REACH * GUILD_REACH) continue
            val distance = distanceSquared - t * t
            val radius = radius(part)
            if (distance <= radius * radius && distance < miss) {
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
        if (!near(player, shift.bench) || directionHint(shift) != null) return false
        if (swing && shift.lastTap == tick) return true
        val case = shift.case ?: return false
        val part = aimed(shift) ?: return false
        if (tick - shift.lastTap < 4) return true
        shift.lastTap = tick
        guarded(shift) {
            if (!case.tap(checkNotNull(part.target))) {
                player.playSound(part.at.inWorld(world), Sound.BLOCK_NOTE_BLOCK_BASS, .36f, .83f)
                player.sendActionBar(orderLine(case.wrong, case))
                shift.nextHint = tick + 20
            } else {
                paint(shift, case)
                if (case.done) {
                    // F may arrive before the ledger acknowledges the completed order.
                    shift.finished++
                    pay.completed(player.uniqueId, shift.id, case.id) { coins ->
                        if (shifts[player.uniqueId] !== shift || shift.case !== case || shift.receipt != null) return@completed
                        shift.receipt = tick
                        val credited = if (shift.minting) "mint-credited" else "credited"
                        player.sendActionBar(if (coins == 0) line(case.prompt) else line(credited, coins))
                    }
                } else {
                    val sound = if (shift.minting) Sound.BLOCK_WOODEN_BUTTON_CLICK_ON else Sound.ITEM_BUNDLE_INSERT
                    player.playSound(part.at.inWorld(world), sound, .5f, 1.3f)
                }
            }
        }
        return true
    }

    private fun update(shift: Shift) {
        val case = shift.case ?: return
        val player = shift.player
        if (case.animating) {
            val prompt = case.prompt
            case.advance()
            if (case is OriginStellaCase && case.step == MintStep.STRIKE && case.elapsed == STELLA_CONTACT) {
                val at = shift.scene.parts.first { it.key == "badge" }.at
                player.playSound(at.inWorld(world), Sound.BLOCK_ANVIL_USE, .29f, 1.47f)
            }
            if (case.done) {
                if (!shift.minting && case.elapsed == 8) player.playSound(shift.bench.table.inWorld(world),
                    Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .4f, .8f)
                val receipt = shift.receipt
                if (receipt != null && case.elapsed >= 26 && tick - receipt >= 18) next(shift)
                else if (case.elapsed >= 300 && receipt == null) {
                    stop(player, silent = true)
                    player.sendActionBar(line("failed"))
                } else if (case.elapsed <= 22) shift.scene.show(shift.bench.frame(case.parts()))
                return
            }
            if (case.prompt != prompt) return paint(shift, case)
            shift.scene.show(shift.bench.frame(case.parts()))
            if (case is OriginStellaCase && case.step == MintStep.STRIKE) shift.bar.progress(case.progress)
            if (shift.scene.parts.none { it.target != null }) return
        }
        val hint = directionHint(shift)
        if (controls?.current(player) == false) controlsFor(shift, case)
        val focus = if (hint == null) aimed(shift)?.target else null
        shift.scene.focus(focus)
        if (hint == null) guildGlint(shift.scene.parts, focus)?.let { shift.glint.guide(player, it.inWorld(world)) }
        if (tick >= shift.nextHint) cue(shift, case, hint)
    }

    private fun paint(shift: Shift, case: GuildWork) {
        shift.scene.focus(null)
        shift.glint.clear()
        shift.scene.show(shift.bench.frame(case.parts()))
        controlsFor(shift, case)
        shift.bar.progress(case.progress)
        cue(shift, case, directionHint(shift))
    }

    private fun cue(shift: Shift, case: GuildWork, hint: String?) {
        shift.nextHint = tick + 16
        val training = pay.training(shift.player.uniqueId)
        if (shift.training != training) {
            shift.training = training
            val rate = if (training) line("training") else line("rate", pay.amount)
            val count = if (shift.minting) "mint-count" else "count"
            shift.bar.name(line(count, shift.finished).appendSpace().appendSpace().append(rate)
                .appendSpace().appendSpace().append(line("exit")))
        }
        shift.player.sendActionBar(if (hint != null) line(hint) else orderLine(case.prompt, case))
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwap(event: PlayerSwapHandItemsEvent) {
        if (event.player.isSneaking || !isWorking(event.player.uniqueId)) return
        if (near(event.player, shifts.getValue(event.player.uniqueId).bench)) event.isCancelled = true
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
            if (!closed && shift.case != null) idle.getValue(shift.bench.station).setVisibleFor(player.uniqueId, true)
            player.hideBossBar(shift.bar)
            if (!silent && player.isOnline) player.sendActionBar(line(if (shift.minting) "mint-stop" else "stop", shift.finished))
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
            furniture.values.forEach(OriginJobScene::close)
            idle.values.forEach(OriginJobScene::close)
            audiences.values.forEach(PacketDisplayAudienceGroup::close)
            audiences.clear()
            controls?.close()
            pay.close()
        }
    }
}
