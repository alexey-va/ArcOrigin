package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent
import io.papermc.paper.event.player.PlayerStopUsingItemEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.logging.ArcLogging.warn
import ru.arc.origin.menu.OriginMenus
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import java.util.concurrent.CancellationException

/** One main-hand gesture can produce block, entity, off-hand and swing packets in the same tick. */
internal class OriginFairToys(
    private val world: World, flights: PaperPacketDisplays, scenery: PaperPacketDisplays,
) : Listener, AutoCloseable {
    private val recipes = OriginFairRecipes(world)
    private val planes = OriginPaperFlights(world, flights, originPlaneVisual(), ::receive)
    private val charge = OriginPaperCharge(::ready, ::launch)
    private val chalk = OriginChalk(world, scenery)
    var snow: OriginSnowGame? = null
        set(value) {
            field?.sculptures?.forts?.planeInside = null
            field = value
            value?.sculptures?.forts?.planeInside = planes::intersects
            planes.walls = value?.sculptures?.forts?.walls.orEmpty()
            chalk.walls = planes.walls
        }
    private val recent = mutableMapOf<UUID, Long>()
    private var now = 0L
    private var closed = false
    private var warnAfter = 0L

    fun bind(plugin: Plugin) {
        check(!closed && world.name == GUILD_WORLD)
        recipes.bind(plugin)
        plugin.server.pluginManager.registerEvents(this, plugin)
        planes.bind(plugin) { click(it, true, right = true) }
        world.players.forEach { equip(it) }
    }

    fun input(id: UUID) = !closed && (id in recent || id in charge)

    fun owns(player: Player) = !closed && player.world === world &&
        (input(player.uniqueId) || isFairToy(player.inventory.itemInMainHand))

    private fun ready(player: Player) = !closed && player.canPlaySnow(world) && !player.isInsideVehicle &&
        !OriginPilloryModule.usingStage(player.uniqueId) && !originBusyElsewhere(player.uniqueId)

    private fun receive(player: Player, item: ItemStack): Boolean {
        if (!player.inventory.itemInMainHand.type.isAir || !isOriginPlane(item) || item.amount != 1) return false
        player.inventory.setItemInMainHand(item)
        recent[player.uniqueId] = now + 6
        val note = paperNote(item)
        player.playSound(player.location, Sound.ITEM_BOOK_PAGE_TURN, .6f, 1.65f)
        if (note.isNotEmpty()) player.sendActionBar(Component.text("«$note»", TextColor.color(0xFFE0A6)))
        else player.sendActionBar(snowHint("Самолётик пойман", "Plane caught", player))
        return true
    }

    private fun write(player: Player, held: ItemStack) {
        val slot = player.inventory.heldItemSlot
        val expected = held.clone()
        OriginMenus.beginDialogFlow(player)
        val screen = paperNoteScreen(paperNote(held), player.locale().language == "en", player.hasGuildPack()) { who, text ->
            if (who === player && ready(who) && savePaperNote(who, slot, expected, text)) {
                who.playSound(who.location, Sound.ITEM_BOOK_PAGE_TURN, .65f, 1.15f)
                who.sendActionBar(paperHoldHint(who))
            }
        }
        OriginMenus.openDialog(player, screen)
    }

    private fun click(player: Player, main: Boolean, right: Boolean = false): Boolean {
        if (closed || player.world !== world) return false
        val id = player.uniqueId
        val held = player.inventory.itemInMainHand
        val color = originChalkColor(held)
        if (id in charge || color == null && id in recent) return true
        val plane = color == null && isOriginPlane(held)
        if (!main) return plane || color != null
        if (!plane && color == null && (!planes.active || !held.type.isAir || snow?.input(id) == true)) return false
        if (!ready(player)) {
            if (plane || color != null) {
                val hidden = !canGreetPublicly(player)
                player.sendActionBar(if (hidden) snowHint("Сначала выключи невидимость", "Turn off invisibility first", player)
                    else snowHint("Сначала закончи текущее занятие", "Finish your current activity first", player))
                return true
            }
            return false
        }
        if (color != null) {
            recent[id] = now + 2
            chalk.stroke(player, color, player.isSneaking)
            return true
        }
        if (!plane) return planes.catchPlane(player)
        when {
            player.isSneaking -> {
                recent[id] = now + 6
                write(player, held)
            }
            !right -> launch(player, held, paperThrow(player))
            // Reserve the entity or block packet that can precede native item use.
            // A throw still requires a genuine release.
            else -> charge.begin(player, prepare(player, player.inventory.heldItemSlot, held))
        }
        return true
    }

    private fun launch(player: Player, held: ItemStack, motion: OriginPaperFlight) {
        recent[player.uniqueId] = now + 6
        if (planes.launch(player, held.asOne(), motion)) {
            // The very same sheet can be picked up and flown again, including in Creative.
            player.inventory.setItemInMainHand(if (held.amount == 1) null else held.clone().apply { amount-- })
        } else {
            player.sendActionBar(snowHint("Освободи место для полёта или подбери самолётик",
                "Make room to launch or retrieve a plane", player))
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlock(event: PlayerInteractEvent) {
        if (!event.action.isLeftClick && !event.action.isRightClick) return
        val main = event.hand == EquipmentSlot.HAND
        val right = event.action.isRightClick
        if (!click(event.player, main, right)) return
        event.setUseInteractedBlock(Event.Result.DENY)
        val hold = main && right && charge.using(event.player)
        event.setUseItemInHand(if (hold) Event.Result.ALLOW else Event.Result.DENY)
    }

    @EventHandler
    fun onRelease(event: PlayerStopUsingItemEvent) = charge.release(event)

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onConsume(event: PlayerItemConsumeEvent) {
        if (!isOriginPlane(event.item)) return
        event.isCancelled = true
        charge.cancel(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onBreak(event: BlockBreakEvent) {
        if (event.block.world === world && owns(event.player)) {
            event.isDropItems = false
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (click(event.player, true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (click(event.player, event.hand == EquipmentSlot.HAND, right = true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUseAt(event: PlayerInteractAtEntityEvent) = onUse(event)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && click(event.player, true)) event.isCancelled = true
    }

    // A legacy sheet may move into the hand in the same tick as the first input.
    private fun prepare(player: Player, slot: Int, sheet: ItemStack): ItemStack {
        if (!sheet.needsPlaneHold()) return sheet
        val playable = sheet.clone().apply { enablePlaneHold() }
        player.inventory.setItem(slot, playable)
        return playable
    }

    private fun equip(player: Player, slot: Int = player.inventory.heldItemSlot) {
        if (closed || player.world !== world || player.hasMetadata("NPC")) return
        val sheet = player.inventory.getItem(slot) ?: return
        if (!isOriginPlane(sheet)) return
        prepare(player, slot, sheet)
        if (!input(player.uniqueId)) player.sendActionBar(paperHoldHint(player))
    }

    @EventHandler fun join(event: PlayerJoinEvent) = equip(event.player)

    @EventHandler
    fun changed(event: PlayerInventorySlotChangeEvent) {
        val player = event.player
        if (player.world !== world || event.slot != player.inventory.heldItemSlot) return
        if (isOriginPlane(event.newItemStack) &&
            (!isOriginPlane(event.oldItemStack) || event.newItemStack.needsPlaneHold())) equip(player)
    }

    private fun interrupt(id: UUID) {
        charge.cancel(id)
        chalk.leave(id)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun slot(event: PlayerItemHeldEvent) {
        if (event.newSlot == event.previousSlot) return
        interrupt(event.player.uniqueId)
        equip(event.player, event.newSlot)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun swapped(event: PlayerSwapHandItemsEvent) = interrupt(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleport(event: PlayerTeleportEvent) = interrupt(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun inventory(event: InventoryOpenEvent) = charge.cancel(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun mode(event: PlayerGameModeChangeEvent) = charge.cancel(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR)
    fun dropped(event: PlayerDropItemEvent) {
        val player = event.player
        val id = player.uniqueId
        if (player.world !== world || id !in charge && !isOriginPlane(event.itemDrop.itemStack)) return
        // Some clients follow Q with an arm swing, even when the drop was denied.
        recent[id] = maxOf(now + 2, recent[id] ?: 0L)
        charge.cancel(id)
    }

    @EventHandler fun onQuit(event: PlayerQuitEvent) = leave(event.player.uniqueId)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) {
        leave(event.player.uniqueId)
        equip(event.player)
    }
    @EventHandler fun onDeath(event: PlayerDeathEvent) = leave(event.player.uniqueId)

    private fun leave(id: UUID) {
        recent.remove(id)
        interrupt(id)
        planes.leave(id)
    }

    private fun report(part: String, failure: RuntimeException) {
        if (failure is CancellationException) throw failure
        if (now >= warnAfter) {
            warn("Origin fair {} frame failed: {}", part, failure.javaClass.simpleName)
            warnAfter = now + 1_200
        }
    }

    private inline fun update(part: String, run: () -> Unit) {
        try {
            run()
        } catch (failure: RuntimeException) {
            report(part, failure)
        }
    }

    fun tick() {
        if (closed) return
        now++
        if (recent.isNotEmpty()) recent.values.removeIf { it <= now }
        charge.tick(now) { report("throws", it) }
        update("flights") { planes.tick() }
        update("chalk") { chalk.tick() }
    }

    override fun close() {
        if (closed) return
        closed = true
        snow = null
        HandlerList.unregisterAll(this)
        recent.clear()
        try {
            charge.close()
        } finally {
            try { recipes.close() } finally {
                try { planes.close() } finally { chalk.close() }
            }
        }
    }
}
