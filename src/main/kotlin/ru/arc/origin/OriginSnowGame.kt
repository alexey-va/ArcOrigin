package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** A snowball is a temporary prop. Neither the drift nor the player's inventory is modified. */
internal class OriginSnowGame(
    private val world: World, private val displays: PaperPacketDisplays,
    private val drift: (Block) -> Int?, private val santa: () -> OriginSantaScene?,
) : Listener, AutoCloseable {
    private class Hand(val player: Player, val until: Long)
    private val carry = PilloryCarry(displays)
    private val scores = OriginSnowScores(displays)
    val flights = OriginSnowFlights(world, displays, scores, santa)
    private val hands = mutableMapOf<UUID, Hand>()
    private val recent = mutableMapOf<UUID, Long>()
    private var controls: OriginJobControls? = null
    private var tick = 0L

    fun bind(plugin: ArcOriginPlugin) {
        controls = OriginJobControls(plugin, displays, ::toss)
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    fun input(id: UUID) = id in hands || id in recent

    private fun free(player: Player) = player.canPlaySnow(world) && !player.isInsideVehicle &&
        !OriginPilloryModule.usingStage(player.uniqueId) && !originBusyElsewhere(player.uniqueId)

    private fun aim(player: Player) {
        val projection = controls ?: return
        if (!projection.current(player)) projection.showBoxes(player, player.uniqueId,
            mapOf("throw" to fairAimBox(player.eyeLocation)), 4.5)
    }

    private fun drop(id: UUID) {
        if (hands.remove(id) == null) return
        controls?.clear(id)
        carry.drop(id)
    }

    private fun gather(player: Player, block: Block): Boolean {
        val id = player.uniqueId
        val depth = drift(block) ?: return false
        if (block.world !== world || !free(player)) return false
        if (input(id)) return true
        val top = block.location.add(.5, depth / 8.0, .5)
        if (player.eyeLocation.distanceSquared(top) > 6.5 * 6.5) return false
        recent[id] = tick + 3
        hands[id] = Hand(player, tick + 240)
        carry.model(player, OriginSnowEffect.ball())
        aim(player)
        OriginSnowEffect.gather(top)
        return true
    }

    /** Fallback for Creative instant breaks. A break following a pickup must not also throw it. */
    fun protect(player: Player, block: Block) = gather(player, block)

    private fun toss(player: Player): Boolean {
        val id = player.uniqueId
        if (id in recent) return true
        if (hands[id]?.player !== player) return false
        drop(id)
        recent[id] = tick + 5
        if (free(player)) flights.launch(player)
        return true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlock(event: PlayerInteractEvent) {
        if (!event.action.isLeftClick && !event.action.isRightClick) return
        if (event.hand != EquipmentSlot.HAND) {
            if (input(event.player.uniqueId)) event.isCancelled = true
            return
        }
        if (toss(event.player) || event.clickedBlock?.let { gather(event.player, it) } == true)
            event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (toss(event.player)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (input(event.player.uniqueId)) {
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) toss(event.player)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUseAt(event: PlayerInteractAtEntityEvent) = onUse(event)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && toss(event.player)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onSlot(event: PlayerItemHeldEvent) {
        if (event.newSlot != event.previousSlot) drop(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDrop(event: PlayerDropItemEvent) {
        val id = event.player.uniqueId
        if (id !in hands) return
        event.isCancelled = true
        drop(id)
        recent[id] = tick + 3
    }

    @EventHandler fun onQuit(event: PlayerQuitEvent) = leave(event.player.uniqueId)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = leave(event.player.uniqueId)
    @EventHandler fun onDeath(event: PlayerDeathEvent) = leave(event.player.uniqueId)

    private fun leave(id: UUID) {
        drop(id)
        recent.remove(id)
        flights.leave(id)
        scores.leave(id)
        santa()?.leave(id)
    }

    fun tick() {
        tick++
        recent.values.removeIf { it <= tick }
        val now = System.currentTimeMillis()
        if (hands.isNotEmpty()) {
            for ((id, hand) in hands.toMap()) {
                if (tick >= hand.until || !free(hand.player)) drop(id)
                else if (tick % 2 == 0L) aim(hand.player)
            }
            carry.tick(now)
        }
        scores.tick(now)
        flights.tick(now)
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        controls?.close()
        controls = null
        hands.clear()
        recent.clear()
        carry.clear()
        flights.close()
        scores.close()
    }
}
