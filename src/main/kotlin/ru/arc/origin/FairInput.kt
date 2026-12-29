package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInputEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.BoundingBox
import java.util.UUID

// An empty-handed client cannot right-click air. Only the person holding a mug or
// waiting in the sling gets this private control. Aim is sampled again at the actual click.
internal fun fairAimBox(eye: Location): OriginWorkshopAabb {
    // Centre it on the eye, not on the previous look ray. A turn and a click can
    // arrive in one packet batch, before the next projection on a walking player.
    val r = .85
    return OriginWorkshopAabb(eye.x - r, eye.y - r, eye.z - r, eye.x + r, eye.y + r, eye.z + r)
}

/** Native interaction carriers make empty-hand right clicks possible. Always pick again against the current pose. */
internal class FairInput(plugin: ArcOriginPlugin, private val fair: FairPlay) : Listener, AutoCloseable {
    private val controls = OriginJobControls(plugin, fair.renderer, ::click)
    private val hints = mutableMapOf<UUID, OriginJobGlint>()
    private class Gesture(val tick: Int, val mug: Boolean = false)
    private val recent = mutableMapOf<UUID, Gesture>()
    private val leaving = mutableSetOf<UUID>()
    private val landing = mutableMapOf<UUID, Int>()
    private var now = 0

    fun guardLanding(id: UUID) { landing[id] = now + 60 }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onFall(event: EntityDamageEvent) {
        if (event.cause == EntityDamageEvent.DamageCause.FALL &&
            (landing.remove(event.entity.uniqueId) ?: return) >= now) event.isCancelled = true
    }

    fun used(id: UUID) = recent[id]?.let { now - it.tick in 0..3 } == true

    // INTERACT_AT, INTERACT and the swing can all describe one throw. Keep the
    // same input owner through the last packet, even after the hand is empty.
    fun mugInput(id: UUID) = fair.owner(id) is FairTavern || recent[id]?.mug == true && used(id)

    fun tick(t: Int, players: List<Player>) {
        now = t
        for (id in leaving.toList()) fair.leave(id)
        if (t % 2 != 0) return
        landing.entries.removeIf { now > it.value }
        recent.entries.removeIf { now - it.value.tick > 3 }
        val visible = mutableSetOf<UUID>()
        for (player in players) {
            val id = player.uniqueId
            if (OriginPortalsModule.snowInput(id)) continue
            if (fair.owner(id)?.freeAim(id) == true) {
                visible += id
                hints.getOrPut(id) { OriginJobGlint() }.clear()
                controls.showBoxes(player, id, mapOf("aim" to fairAimBox(player.eyeLocation)), REACH)
                continue
            }
            val targets = fair.targets(player)
            if (targets.isEmpty()) continue
            visible += id
            // A neighbouring mug can enter range or be taken while a click is in flight.
            // Each place in the tavern has a unique key independent of the visible list.
            val mugs = targets.all { it.first is FairTavern }
            val boxes = buildMap {
                targets.forEachIndexed { i, (_, target) ->
                    val key = if (mugs) "tavern-${target.key}" else "$i-${target.key}"
                    putAll(originWorkshopInputBoxes(key, target.bounds()))
                }
            }
            controls.showBoxes(player, id, boxes, REACH, keepMatching = mugs)
            val eye = player.eyeLocation
            val nearest = targets.minBy { it.second.center.distanceSquared(eye) }.second
            hints.getOrPut(id) { OriginJobGlint() }.guide(player, nearest.center)
        }
        for (id in hints.keys.toList()) if (id !in visible) clear(id)
    }

    // The guest's plate has a larger Interaction than the entire table. Let the dining
    // listener forward both buttons, but only give up the plate for a mug inside that box.
    fun takeAtPlate(player: Player, plate: BoundingBox): Boolean = click(player, plate)

