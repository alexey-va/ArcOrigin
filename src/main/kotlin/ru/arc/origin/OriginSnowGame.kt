package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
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
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialSpace
import ru.arc.paper.scene.SpatialInputProfile
import java.util.UUID

/** A snowball is a temporary prop. Neither the drift nor the player's inventory is modified. */
internal class OriginSnowGame(
    private val world: World, private val displays: PaperPacketDisplays,
    private val drift: (Block) -> Int?, scenery: PaperPacketDisplays = displays, private val santa: () -> OriginSantaScene?,
) : Listener, AutoCloseable {
    private class Hand(val player: Player, val until: Long, val scoops: Int) {
        val scale get() = 1.0 + (scoops - 1) * .35
    }
    private val space = PaperSpatialSpace()
    internal val sculptures = OriginSnowSculptures(world, scenery, displays)
    private val carry = PilloryCarry(displays)
    private val scores = OriginSnowScores(displays)
    val flights = OriginSnowFlights(world, displays, scores, sculptures, santa)
    private val hands = mutableMapOf<UUID, Hand>()
    private val recent = mutableMapOf<UUID, Long>()
    private var controls: OriginJobControls? = null
    var toys: OriginFairToys? = null
        set(value) {
            field?.snow = null
            field = value
            value?.snow = this
        }
    private var tick = 0L

    fun bind(plugin: Plugin) {
        // Native attacks arrive through onAttack. Right click places or reconnects the ball.
        controls = OriginJobControls(plugin, displays, SpatialInputProfile.ENTITY_RIGHT) { click(it, null, true) }
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    fun input(id: UUID) = id in hands || id in recent || sculptures.attached(id) != null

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
        if (block.world !== world || player.world !== world) return false
        val depth = drift(block) ?: return false
        if (!free(player)) {
            if (player.gameMode == GameMode.SPECTATOR || player.isDead || player.isSleeping) return false
            val hint = when {
                !canGreetPublicly(player) -> snowHint("Чтобы лепить, выключи невидимость", "Turn off invisibility to play in the snow", player)
                player.isInsideVehicle -> snowHint("Чтобы лепить, сначала спешься", "Dismount to play in the snow", player)
                else -> snowHint("Сначала закончи текущее занятие", "Finish your current activity first", player)
            }
            player.sendActionBar(hint)
            return false
        }
        if (id in recent) return true
        val top = block.location.add(.5, depth / 8.0, .5)
        if (player.eyeLocation.distanceSquared(top) > 6.5 * 6.5) return false
        if (sculptures.forts.walls.isNotEmpty()) {
            val eye = player.eyeLocation
            if (sculptures.forts.walls.fortHit(eye.toVector(), eye.direction, eye.distance(top)) != null) return true
        }
        recent[id] = tick + 3
        val scoops = (hands[id]?.scoops ?: 0) + 1
        if (scoops >= 4) {
            if (sculptures.begin(player, top.jobPoint())) {
                drop(id)
                OriginSnowEffect.gather(top)
            }
            return true
        }
        sculptures.holding(id)
        val hand = Hand(player, tick + 240, scoops)
        hands[id] = hand
        carry.model(player, OriginSnowEffect.ball(hand.scale))
        aim(player)
        val hint = when {
            scoops == 3 -> snowHint("Ещё раз по снегу и можно катить", "One more scoop to start rolling", player, true)
            scoops == 1 && sculptures.forts.walls.any {
                it.owner == id && it.damaged && it.floors.any { foot -> foot.near(top.jobPoint(), 6.5) }
            } -> snowPatchHint(player)
            else -> snowHint("По снегу — лепить · В цель — бросить", "Pack snow or aim to throw", player, true)
        }
        player.sendActionBar(hint)
        OriginSnowEffect.gather(top)
        return true
    }

    /** Fallback for Creative instant breaks. A break following a pickup must not also throw it. */
    fun protect(player: Player, block: Block): Boolean {
        if (block.world !== world || player.world !== world) return false
        val id = player.uniqueId
        return toys?.owns(player) == true || sculptures.attached(id) != null ||
            shovelFallback(player, false) || gather(player, block)
    }

    /** A packet-only wall may have a native block or entity behind it. Never swing twice for that press. */
    private fun shovelFallback(player: Player, rightClick: Boolean): Boolean {
        val id = player.uniqueId
        if (player.world !== world || id in hands || !player.inventory.itemInMainHand.type.isSnowShovel()) return false
        if (id in recent) return true
        if (!sculptures.active || !free(player) || !sculptures.shovel(player, rightClick)) return false
        recent[id] = tick + 4
        return true
    }

    // The private Interaction around the eye often eats the block event, especially on thin layers.
    private fun aimedDrift(player: Player): Block? {
        val eye = player.eyeLocation
        val ray = eye.direction
        val distance = player.snowReach()
        val end = eye.toVector().add(ray.clone().multiply(distance))
        if (!space.known(world, BoundingBox.of(eye.toVector(), end).expand(.001), player)) return null
        val hit = world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, false) ?: return null
        val block = hit.hitBlock?.takeIf { drift(it) != null } ?: return null
        return block.takeIf { flights.target(player, eye, ray, hit.hitPosition.distance(eye.toVector())) == null }
    }

    private fun click(player: Player, block: Block?, rightClick: Boolean, mainHand: Boolean = true): Boolean {
        val id = player.uniqueId
        if (toys?.owns(player) == true) return true
        if (id in recent) return true
        if (player.world !== world) return false
        val held = hands[id]
        if (held == null) {
            if (sculptures.active && free(player) && sculptures.click(player, rightClick, mainHand)) {
                recent[id] = tick + 4
                return true
            }
            // Thin snow can yield just a swing or an air click, even before a hand exists.
            // Only recover an unobstructed drift. A real block click keeps its own target.
            val snow = block ?: if (player.pitch > 0) aimedDrift(player) else null
            return snow != null && gather(player, snow)
        }
        if (held.player !== player) return false
        if (!free(player)) {
            drop(id)
            return true
        }
        if (rightClick && sculptures.patch(player) { drop(id) }) {
            recent[id] = tick + 5
            return true
        }
        val snow = aimedDrift(player)
        if (snow != null && gather(player, snow)) return true
        drop(id)
        recent[id] = tick + 5
        flights.launch(player, held.scale)
        return true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlock(event: PlayerInteractEvent) {
        if (!event.action.isLeftClick && !event.action.isRightClick) return
        // The toy handler denies the block but leaves native item use enabled during a throw.
        if (toys?.owns(event.player) == true) return
        val hand = event.hand ?: return
        if (hand == EquipmentSlot.OFF_HAND && !event.action.isRightClick) return
        // One press can reach us through both hands. They share the same debounce and aim.
        if (click(event.player, event.clickedBlock, event.action.isRightClick, hand == EquipmentSlot.HAND))
            event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        val playing = input(event.player.uniqueId) || controls?.owns(event.player, event.attacked) == true
        val consumed = if (playing) click(event.player, null, false) else shovelFallback(event.player, false)
        if (consumed) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (input(event.player.uniqueId) || controls?.owns(event.player, event.rightClicked) == true) {
            event.isCancelled = true
            click(event.player, null, true, event.hand == EquipmentSlot.HAND)
        } else if (event.hand == EquipmentSlot.HAND && shovelFallback(event.player, true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUseAt(event: PlayerInteractAtEntityEvent) = onUse(event)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand == EquipmentSlot.HAND && click(event.player, null, false)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onSlot(event: PlayerItemHeldEvent) {
        if (event.newSlot == event.previousSlot) return
        val id = event.player.uniqueId
        drop(id)
        if (sculptures.letGo(id)) recent.remove(id)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDrop(event: PlayerDropItemEvent) {
        val id = event.player.uniqueId
        if (id !in hands && !sculptures.letGo(id)) return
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
        sculptures.leave(id)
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
        sculptures.tick(controls) { it.uniqueId !in hands && free(it) }
        scores.tick(now)
        flights.tick(now)
    }

    override fun close() {
        toys = null
        HandlerList.unregisterAll(this)
        sculptures.close()
        controls?.close()
        controls = null
        hands.clear()
        recent.clear()
        carry.clear()
        flights.close()
        scores.close()
    }
}
