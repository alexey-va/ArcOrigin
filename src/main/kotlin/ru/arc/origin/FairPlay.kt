package ru.arc.origin

import io.papermc.paper.entity.LookAnchor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.Location
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import java.util.UUID

internal fun fairLocation(value: String, world: World): Location {
    val split = value.split(',').map(String::trim)
    require(split.size == 4) { "A fair location needs x,y,z,yaw" }
    val point = OriginTrainingDummyPoint.parse(split.take(3).joinToString(","), split.last().toDouble(), .0)
    require(point.x.isFinite() && point.z.isFinite() && point.y >= world.minHeight && point.y + 10 < world.maxHeight)
    return point.inWorld(world)
}

private val fairNames = setOf("goose", "log", "catapult", "tavern", "goblin", "privy")

// Older configured fairs enabled every act. An explicit empty list must stay empty.
internal fun fairSelection(source: Config): Set<String> {
    val selected = source.stringListOrNull("fair.acts")?.map(String::trim)?.toSet() ?: fairNames
    require(fairNames.containsAll(selected)) { "Unknown fair acts: ${selected - fairNames}" }
    return selected
}

/** One host and a single synchronous clock. No background tasks outlive a scene or its actor. */
internal class FairPlay(
    private val plugin: ArcOriginPlugin,
    private val game: OriginPillory,
    val renderer: PaperPacketDisplays,
    private val supplies: PilloryCarry,
    private val splashes: PillorySplashes,
) : AutoCloseable {
    private val world = game.world
    private val flights = plugin.flightDisplays()
    private val hand = PilloryCarry(flights)
    private class Seat(val stand: ArmorStand, val entry: Location)
    private val seats = mutableMapOf<UUID, Seat>()
    private val acts = mutableListOf<FairAct>()
    val snowActors: List<FairAct> get() = acts
    private val input = FairInput(plugin, this)
    private val speech = mutableListOf<Speech>()
    private var time = 0
    var goose: FairGoose? = null
        private set
    private var goblin: FairGoblin? = null

    fun open(source: Config, relic: PilloryRelicScene?, selected: Set<String>) {
        fun place(key: String) = fairLocation(source.string("fair.$key"), world)
        if ("goose" in selected) {
            acts += FairGoose(this, checkNotNull(game.settings.relic), checkNotNull(relic)).also { goose = it }
        }
        if ("log" in selected) acts += FairLog(this, place("log"))
        if ("catapult" in selected) acts += FairCatapult(this, place("catapult"), place("hay"))
        if ("tavern" in selected) acts += FairTavern(this, place("tavern"), flights)
        if ("goblin" in selected) acts += FairGoblin(this, place("goblin")).also { goblin = it }
        if ("privy" in selected) acts += FairPrivy(this, place("privy"))
        plugin.server.pluginManager.registerEvents(input, plugin)
        info("ORIGIN_FAIR phase=READY world={} acts={} enabled={}", world.name, acts.size, selected.joinToString(","))
    }

    fun eligible(player: Player) = player.world.uid == world.uid && !player.isDead && player.isOnline &&
        player.gameMode != GameMode.SPECTATOR && !player.isSleeping && !player.hasMetadata("NPC") &&
        !player.getMetadata("vanished").any { it.asBoolean() } &&
        !player.isInvisible && !game.active(player.uniqueId) && !originBusyElsewhere(player.uniqueId)

    fun free(player: Player) = !player.isInsideVehicle && player.passengers.isEmpty() &&
        supplies.held(player.uniqueId) == null && !occupied(player.uniqueId) && eligible(player)

    fun owner(id: UUID) = acts.firstOrNull { it.owns(id) }
    fun occupied(id: UUID) = owner(id) != null
    fun blocksInput(id: UUID) = occupied(id) || input.used(id)
    fun mugInput(id: UUID) = input.mugInput(id)
    fun takeAtPlate(player: Player, plate: org.bukkit.entity.Entity) = input.takeAtPlate(player, plate.boundingBox)
    fun swing(id: UUID) = goblin?.swing(id)
    fun carry(player: Player, parts: List<JobPart>) = hand.model(player, parts)
    fun drop(id: UUID) = hand.drop(id)
    fun smear(player: Player, item: PilloryThrow) {
        if (eligible(player)) splashes.hit(player.uniqueId, item, System.currentTimeMillis())
    }

    private class Speech(renderer: PaperPacketDisplays, var at: Location, skeleton: Boolean, val follow: (() -> Location?)?) {
        private val sight = PaperVisualAudience(PLAZA_DISTANCE, PLAZA_DISTANCE, PLAZA_DISTANCE)
        private val group = renderer.createAudienceGroup { sight.detail(it, at, 1.5) != VisualDetail.HIDDEN }
        val bubble = PilloryRetort(renderer, at, skeleton, reclining = false, audience = group)
        var left = PILLORY_REPLY_TICKS
        fun close() {
            bubble.close()
            group.close()
        }
    }
    fun say(at: Location, line: String, skeleton: Boolean = false, follow: (() -> Location?)? = null) {
        if (speech.any { it.at.distanceSquared(at) < 16.0 }) return
        val voice = Speech(renderer, at.clone(), skeleton, follow)
        speech += voice
        voice.bubble.say(line, at)
    }

    private fun voices() {
        speech.removeIf { voice ->
            if (voice.follow != null) {
                val next = voice.follow.invoke()
                if (next == null || next.world != world) {
                    voice.close()
                    return@removeIf true
                }
                if (voice.at.distanceSquared(next) > .0001) {
                    voice.at = next.clone()
                    voice.bubble.move(next)
                }
            }
            voice.bubble.tick()
            if (--voice.left == 0) { voice.close(); true } else false
        }
    }

    fun ride(player: Player, seat: Location): Boolean {
        val id = player.uniqueId
        if (!eligible(player) || seat.world != world || player.isInsideVehicle || player.passengers.isNotEmpty() ||
            player.isSneaking || id in seats || !seat.isChunkLoaded) return false
        val entry = player.location
        val stand = world.spawn(seat, ArmorStand::class.java) {
            it.isMarker = true
            it.isVisible = false
            it.isPersistent = false
            it.isInvulnerable = true
            it.setGravity(false)
        }
        try {
            if (!stand.isValid || !stand.addPassenger(player) || player.vehicle != stand || !stand.isValid) return false
            player.fallDistance = 0f
            player.lookAt(player.eyeLocation.add(seat.direction.multiply(5.0)), LookAnchor.EYES)
            seats[id] = Seat(stand, entry)
            return true
        } finally {
            if (id !in seats) stand.remove()
        }
    }

    fun riding(id: UUID): Boolean {
        val stand = seats[id]?.stand ?: return false
        return stand.isValid && Bukkit.getPlayer(id)?.vehicle == stand
    }

    fun move(player: Player, seat: Location): Boolean {
        val stand = seats[player.uniqueId]?.stand ?: return false
        if (!stand.isValid || player.vehicle != stand || seat.world != world || !seat.isChunkLoaded) return false
        player.fallDistance = 0f
        return stand.teleport(seat) && stand.isValid && player.vehicle == stand
    }

    private fun safe(at: Location): Boolean = at.world == world && at.isChunkLoaded &&
        at.block.isPassable && at.clone().add(.0, 1.0, .0).block.isPassable &&
        !at.clone().subtract(.0, .1, .0).block.isPassable

    fun dismount(id: UUID, exit: Location? = null) {
        val seat = seats.remove(id) ?: return
        val stand = seat.stand
        val player = Bukkit.getPlayer(id)?.takeIf { it.world == world && !it.isDead }
        val rider = player?.takeIf { it.vehicle == stand }
        // A removed carrier may have no passenger by the time the fair notices. Do not
        // undo an unrelated teleport, but protect the descent if the player is still aloft.
        if (rider == null && player != null && !player.isInsideVehicle && !safe(player.location)) {
            player.fallDistance = 0f
            input.guardLanding(id)
        }
        val destination = exit?.takeIf(::safe) ?: seat.entry.takeIf(::safe)
        try {
            // Lower the actual passenger first, even if a player teleport is vetoed. The marker is
            // 0.6 blocks above native player feet. A mid-flight exit must not accumulate fall damage.
            if (rider != null) {
                rider.fallDistance = 0f
                if (destination != null) stand.teleport(destination.clone().add(.0, .6, .0))
            }
        } finally {
            stand.remove()
        }
        if (rider == null || rider.world != world || rider.isInsideVehicle) return
        rider.fallDistance = 0f
        if (destination != null && rider.location.distanceSquared(destination) > .04) rider.teleport(destination)
        if (rider.world == world && !safe(rider.location)) input.guardLanding(id)
    }

    fun hasSeat(id: UUID) = id in seats
    fun isSeat(id: UUID, carrier: org.bukkit.entity.Entity) = seats[id]?.stand == carrier

    fun leave(id: UUID) {
        try {
            owner(id)?.leave(id)
        } finally {
            drop(id)
            dismount(id)
            input.forget(id)
        }
    }

    fun targets(player: Player): List<Pair<FairAct, FairTarget>> {
        val owner = owner(player.uniqueId)
        if (owner == null && !free(player) || owner != null && !eligible(player)) return emptyList()
        val eye = player.eyeLocation
        val position = player.location
        return buildList {
            for (act in acts) {
                if (owner != null && act !== owner || !act.inRange(player.uniqueId, position)) continue
                for (target in act.targets(player)) if (target.center.distanceSquared(eye) < 7 * 7) add(act to target)
            }
        }
    }

    fun tick() {
        if (acts.isEmpty()) return
        time++
        try {
            val players = world.players.filter { player ->
                val position = player.location
                acts.any { it.inRange(player.uniqueId, position) } && eligible(player)
            }
            for (id in (seats.keys + hand.holders)) {
                val player = players.firstOrNull { it.uniqueId == id }
                val act = owner(id)
                if (player == null || act == null || !act.inRange(id, player.location) ||
                    hasSeat(id) && !riding(id)) leave(id)
            }
            input.tick(time, players)
            voices()
            for (act in acts) {
                val nearby = players.filter { act.inRange(it.uniqueId, it.location) }
                act.tick(time, nearby)
            }
            hand.tick()
        } catch (failure: Exception) {
            // Leave punishments and their clock running even if an optional prop breaks.
            warn("ORIGIN_FAIR phase=TICK_FAILED", failure)
            close()
        }
    }

    override fun close() {
        HandlerList.unregisterAll(input)
        for (act in acts) runCatching { act.close() }.onFailure { warn("ORIGIN_FAIR phase=CLOSE_FAILED", it) }
        acts.clear()
        try {
            seats.keys.toList().forEach { dismount(it) }
        } finally {
            input.close()
        }
        speech.forEach(Speech::close)
        speech.clear()
        hand.clear()
        goose = null
        goblin = null
    }
}
