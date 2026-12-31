package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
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
        planes.bind(plugin) { click(it, true) }
    }

    fun input(id: UUID) = !closed && id in recent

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
                who.sendActionBar(originRightClick.appendSpace().append(snowHint("Запустить", "Launch", who)))
            }
        }
        OriginMenus.openDialog(player, screen)
    }

    private fun click(player: Player, main: Boolean): Boolean {
        if (closed || player.world !== world) return false
        val id = player.uniqueId
        val held = player.inventory.itemInMainHand
        val color = originChalkColor(held)
        if (color == null && id in recent) return true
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
        recent[id] = now + 6
        if (player.isSneaking) write(player, held)
        else if (planes.launch(player, held.asOne())) {
            // The very same sheet can be picked up and flown again, including in Creative.
            player.inventory.setItemInMainHand(if (held.amount == 1) null else held.clone().apply { amount-- })
        } else {
            player.sendActionBar(snowHint("Освободи место для полёта или подбери самолётик",
                "Make room to launch or retrieve a plane", player))
        }
        return true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlock(event: PlayerInteractEvent) {
        if (!event.action.isLeftClick && !event.action.isRightClick) return
        if (click(event.player, event.hand == EquipmentSlot.HAND)) event.isCancelled = true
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
        if (click(event.player, event.hand == EquipmentSlot.HAND)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUseAt(event: PlayerInteractAtEntityEvent) = onUse(event)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && click(event.player, true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun slot(event: PlayerItemHeldEvent) {
        if (event.newSlot != event.previousSlot) chalk.leave(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun swapped(event: PlayerSwapHandItemsEvent) = chalk.leave(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleport(event: PlayerTeleportEvent) = chalk.leave(event.player.uniqueId)

    @EventHandler fun onQuit(event: PlayerQuitEvent) = leave(event.player.uniqueId)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = leave(event.player.uniqueId)
    @EventHandler fun onDeath(event: PlayerDeathEvent) = leave(event.player.uniqueId)

    private fun leave(id: UUID) {
        recent.remove(id)
        chalk.leave(id)
        planes.leave(id)
    }

    private inline fun update(part: String, run: () -> Unit) {
        try {
            run()
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            if (now >= warnAfter) {
                warn("Origin fair {} frame failed: {}", part, failure.javaClass.simpleName)
                warnAfter = now + 1_200
            }
        }
    }

    fun tick() {
        if (closed) return
        now++
        if (recent.isNotEmpty()) recent.values.removeIf { it <= now }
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
            recipes.close()
        } finally {
            try { planes.close() } finally { chalk.close() }
        }
    }
}
