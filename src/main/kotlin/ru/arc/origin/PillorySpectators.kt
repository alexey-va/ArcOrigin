package ru.arc.origin

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Entity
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
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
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

/** A prop is consumed by a throw even when there is no eligible target. */
internal class PillorySpectators(
    private val game: OriginPillory,
    private val visuals: OriginPilloryVisuals,
    private val carry: PilloryCarry,
    private val clock: () -> Long,
) : Listener {
    private data class Gesture(val until: Long, val consumedUse: Boolean)
    private data class PileClick(val item: PilloryThrow, val until: Long)

    private val nextThrow = mutableMapOf<UUID, Long>()
    // Each player has a separate cooldown. The fair props share the short null cooldown.
    private val nextHit = mutableMapOf<UUID?, Long>()
    private val ignoreSwing = mutableMapOf<UUID, Gesture>()
    private val pileClicks = mutableMapOf<UUID, PileClick>()
    private val replies = mutableMapOf<PilloryKind, PilloryReply>()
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
            if (id in nearby || OriginPortalsModule.snowInput(id) || Bukkit.getPlayer(id) !== player || !near(player) || game.seated(player) != null || game.fair?.occupied(id) == true) continue
            if (player.eyeLocation.distanceSquared(at) > 36.0) continue
            val input = controls ?: OriginJobControls(plugin, plugin.propDisplays(), ::onPile)
                .also { controls = it }
            nearby.add(id)
            if (!input.current(player)) input.showBoxes(player, id, boxes, PILE_REACH)
        }
        for (id in viewers) if (id !in nearby) controls?.clear(id)
        viewers = nearby
    }

    private fun near(player: Player) = player.world.uid == game.world.uid && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && player.location.distanceSquared(game.settings.exit) <= 17 * 17

    internal fun canTargetPlayer(thrower: Player, target: Player) =
        target.uniqueId != thrower.uniqueId && Bukkit.getPlayer(target.uniqueId) === target &&
            target.isOnline && !target.hasMetadata("NPC") && near(target) && !target.isInvisible && thrower.canSee(target) &&
            !game.active(target.uniqueId)

    fun offerReply(player: Player, kind: PilloryKind, hit: PilloryHit, now: Long) {
        val reply = PilloryReply(player, hit.thrower, hit.item, now)
        replies[kind] = reply
        showReply(kind, reply, now)
    }

    private fun showReply(kind: PilloryKind, reply: PilloryReply, now: Long) {
        reply.hint(now, !reply.thrown && !onCooldown(reply.player, reply.thrower.uniqueId, now) &&
            canTargetPlayer(reply.player, reply.thrower),
            !reply.spoken && !reply.player.isSneaking && visuals.canRetort(kind))
    }

    fun clearReply(kind: PilloryKind) {
        replies.remove(kind)?.clear()
    }

    private fun reply(player: Player, kind: PilloryKind): PilloryReply? {
        val reply = replies[kind] ?: return null
        return reply.takeIf { it.player === player && it.until > clock() && player.isOnline && !player.isDead &&
            player.gameMode != GameMode.SPECTATOR && game.inPlace(player, kind) }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onSwap(event: PlayerSwapHandItemsEvent) {
        val player = event.player
        if (player.isSneaking || replies.isEmpty()) return
        val kind = game.seated(player)?.kind ?: return
        val reply = reply(player, kind) ?: return
        event.isCancelled = true
        if (reply.spoken || !visuals.retort(kind, player.eyeLocation)) return
        reply.spoken = true
        showReply(kind, reply, clock())
    }

    private fun throwBack(player: Player, kind: PilloryKind) {
        val reply = reply(player, kind) ?: return
        if (reply.thrown) return
        val target = reply.thrower
        if (!canTargetPlayer(player, target)) {
            showReply(kind, reply, clock())
            return
        }
        // A prisoner cannot always turn to aim. Lock the point at release, never track a dodge.
        val from = originPilloryRelease(player)
        val impact = target.boundingBox.center.toLocation(game.world)
        val direction = impact.toVector().subtract(from.toVector())
        val distance = direction.length()
        if (distance !in .8..10.0 || blocked(from, direction, distance)) {
            val english = player.locale().language == "en"
            player.sendActionBar(Component.text(if (english) "Out of reach" else "Не докинуть!"))
            return
        }
        if (cooling(player, target.uniqueId, clock())) return
        reply.thrown = true
        game.throwAtPlayer(player, target, reply.item, from, impact)
        showReply(kind, reply, clock())
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (OriginPortalsModule.snowInput(event.player.uniqueId) || game.fair?.blocksInput(event.player.uniqueId) == true) return
        game.seated(event.player)?.let {
            event.isCancelled = true
            throwBack(event.player, it.kind)
            ignoreNextSwing(event.player)
            return
        }
        if (!game.hasTargets || !near(event.player)) return
        if (controls?.owns(event.player, event.attacked) == true) {
            // A projected carrier can still be in reach while the real pile is not.
            // Let this left click throw a held prop if Core cannot select the actual pile.
            if (carry.held(event.player.uniqueId) != null && controls?.intercept(event.player) == false) {
                event.isCancelled = true
                interact(event.player)
            }
            ignoreNextSwing(event.player)
            return
        }
        val target = event.attacked as? Player
        val held = carry.held(event.player.uniqueId)
        if (target != null && (game.seated(target) != null || held != null && canTargetPlayer(event.player, target))) {
            event.isCancelled = true
            if (held != null) launch(event.player, held, event.player.eyeLocation)
        } else if (held != null) {
            // A real entity between the viewer and a virtual fixture owns the hit.
            event.isCancelled = true
            launch(event.player, held, event.player.eyeLocation, event.attacked)
        }
        ignoreNextSwing(event.player)
    }

    private fun ignoreNextSwing(player: Player, consumedUse: Boolean = false) {
        if (game.hasTargets && near(player)) ignoreSwing[player.uniqueId] = Gesture(clock() + 120, consumedUse)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (OriginPortalsModule.snowInput(event.player.uniqueId) || game.fair?.blocksInput(event.player.uniqueId) == true) return
        val player = event.player
        if (!game.hasTargets || !near(player)) return
        game.seated(player)?.let {
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) throwBack(player, it.kind)
            ignoreNextSwing(player, true)
            return
        }
        if (suppressed(player)?.consumedUse == true) {
            event.isCancelled = true
            return
        }
        if (event.hand != EquipmentSlot.HAND) return
        val target = event.rightClicked as? Player
        val held = carry.held(player.uniqueId)
        val holding = held != null
        // Keep the admin's move menu and other entities' own interactions. An additional use-item
        // packet or swing can follow the same click, even when the real slot contains an item.
        val pile = controls?.owns(player, event.rightClicked) == true
        ignoreNextSwing(player, holding || pile)
        if (holding && pile && controls?.intercept(player) == false) {
            event.isCancelled = true
            interact(player)
            return
        }
        if (held == null || target == null) return
        if (game.seated(target) != null) {
            if (player.hasPermission("arc.origin.pillory.admin")) return
        } else if (!canTargetPlayer(player, target)) return
        event.isCancelled = true
        launch(player, held, player.eyeLocation)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHeld(event: PlayerItemHeldEvent) {
        if (event.newSlot != event.previousSlot) carry.drop(event.player.uniqueId)
    }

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
        if (OriginPortalsModule.snowInput(event.player.uniqueId) || game.fair?.blocksInput(event.player.uniqueId) == true) return
        game.seated(event.player)?.let {
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND && (event.action.isLeftClick || event.action.isRightClick) &&
                suppressed(event.player) == null) {
                throwBack(event.player, it.kind)
                ignoreNextSwing(event.player, event.action.isRightClick)
            }
            return
        }
        if (event.action.isRightClick) {
            if (suppressed(event.player)?.consumedUse == true) {
                event.isCancelled = true
                return
            }
            if (event.hand != EquipmentSlot.HAND) {
                // With an empty real main slot the client may send only the off-hand use.
                if (event.hand != EquipmentSlot.OFF_HAND || carry.held(event.player.uniqueId) == null) return
                if (!event.player.inventory.itemInMainHand.type.isAir) {
                    event.isCancelled = true
                    return
                }
            }
            // Leave doors, containers and workstations to the player's normal right click.
            @Suppress("DEPRECATION")
            val preserveBlock = carry.held(event.player.uniqueId) != null && event.clickedBlock?.type?.isInteractable == true
            val consumed = interact(event.player, pickupOnly = preserveBlock)
            ignoreNextSwing(event.player, consumed)
            if (consumed) event.isCancelled = true
            return
        }
        if (event.hand != EquipmentSlot.HAND || !event.action.isLeftClick) return
        if (event.action == Action.LEFT_CLICK_BLOCK) ignoreSwing.remove(event.player.uniqueId)
        if (suppressed(event.player) == null && interact(event.player))
            event.isCancelled = true
    }

    // Swing packets also follow successful right-clicks. Keep the fallback for Creative and air hits.
    private fun suppressed(player: Player) = ignoreSwing[player.uniqueId]?.takeIf { it.until > clock() }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        if (OriginPortalsModule.snowInput(event.player.uniqueId) || game.fair?.blocksInput(event.player.uniqueId) == true) return
        if (event.hand != EquipmentSlot.HAND || !game.hasTargets || suppressed(event.player) != null) return
        val record = game.seated(event.player)
        if (record == null) interact(event.player) else {
            event.isCancelled = true
            throwBack(event.player, record.kind)
        }
    }

    internal fun onPile(player: Player) = interact(player, pickupOnly = true)

    private fun interact(player: Player, pickupOnly: Boolean = false): Boolean {
        if (OriginPortalsModule.snowInput(player.uniqueId)) return false
        if (!game.hasTargets || !near(player) || game.seated(player) != null || game.fair?.blocksInput(player.uniqueId) == true) return false
        val now = clock()
        if (!game.settings.hasProps && game.sentences.none { game.shown(it.kind) && it.until > now }) return false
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
        val id = player.uniqueId
        val held = carry.held(id)
        if (pile != null && !blocked(eye, ray, depth)) {
            // Native input, the block beneath it and the hand animation can describe one click.
            if (pileClicks[id]?.let { it.item == pile && it.until > now } == true) return true
            pileClicks[id] = PileClick(pile, now + 250)
            if (held == pile) carry.drop(id) else {
                carry.take(player, pile, now)
                player.playSound(eye, Sound.ENTITY_ITEM_PICKUP, .44f, if (pile == PilloryThrow.TOMATO) 1.18f else .7f)
            }
            return true
        }
        if (pickupOnly || held == null) return false
        launch(player, held, eye)
        return true
    }

    private fun launch(player: Player, item: PilloryThrow, eye: Location, blocker: Entity? = null) {
        val fromHand = originPilloryRelease(player)
        carry.drop(player.uniqueId)
        val now = clock()
        val ray = eye.direction
        val origin = eye.toVector()
        val wall = game.world.rayTraceBlocks(eye, ray, 10.0, FluidCollisionMode.NEVER, true)
        var nearest = wall?.hitPosition?.distance(origin) ?: 10.0
        fun miss() = visuals.miss(item, fromHand, eye.clone().add(ray.clone().multiply(nearest)))
        if (blocker != null) {
            blocker.boundingBox.rayTrace(origin, ray, nearest)?.let { nearest = it.hitPosition.distance(origin) }
            return miss()
        }
        var selected: PillorySentence? = null
        var board: Location? = null
        for (sentence in game.sentences) {
            if (sentence.id == player.uniqueId || !game.shown(sentence.kind) || sentence.until <= now) continue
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
        var passerby: Player? = null
        for (candidate in game.world.getNearbyPlayers(eye, 10.0)) {
            val contact = candidate.boundingBox.rayTrace(origin, ray, nearest) ?: continue
            if (!canTargetPlayer(player, candidate)) continue
            nearest = contact.hitPosition.distance(origin)
            passerby = candidate
        }
        val goose = game.fair?.goose
        val from = eye.jobPoint()
        val aim = JobPoint(ray.x, ray.y, ray.z)
        val standingHit = if (visuals.stocksSkeletonVisible) PilloryRelic.hitStocks(
            game.settings.feet.getValue(PilloryKind.STOCKS), from, aim, nearest, game.settings.winterAccessories
        ) else null
        val relicHit = game.settings.relic?.let {
            PilloryRelic.hit(it, from, aim, standingHit ?: nearest, withSkull = goose?.headAway != true)
        }
        val skeletonHit = relicHit ?: standingHit
        val santa = game.santa()
        val santaHit = santa?.hitDistance(from, aim, skeletonHit ?: nearest)
        if (goose != null && item == PilloryThrow.TOMATO) {
            goose.tomatoHit(from, aim, santaHit ?: skeletonHit ?: nearest)?.let { distance ->
                nearest = distance
                if (cooling(player, null, now)) return miss()
                visuals.throwAtPlayer(item, fromHand, eye.clone().add(ray.clone().multiply(distance)), goose.onTomato())
                return
            }
        }
        if (santaHit != null) {
            nearest = santaHit
            if (santaHit < .8 || cooling(player, null, now)) return miss()
            visuals.throwAtPlayer(item, fromHand, eye.clone().add(ray.clone().multiply(santaHit))) {
                if (game.santa() === santa) santa.onHit(item, player)
            }
            return
        }
        skeletonHit?.let { distance ->
            nearest = distance
            if (distance < .8 || cooling(player, null, now)) return miss()
            visuals.throwAtRelic(item, fromHand, eye.clone().add(ray.clone().multiply(distance)), inStocks = relicHit == null)
            return
        }
        if (passerby != null) {
            if (nearest < .8 || cooling(player, passerby.uniqueId, now)) return miss()
            game.throwAtPlayer(player, passerby, item, fromHand, eye.clone().add(ray.clone().multiply(nearest)))
            return
        }
        val record = selected ?: return miss()
        val kind = record.kind
        val target = Bukkit.getPlayer(record.id) ?: return miss()
        if (!game.inPlace(target, kind) || !player.canSee(target) || target.isDead) return miss()
        val hitBoard = board != null
        if (hitBoard && (item != PilloryThrow.TOMATO || game.moving(kind) || visuals.boardPending())) return miss()
        val centre = board ?: game.bodyCentre(record)
        val direction = centre.toVector().subtract(origin)
        val distance = direction.length()
        if (distance !in .8..10.0 || blocked(eye, direction, distance) || cooling(player, record.id, now)) return miss()
        if (hitBoard) {
            visuals.throwAtBoard(fromHand, centre) { game.dunk(record.id) }
        } else {
            val horizontal = direction.setY(0.0)
            if (horizontal.lengthSquared() > .001) centre.subtract(horizontal.normalize().multiply(.32))
            visuals.throwAt(kind, item, fromHand, centre, player)
        }
    }

    private fun onCooldown(player: Player, target: UUID?, now: Long) =
        (nextThrow[player.uniqueId] ?: 0L) > now || (nextHit[target] ?: 0L) > now

    private fun cooling(player: Player, target: UUID?, now: Long): Boolean {
        if (onCooldown(player, target, now)) return true
        nextThrow[player.uniqueId] = now + 1200
        nextHit[target] = now + 250
        return false
    }

    private fun blocked(eye: Location, ray: Vector, distance: Double) =
        game.world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null

    fun tick() {
        val now = clock()
        replies.entries.removeIf { (kind, reply) ->
            if (now >= reply.until) reply.clear() else showReply(kind, reply, now)
            now >= reply.until
        }
        if (now >= nextControls) {
            updateControls()
            nextControls = now + if (viewers.isEmpty()) 400 else 100
        }
        if (now >= nextCleanup) {
            nextCleanup = now + 500
            nextThrow.values.removeIf { it <= now }
            nextHit.values.removeIf { it <= now }
            ignoreSwing.values.removeIf { it.until <= now }
            pileClicks.values.removeIf { it.until <= now }
            for (id in carry.holders) if (Bukkit.getPlayer(id)?.let(::near) != true) drop(id)
        }
        carry.tick(now)
    }

    @EventHandler fun onQuit(event: PlayerQuitEvent) = drop(event.player.uniqueId)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = drop(event.player.uniqueId)
    @EventHandler fun onDeath(event: PlayerDeathEvent) = drop(event.player.uniqueId)

    fun drop(id: UUID) {
        nextThrow.remove(id)
        ignoreSwing.remove(id)
        pileClicks.remove(id)
        if (viewers.remove(id)) controls?.clear(id)
        carry.drop(id)
    }

    fun clear() {
        replies.keys.toList().forEach(::clearReply)
        nextThrow.clear()
        nextHit.clear()
        ignoreSwing.clear()
        pileClicks.clear()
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
