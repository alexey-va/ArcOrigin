package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.FluidCollisionMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot
import java.util.UUID

/** Native interaction carriers make empty-hand right clicks possible. Always pick again against the current pose. */
internal class FairInput(plugin: ArcOriginPlugin, private val fair: FairPlay) : Listener, AutoCloseable {
    private val controls = OriginJobControls(plugin, fair.renderer, ::click)
    private val hints = mutableMapOf<UUID, OriginJobGlint>()
    private val recent = mutableMapOf<UUID, Int>()
    private val leaving = mutableSetOf<UUID>()
    private val landing = mutableMapOf<UUID, Int>()
    private var now = 0

    fun guardLanding(id: UUID) { landing[id] = now + 60 }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onFall(event: EntityDamageEvent) {
        if (event.cause == EntityDamageEvent.DamageCause.FALL &&
            (landing.remove(event.entity.uniqueId) ?: return) >= now) event.isCancelled = true
    }

    fun used(id: UUID) = recent[id]?.let { now - it in 0..3 } == true

    fun tick(t: Int, players: List<Player>) {
        now = t
        for (id in leaving.toList()) fair.leave(id)
        if (t % 2 != 0) return
        landing.entries.removeIf { now > it.value }
        recent.entries.removeIf { now - it.value > 3 }
        val visible = mutableSetOf<UUID>()
        for (player in players) {
            val targets = fair.targets(player)
            if (targets.isEmpty()) continue
            val id = player.uniqueId
            visible += id
            val boxes = buildMap {
                targets.forEachIndexed { i, (_, target) ->
                    putAll(originWorkshopInputBoxes("$i-${target.key}", target.bounds()))
                }
            }
            controls.showBoxes(player, id, boxes, REACH)
            val eye = player.eyeLocation
            val nearest = targets.minBy { it.second.center.distanceSquared(eye) }.second
            hints.getOrPut(id) { OriginJobGlint() }.guide(player, nearest.center)
        }
        for (id in hints.keys.toList()) if (id !in visible) clear(id)
    }

    private fun click(player: Player): Boolean {
        val id = player.uniqueId
        if (used(id)) return true
        val owner = fair.owner(id)
        if (owner == null && id !in hints) return false
        if (!fair.eligible(player)) return false
        val eye = player.eyeLocation
        var distance = REACH
        var selected: FairAct? = null
        var key = ""
        for ((act, target) in fair.targets(player)) {
            distance = target.hit(eye, distance) ?: continue
            selected = act
            key = target.key
        }
        if (selected != null && player.world.rayTraceBlocks(eye, eye.direction, distance, FluidCollisionMode.NEVER, true) != null) {
            selected = null
            key = ""
        }
        val act = selected ?: owner ?: return false
        recent[id] = now
        act.click(player, key)
        return true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlock(event: PlayerInteractEvent) {
        if (!event.action.isLeftClick && !event.action.isRightClick) return
        if (event.hand != EquipmentSlot.HAND) {
            if (fair.blocksInput(event.player.uniqueId)) event.isCancelled = true
            return
        }
        @Suppress("DEPRECATION")
        if (event.action.isRightClick && event.clickedBlock?.type?.isInteractable == true &&
            yieldToWorld(event.player)) return
        if (click(event.player)) event.isCancelled = true
    }

    // Shops and workstations retain their own right-click. Suppress the swing following this packet.
    private fun yieldToWorld(player: Player): Boolean {
        val id = player.uniqueId
        if (!fair.occupied(id) || fair.hasSeat(id)) return false
        fair.leave(id)
        recent[id] = now
        return true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (controls.owns(event.player, event.rightClicked)) return
        if ((event.rightClicked !is Player || event.rightClicked.hasMetadata("NPC")) && yieldToWorld(event.player)) return
        val id = event.player.uniqueId
        if (!fair.blocksInput(id)) return
        if (event.rightClicked is Player && !event.rightClicked.hasMetadata("NPC") && event.hand == EquipmentSlot.HAND) {
            click(event.player)
        }
        event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (controls.owns(event.player, event.attacked)) return
        if (event.attacked.hasMetadata("NPC") && yieldToWorld(event.player)) return
        if (fair.blocksInput(event.player.uniqueId)) {
            event.isCancelled = true
            click(event.player)
        } else if (fair.hasSeat(event.attacked.uniqueId)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        fair.swing(event.player.uniqueId)
        if (click(event.player)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        if (!fair.isSeat(player.uniqueId, event.dismounted) || !event.isCancellable) return
        // A voluntary exit must first stop the mechanism. Never tear down a carrier from inside its dismount.
        event.isCancelled = true
        leaving += player.uniqueId
    }

    @EventHandler(ignoreCancelled = true)
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (event.isSneaking && fair.occupied(event.player.uniqueId)) leaving += event.player.uniqueId
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHeld(event: PlayerItemHeldEvent) {
        if (event.newSlot != event.previousSlot && !fair.hasSeat(event.player.uniqueId) &&
            fair.occupied(event.player.uniqueId)) fair.leave(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDrop(event: PlayerDropItemEvent) {
        val id = event.player.uniqueId
        if (!fair.occupied(id)) return
        event.isCancelled = true
        if (!fair.hasSeat(id)) fair.leave(id)
        recent[id] = now
    }

    @EventHandler fun onQuit(event: PlayerQuitEvent) = fair.leave(event.player.uniqueId)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = fair.leave(event.player.uniqueId)
    @EventHandler fun onDeath(event: PlayerDeathEvent) = fair.leave(event.player.uniqueId)

    private fun clear(id: UUID) {
        hints.remove(id)
        controls.clear(id)
    }

    fun forget(id: UUID) {
        clear(id)
        leaving.remove(id)
        recent.remove(id)
    }

    override fun close() {
        hints.clear()
        leaving.clear()
        landing.clear()
        recent.clear()
        controls.close()
    }

    private companion object { const val REACH = 4.5 }
}
