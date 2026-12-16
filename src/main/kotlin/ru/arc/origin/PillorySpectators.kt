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

private const val PILE_REACH = 4.5

internal fun originPilloryPileBounds(at: Location): OriginWorkshopAabb {
    val sideways = at.yaw % 180f != 0f
    val x = if (sideways) .66 else .72
    val z = if (sideways) .72 else .66
    return OriginWorkshopAabb(at.x - x, at.y, at.z - z, at.x + x, at.y + .78, at.z + z)
}

/** Either click takes a prop. A left click throws at the closest visible target. */
internal class PillorySpectators(
    private val game: OriginPillory,
    private val visuals: OriginPilloryVisuals,
    private val carry: PilloryCarry,
    private val clock: () -> Long,
) : Listener {
    private enum class Click { ATTACK, PICKUP, OFF_HAND }

    private val nextThrow = mutableMapOf<UUID, Long>()
    // The permanent prop has its own cooldown and never occupies a sentencing slot.
    private val nextHit = mutableMapOf<PilloryKind?, Long>()
    private val ignoreSwing = mutableMapOf<UUID, Long>()
    private var nextCleanup = 0L
    private val piles = game.settings.piles.mapValues { originPilloryPileBounds(it.value) }
    private val boxes = buildMap {
        for ((item, bounds) in piles) putAll(originWorkshopInputBoxes(item.name, bounds))
    }
    private var pilePlugin: ArcOriginPlugin? = null
    private var controls: OriginJobControls? = null
    private var viewers = mutableSetOf<UUID>()
    private var nextControls = 0L

    fun bindPiles(plugin: ArcOriginPlugin) {
        pilePlugin = plugin
    }

    // With both hands empty an air miss sends no use packet. Project the same input boxes into native reach.
    private fun updateControls() {
        val plugin = pilePlugin ?: return
        val nearby = mutableSetOf<UUID>()
        for (at in game.settings.piles.values) for (player in game.world.getNearbyPlayers(at, 6.0)) {
            val id = player.uniqueId
            if (id in nearby || Bukkit.getPlayer(id) !== player || !near(player) || game.seated(player) != null) continue
            if (player.eyeLocation.distanceSquared(at) > 36.0) continue
            val input = controls ?: OriginJobControls(plugin, plugin.propDisplays()) { interact(it, Click.PICKUP) }
                .also { controls = it }
            nearby.add(id)
            if (!input.current(player)) input.showBoxes(player, id, boxes, PILE_REACH)
        }
        for (id in viewers) if (id !in nearby) controls?.clear(id)
        viewers = nearby
    }

    private fun near(player: Player) = player.world.uid == game.world.uid && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && player.location.distanceSquared(game.settings.exit) <= 17 * 17

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (game.seated(event.player) != null) {
            event.isCancelled = true
            return
        }
        if (!game.hasTargets || !near(event.player)) return
        if (controls?.owns(event.player, event.attacked) == true) {
            // Let the native control receive this attack even when swapping a held prop.
            ignoreNextSwing(event.player)
            return
        }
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
        if (game.hasTargets && near(player)) ignoreSwing[player.uniqueId] = clock() + 120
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
            val click = when (event.hand) {
                EquipmentSlot.HAND -> Click.PICKUP
                EquipmentSlot.OFF_HAND -> Click.OFF_HAND
                else -> return
            }
            if (interact(event.player, click)) event.isCancelled = true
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
        if (event.hand != EquipmentSlot.HAND || !game.hasTargets || suppressed(event.player)) return
        if (game.seated(event.player) != null) event.isCancelled = true else interact(event.player)
    }

    private fun interact(player: Player, click: Click = Click.ATTACK): Boolean {
        if (!game.hasTargets || !near(player) || game.seated(player) != null) return false
        val now = clock()
        if (game.settings.relic == null && game.sentences.none { game.shown(it.kind) && it.until > now }) return false
        val eye = player.eyeLocation
        val ray = eye.direction
        val origin = eye.toVector()
        val from = eye.jobPoint()
        val aim = JobPoint(ray.x, ray.y, ray.z)
        var depth = PILE_REACH
        var pile: PilloryThrow? = null
        for ((item, bounds) in piles) {
            depth = originWorkshopRayAabbHit(from, aim, bounds, depth) ?: continue
            pile = item
        }
        if (pile != null) {
            if (blocked(eye, ray, depth)) return false
            val held = carry.held(player.uniqueId)
            if (click == Click.OFF_HAND) return held == pile
            if (held != pile) {
                carry.take(player, pile)
                player.playSound(eye, Sound.ENTITY_ITEM_PICKUP, .44f, if (pile == PilloryThrow.TOMATO) 1.18f else .7f)
            }
            return true
        }
        if (click != Click.ATTACK) return false
        val item = carry.held(player.uniqueId) ?: return false
        var nearest = 10.0
        var selected: PillorySentence? = null
        var board: Location? = null
        for (sentence in game.sentences) {
            if (!game.shown(sentence.kind) || sentence.until <= now) continue
            if (sentence.kind == PilloryKind.DUNK) {
                val at = game.anchor(sentence)
                val centre = PilloryDunk.target(at).toVector()
                val sideways = at.yaw % 180f != 0f
                val face = BoundingBox.of(centre, if (sideways) .05 else .5, .5, if (sideways) .5 else .05)
                face.rayTrace(origin, ray, nearest)?.let {
                    nearest = it.hitPosition.distance(origin)
                    selected = sentence
                    board = it.hitPosition.toLocation(game.world)
                }
            }
            val centre = game.bodyCentre(sentence).toVector()
            val box = if (sentence.kind == PilloryKind.DUNK || sentence.kind == PilloryKind.SPIN) {
                BoundingBox.of(centre, .56, .8, .56)
            } else {
                centre.y -= if (sentence.kind == PilloryKind.HANGING) .19 else .26
                BoundingBox.of(centre, .76, 1.05, .76)
            }
            box.rayTrace(origin, ray, nearest)?.let {
                selected = sentence
                nearest = it.hitPosition.distance(origin)
                board = null
            }
        }
        game.settings.relic?.let { PilloryRelic.hit(it, from, aim, nearest) }?.let { distance ->
            if (distance !in .8..10.0 || blocked(eye, ray, distance)) return false
            if (cooling(player, null, now)) return true
            val fromHand = originPilloryRelease(player)
            carry.drop(player.uniqueId)
            visuals.throwAtRelic(item, fromHand, eye.clone().add(ray.clone().multiply(distance)))
            return true
        }
        val record = selected ?: return false
        val kind = record.kind
        val target = Bukkit.getPlayer(record.id) ?: return false
        if (!game.inPlace(target, kind) || !player.canSee(target) || target.isDead) return false
        val hitBoard = board != null
        if (hitBoard && (item != PilloryThrow.TOMATO || game.moving(kind) || visuals.boardPending())) return false
        val centre = board ?: game.bodyCentre(record)
        val direction = centre.toVector().subtract(origin)
        val distance = direction.length()
        if (distance !in .8..10.0 || blocked(eye, ray, nearest) || blocked(eye, direction, distance)) return false
        if (cooling(player, kind, now)) return true
        val fromHand = originPilloryRelease(player)
        carry.drop(player.uniqueId)
        if (hitBoard) {
            visuals.throwAtBoard(fromHand, centre) { game.dunk(record.id) }
        } else {
            val horizontal = direction.setY(0.0)
            if (horizontal.lengthSquared() > .001) centre.subtract(horizontal.normalize().multiply(.32))
            visuals.throwAt(kind, item, fromHand, centre)
        }
        return true
    }

    private fun cooling(player: Player, kind: PilloryKind?, now: Long): Boolean {
        if ((nextThrow[player.uniqueId] ?: 0L) > now || (nextHit[kind] ?: 0L) > now) return true
        nextThrow[player.uniqueId] = now + 1200
        nextHit[kind] = now + 250
        return false
    }

    private fun blocked(eye: Location, ray: Vector, distance: Double) =
        game.world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null

    fun tick() {
        val now = clock()
        if (now >= nextControls) {
            updateControls()
            nextControls = now + if (viewers.isEmpty()) 400 else 100
        }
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
        if (viewers.remove(id)) controls?.clear(id)
        carry.drop(id)
    }

    fun clear() {
        nextThrow.clear()
        nextHit.clear()
        ignoreSwing.clear()
        carry.clear()
        nextControls = 0L
        val input = controls ?: return
        controls = null
        try {
            viewers.forEach(input::clear)
        } finally {
            viewers.clear()
            input.close()
        }
    }
}