    private fun click(player: Player, plate: BoundingBox? = null): Boolean {
        val id = player.uniqueId
        if (OriginPortalsModule.snowInput(id)) return false
        if (used(id)) return plate == null
        val owner = fair.owner(id)
        if (plate != null && owner != null || plate == null && owner == null && id !in hints) return false
        if (!fair.eligible(player)) return false
        val eye = player.eyeLocation
        var distance = REACH
        var selected: FairAct? = null
        var key = ""
        for ((act, target) in fair.targets(player)) {
            if (plate != null && (act !is FairTavern || !plate.contains(target.center.toVector()))) continue
            distance = target.hit(eye, distance) ?: continue
            selected = act
            key = target.key
        }
        if (selected != null && player.world.rayTraceBlocks(eye, eye.direction, distance, FluidCollisionMode.NEVER, true) != null) {
            selected = null
            key = ""
        }
        val act = selected ?: owner ?: return false
        recent[id] = Gesture(now, act is FairTavern)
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
            fair.owner(event.player.uniqueId)?.freeAim(event.player.uniqueId) != true && yieldToWorld(event.player)) return
        if (click(event.player)) event.isCancelled = true
    }

    // Shops and workstations retain their own right-click. Suppress the swing following this packet.
    private fun yieldToWorld(player: Player): Boolean {
        val id = player.uniqueId
        if (!fair.occupied(id) || fair.hasSeat(id)) return false
        fair.leave(id)
        recent[id] = Gesture(now)
        return true
    }

    // A mug can be aimed through a private control, at a real diner, or at a
    // plate's Interaction. In all three cases use the current view ray.
    private fun aimClick(player: Player, mainHand: Boolean, control: Boolean): Boolean {
        val id = player.uniqueId
        if (!mugInput(id) && (!control || fair.owner(id)?.freeAim(id) != true)) return false
        if (mainHand) click(player)
        return true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUseAt(event: PlayerInteractAtEntityEvent) {
        if (aimClick(event.player, event.hand == EquipmentSlot.HAND, controls.owns(event.player, event.rightClicked))) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) {
        val control = controls.owns(event.player, event.rightClicked)
        if (aimClick(event.player, event.hand == EquipmentSlot.HAND, control)) {
            event.isCancelled = true
            return
        }
        if (control) return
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
        val control = controls.owns(event.player, event.attacked)
        if (aimClick(event.player, true, control)) {
            event.isCancelled = true
            return
        }
        if (control) return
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

    @EventHandler
    fun onInput(event: PlayerInputEvent) {
        if (!event.input.isJump || event.input.isSneak || event.player.currentInput.isJump) return
        val player = event.player
        val id = player.uniqueId
        val ride = fair.owner(id) as? FairCatapult ?: return
        if (ride.freeAim(id) && fair.eligible(player)) ride.click(player, "")
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        val id = player.uniqueId
        if (!fair.isSeat(id, event.dismounted)) return
        if (!event.isCancellable) {
            if (fair.owner(id) is FairCatapult) {
                player.fallDistance = 0f
                guardLanding(id)
            }
            return
        }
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
        recent[id] = Gesture(now)
    }

    private fun reset(id: UUID) {
        fair.leave(id)
        landing.remove(id)
    }

    // The listener cannot catch the first fall after logout or plugin shutdown.
    // Only an unresolved, airborne emergency exit needs a vanilla effect that
    // survives saving and has its own expiry. Normal landings never get it.
    private fun finishLanding(player: Player) {
        if ((landing.remove(player.uniqueId) ?: return) < now || player.isDead || player.isInsideVehicle) return
        val feet = player.location
        if (feet.isChunkLoaded && !feet.subtract(.0, .1, .0).block.isPassable) return
        player.fallDistance = 0f
        player.addPotionEffect(PotionEffect(PotionEffectType.SLOW_FALLING, 12 * 20, 0, false, false, false))
    }

    @EventHandler fun onQuit(event: PlayerQuitEvent) {
        fair.leave(event.player.uniqueId)
        finishLanding(event.player)
    }
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = reset(event.player.uniqueId)
    @EventHandler fun onDeath(event: PlayerDeathEvent) = reset(event.player.uniqueId)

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
        landing.keys.toList().forEach { id -> Bukkit.getPlayer(id)?.let(::finishLanding) }
        landing.clear()
        recent.clear()
        controls.close()
    }

    private companion object { const val REACH = 4.5 }
}
