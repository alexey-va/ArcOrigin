package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import java.util.UUID

/** An empty hand can only take a prop. The next aimed swing consumes exactly that prop. */
internal class PillorySpectators(
    private val game: OriginPillory,
    private val visuals: OriginPilloryVisuals,
    private val carry: PilloryCarry,
    private val clock: () -> Long,
) : Listener {
    private val nextThrow = mutableMapOf<UUID, Long>()
    private val nextHit = mutableMapOf<PilloryKind, Long>()
    private val ignoreSwing = mutableMapOf<UUID, Long>()
    private var nextCleanup = 0L

    private fun near(player: Player) = player.world.uid == game.world.uid && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && player.location.distanceSquared(game.settings.exit) <= 17 * 17

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (game.seated(event.player) != null) {
            event.isCancelled = true
            return
        }
        if (game.sentences.isEmpty() || !near(event.player)) return
        val target = event.attacked as? Player
        if (target != null && game.seated(target) != null) {
            event.isCancelled = true
            interact(event.player)
        } else {
            // A real entity between the viewer and a virtual fixture owns the hit.
            if (carry.held(event.player.uniqueId) != null) event.isCancelled = true
            ignoreNextSwing(event.player)
        }
    }

    private fun ignoreNextSwing(player: Player) {
        if (game.sentences.isNotEmpty() && near(player)) ignoreSwing[player.uniqueId] = clock() + 120
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) = ignoreNextSwing(event.player)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDrop(event: PlayerDropItemEvent) {
        // The client sends a swing after Q too. Protect the real slot while a prop covers the hand.
        ignoreNextSwing(event.player)
        val id = event.player.uniqueId
        if (carry.held(id) == null) return
        event.isCancelled = true
        carry.drop(id)
    }

    // A Creative click on a virtual pile also reaches the solid ground underneath it.
    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlock(event: PlayerInteractEvent) {
        if (event.action.isRightClick) {
            ignoreNextSwing(event.player)
            return
        }
        if (event.hand != EquipmentSlot.HAND || !event.action.isLeftClick) return
        if (event.action == Action.LEFT_CLICK_BLOCK) ignoreSwing.remove(event.player.uniqueId)
        if (!suppressed(event.player) && interact(event.player))
            event.isCancelled = true
    }

    // Swing packets also follow successful right-clicks. Keep the fallback for Creative and air hits.
    private fun suppressed(player: Player) = (ignoreSwing[player.uniqueId] ?: 0L) > clock()

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (event.hand != EquipmentSlot.HAND || game.sentences.isEmpty() || suppressed(event.player)) return
        if (game.seated(event.player) != null) event.isCancelled = true else interact(event.player)
    }

    private fun interact(player: Player): Boolean {
        if (game.sentences.isEmpty() || !near(player) || game.seated(player) != null) return false
        val now = clock()
        if (game.sentences.none { game.shown(it.kind) && it.until > now }) return false
        val eye = player.eyeLocation
        val ray = eye.direction
        val origin = eye.toVector()
        for ((item, at) in game.settings.piles) {
            if (eye.distanceSquared(at) > 36.0) continue
            val hit = BoundingBox.of(at.toVector().add(Vector(0.0, .39, 0.0)), .72, .39, .66)
                .rayTrace(origin, ray, 4.5) ?: continue
            if (blocked(eye, ray, hit.hitPosition.distance(origin))) return false
            if (carry.held(player.uniqueId) != item) {
                carry.take(player, item)
                player.playSound(eye, Sound.ENTITY_ITEM_PICKUP, .44f, if (item == PilloryThrow.TOMATO) 1.18f else .7f)
            }
            return true
        }
        val item = carry.held(player.uniqueId) ?: return false
        var nearest = 100.0
        var selected: PillorySentence? = null
        for (sentence in game.sentences) {
            if (!game.shown(sentence.kind) || sentence.until <= now) continue
            val feet = game.settings.feet.getValue(sentence.kind)
            val y = if (sentence.kind == PilloryKind.HANGING) 2.15 else 1.05
            val hit = BoundingBox.of(feet.toVector().add(Vector(0.0, y, 0.0)), .76, 1.05, .76)
                .rayTrace(origin, ray, 10.0) ?: continue
            val distance = hit.hitPosition.distanceSquared(origin)
            if (distance < nearest) {
                selected = sentence
                nearest = distance
            }
        }
        val record = selected ?: return false
        val kind = record.kind
        val target = Bukkit.getPlayer(record.id) ?: return false
        if (!game.inPlace(target, kind) || !player.canSee(target) || target.isDead) return false
        val centre = game.settings.feet.getValue(kind).clone().add(0.0, if (kind == PilloryKind.HANGING) 2.34 else 1.31, 0.0)
        val direction = centre.toVector().subtract(origin)
        val distance = direction.length()
        if (distance !in .8..10.0 || blocked(eye, direction, distance)) return false
        if ((nextThrow[player.uniqueId] ?: 0L) > now || (nextHit[kind] ?: 0L) > now) return true
        nextThrow[player.uniqueId] = now + 1200
        nextHit[kind] = now + 250
        val horizontal = direction.setY(0.0)
        if (horizontal.lengthSquared() > .001) centre.subtract(horizontal.normalize().multiply(.32))
        carry.drop(player.uniqueId)
        visuals.throwAt(kind, item, originPilloryRelease(player), centre)
        return true
    }

    private fun blocked(eye: Location, ray: Vector, distance: Double) =
        game.world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null

    fun tick() {
        val now = clock()
        if (now >= nextCleanup) {
            nextCleanup = now + 500
            nextThrow.values.removeIf { it <= now }
            ignoreSwing.values.removeIf { it <= now }
            for (id in carry.holders) if (Bukkit.getPlayer(id)?.let(::near) != true) drop(id)
        }
        carry.tick()
    }

    @EventHandler fun onQuit(event: PlayerQuitEvent) = drop(event.player.uniqueId)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = drop(event.player.uniqueId)
    @EventHandler fun onDeath(event: PlayerDeathEvent) = drop(event.player.uniqueId)

    fun drop(id: UUID) {
        nextThrow.remove(id)
        ignoreSwing.remove(id)
        carry.drop(id)
    }

    fun clear() {
        nextThrow.clear()
        nextHit.clear()
        ignoreSwing.clear()
        carry.clear()
    }
}
