package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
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
        val host = OriginCharmsGame(OriginCharmsLayout(source), world, plugin.propDisplays(), OriginCharmPay())
        game = host
        try {
            host.open()
            Bukkit.getPluginManager().registerEvents(host, plugin)
        } catch (failure: Exception) {
            shutdown()
            throw failure
        }
    }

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
    private val busy: (UUID) -> Boolean = ::originBusyElsewhere,
) : Listener, AutoCloseable {
    private class Shift(val player: Player, val scene: OriginCharmsScene) {
        val id = UUID.randomUUID()
        val deck = CharmDeck()
        val bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS)
        var case: OriginCharmsCase? = null
        var lastTap = 0L
        var nextHint = 0L
        var finished = 0
        var creditedAt: Long? = null
        var trainingShown: Boolean? = null
    }

    private val entrance = OriginCharmsScene(displays, world, layout, null)
    private val shifts = mutableMapOf<UUID, Shift>()
    private val separator = Component.text(" · ", NamedTextColor.GRAY)
    private var tick = 0L
    private var closed = false

    fun open() {
        entrance.entrance { inHall(it) && !isWorking(it.uniqueId) }
        tasks.runTimer(layout.frame.toLong(), layout.frame.toLong()) {
            tick += layout.frame
            if (shifts.isEmpty()) return@runTimer
            for (shift in shifts.values.toList()) {
                if (!inHall(shift.player)) stop(shift.player)
                else guarded(shift) { update(shift) }
            }
        }
    }

    fun isWorking(id: UUID) = id in shifts
    internal fun currentCase(id: UUID) = shifts[id]?.case

    private fun inHall(player: Player) = !closed && player.world.uid == world.uid && player.isOnline && !player.isDead &&
        layout.contains(player.location.charmPoint())

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun onInteract(event: PlayerInteractEvent) {
        if (event.hand != EquipmentSlot.HAND || event.action != Action.LEFT_CLICK_BLOCK && event.action != Action.LEFT_CLICK_AIR) return
        // Even when Spawn disallows breaking, a hit on a private prop is still a valid gesture.
        if (click(event.player)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && click(event.player)) event.isCancelled = true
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

    private fun click(player: Player): Boolean {
        if (!inHall(player)) return false
        val shift = shifts[player.uniqueId]
        if (shift != null && shift.lastTap == tick) return true // block event plus swing, in either order
        val eye = player.eyeLocation
        val from = eye.charmPoint()
        val direction = eye.direction
        val ray = CharmPoint(direction.x, direction.y, direction.z)
        val frame = (shift?.scene ?: entrance).parts
        val hit = frame.mapNotNull { part -> part.hit(from, ray, 4.5)?.let { part to it } }.minByOrNull { it.second }
        val part = hit?.first ?: if (shift == null && captionHit(from, ray)) layout.bottlePart() else return false
        // A forgiving click box cannot extend reach or make a wall transparent.
        val distance = (part.at - from).dot(ray)
        if (distance <= 0.0 || world.rayTraceBlocks(eye, direction, distance, FluidCollisionMode.NEVER, true) != null) return false
        if (!from.near(part.at, layout.reach)) {
            player.sendActionBar(layout.line("approach"))
            return true
        }
        if (shift == null) begin(player) else if (tick - shift.lastTap >= layout.clickGap) {
            shift.lastTap = tick
            guarded(shift) { tap(shift, part) }
        }
        return true
    }

    private fun captionHit(eye: CharmPoint, ray: CharmPoint): Boolean {
        val anchor = layout.bottle.offset(dy = layout.labelHeight)
        return originWorkshopRayAabbHit(eye, ray, OriginWorkshopAabb(
            anchor.x - .98, anchor.y - .06, anchor.z - .98,
            anchor.x + .98, anchor.y + .34, anchor.z + .98,
        ), 4.5) != null
    }

    private fun begin(player: Player) {
        val id = player.uniqueId
        if (busy(id)) {
            player.sendActionBar(layout.line("busy"))
            return
        }
        val shift = Shift(player, OriginCharmsScene(displays, world, layout, id))
        shift.lastTap = tick
        shifts[id] = shift
        guarded(shift) {
            player.sendActionBar(layout.line("pending"))
            pay.begin(player, shift.id, ready = {
                guarded(shift) {
                    if (!inHall(player) || !player.eyeLocation.charmPoint().near(layout.bottle, layout.reach)) {
                        stop(player, silent = true)
                        if (inHall(player)) player.sendActionBar(layout.line("approach"))
                    } else if (busy(id)) {
                        stop(player, silent = true)
                        player.sendActionBar(layout.line("busy"))
                    } else if (shift.case == null) {
                        next(shift)
                        player.showBossBar(shift.bar)
                    }
                }
            }, refused = { if (shifts[id] === shift) stop(player, silent = true) })
        }
    }

    private fun next(shift: Shift) {
        shift.creditedAt = null
        val case = OriginCharmsCase(layout, shift.deck.draw())
        shift.case = case
        shift.trainingShown = null
        render(shift, case, true)
    }

    private fun tap(shift: Shift, part: CharmPart) {
        val case = shift.case ?: return
        val player = shift.player
        if (!case.tap(part.target ?: return)) {
            if (case.stage == CharmStage.DOUBLES) {
                player.sendActionBar(layout.line("wrong"))
                shift.nextHint = tick + 26
                player.playSound(part.at.inWorld(world), Sound.BLOCK_AMETHYST_BLOCK_HIT, .38f, .65f)
            }
            return
        }
        if (case.stage == CharmStage.SEALED) {
            shift.finished++
            pay.completed(player.uniqueId, shift.id, case.id) { coins ->
                if (shifts[player.uniqueId] === shift && shift.case === case && shift.creditedAt == null) {
                    shift.creditedAt = tick
                    player.sendActionBar(if (coins == 0) layout.line("training") else layout.line("credited", coins))
                }
            }
            if (shifts[player.uniqueId] !== shift) return
        }
        val at = part.at.inWorld(world)
        player.spawnParticle(Particle.END_ROD, at, 6, .13, .12, .13, .025)
        player.playSound(at, when {
            case.stage == CharmStage.SEALED -> Sound.BLOCK_ENCHANTMENT_TABLE_USE
            part.material == Material.ENCHANTED_BOOK -> Sound.ITEM_BOOK_PAGE_TURN
            else -> Sound.BLOCK_AMETHYST_BLOCK_CHIME
        }, .52f, 1.24f)
        render(shift, case, true)
    }

    private fun update(shift: Shift) {
        val case = shift.case ?: return
        val player = shift.player
        val before = case.stage
        val count = case.count
        case.advance(player.location.charmPoint(), player.isSneaking)
        if (case.stage == CharmStage.SEALED) {
            val receipt = shift.creditedAt
            if (receipt != null) {
                if (tick - receipt >= layout.result) next(shift)
            } else if (case.elapsed >= 300) {
                stop(player, silent = true)
                player.sendActionBar(layout.line("failed"))
            }
            return
        }
        if (before == CharmStage.TRACE && (count != case.count || before != case.stage)) {
            player.playSound(player.location, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .45f, .95f + count * .18f)
        } else if (before == CharmStage.THAW && before != case.stage) {
            player.playSound(player.location, Sound.BLOCK_GLASS_BREAK, .4f, 1.45f)
        }
        render(shift, case, before != case.stage)
    }

    private fun render(shift: Shift, case: OriginCharmsCase, changed: Boolean) {
        val parts = case.parts()
        shift.scene.show(parts)
        shift.bar.progress(case.progress)
        if ((!changed && tick < shift.nextHint) || (case.stage == CharmStage.SEALED && shift.creditedAt != null)) return
        shift.nextHint = tick + 10
        val training = pay.training(shift.player.uniqueId)
        if (training != shift.trainingShown) {
            shift.trainingShown = training
            val rate = if (training) layout.line("training") else layout.line("rate", pay.amount)
            shift.bar.name(layout.line("count", shift.finished).append(separator).append(rate).append(separator).append(layout.line("exit")))
        }
        var cue = layout.line(case.stage.name.lowercase(), case.count)
        val eye = shift.player.eyeLocation
        val target = case.focus(parts, eye.charmPoint())
        if (target != null) {
            val delta = target - eye.charmPoint()
            val look = eye.direction
            val angle = atan2(look.z * delta.x - look.x * delta.z, look.x * delta.x + look.z * delta.z)
            val modifier = when {
                case.stage != CharmStage.TRACE && case.stage != CharmStage.THAW && delta.dot(delta) < .6 -> "back"
                abs(angle) > 2.45 -> "behind"
                angle > .8 -> "left"
                angle < -.8 -> "right"
                !eye.charmPoint().near(target, layout.reach) -> "approach"
                else -> null
            }
            if (modifier != null) cue = cue.append(separator).append(layout.line(modifier))
        }
        shift.player.sendActionBar(cue)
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
            shift.scene.close()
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
            entrance.close()
            pay.close()
        }
    }
}
