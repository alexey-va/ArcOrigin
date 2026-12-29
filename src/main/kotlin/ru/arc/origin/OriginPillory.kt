package ru.arc.origin

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import ru.arc.network.NetworkPlayerName
import ru.arc.origin.api.ArcOriginPillory
import ru.arc.origin.api.ArcOriginPillory.Result
import ru.arc.origin.menu.OriginMenus
import ru.arc.paper.api.ArcNameplateClaim
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID
import kotlin.math.abs

/** Spawn alone commits a sentence. A transfer reservation never survives a failed arrival. */
internal class OriginPillory(
    val world: World,
    val settings: PillorySettings,
    private val renderer: PaperPacketDisplays,
    private val announce: (Player) -> Unit,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val visuals: OriginPilloryVisuals,
    private val carry: PilloryCarry,
    val santa: () -> OriginSantaScene?,
    private val busy: (UUID) -> Boolean = ::originBusyElsewhere,
    private val particles: PilloryParticles? = null,
    private val moveChair: (ArmorStand, Location) -> Boolean = { carrier, destination -> carrier.teleport(destination) },
    private val openMenu: (Player, PaperDialogScreen) -> Unit = { player, screen ->
        OriginMenus.beginDialogFlow(player)
        OriginMenus.openDialog(player, screen)
    },
) : Listener, ArcOriginPillory, ArcNameplateClaim, AutoCloseable {
    private data class Arrival(val actor: String, val deadline: Long, val minutes: Int, val broadcast: Boolean)
    private val incoming = mutableMapOf<PilloryKind, Arrival>()
    private val places = mutableMapOf<PilloryKind, PillorySentence>()
    private val paused = PilloryPauses(world.persistentDataContainer)
    private val countdowns = PilloryCountdowns(settings)
    private val splashes = PillorySplashes(world, renderer)
    private val waiting = linkedSetOf<UUID>()
    val sentences: Collection<PillorySentence> get() = places.values
    private val lastOpener = NamespacedKey("arcorigin", "pillory_last_opener")
    private val savedPlace = NamespacedKey("arcorigin", "pillory_logout")
    private val notices = mutableMapOf<PilloryKind, PacketTextDisplay>()
    private class Chair(val carrier: ArmorStand, var tick: Int? = null)
    private val chairs = mutableMapOf<PilloryKind, Chair>()
    private var ticker: ScheduledTask? = null
    private var nextUpdate = 0L
    var fair: FairPlay? = null
        private set

    fun flightStatus() = "ticker=${ticker != null} ${visuals.flightStatus()}"
    val snowRelic get() = visuals.relic
    val snowStocksVisible get() = visuals.stocksSkeletonVisible

    fun openFair(plugin: ArcOriginPlugin, source: ru.arc.config.Config) {
        try {
            if (source.booleanOrNull("fair.enabled") != true) return
            val selected = fairSelection(source)
            if (selected.isEmpty()) return
            fair = FairPlay(plugin, this, renderer, carry, splashes)
            fair?.open(source, visuals.relic, selected)
            startTimer()
        } catch (failure: Exception) {
            warn("ORIGIN_FAIR phase=OPEN_FAILED", failure)
            fair?.close()
            fair = null
        }
    }

    val spectators = PillorySpectators(this, visuals, carry, clock)
    internal val hasTargets get() = settings.hasProps || notices.isNotEmpty()

    fun open() {
        val storage = world.persistentDataContainer
        val now = clock()
        paused.load()
        splashes.load(now)
        for (kind in PilloryKind.entries) {
            val raw = storage.get(kind.key, PersistentDataType.STRING) ?: continue
            val record = PillorySentence.read(kind, raw, now)
            // Migrate old place-bound records even when their owners are offline at startup.
            if (record != null && paused[record.id] == null) paused.save(record, now)
            storage.remove(kind.key)
        }
        settings.relic?.let { visuals.relic(it, settings.relicName, settings.winterAccessories) }
        if (settings.stocksSkeleton) visuals.stocksSkeleton(settings.feet.getValue(PilloryKind.STOCKS),
            settings.winterAccessories, settings::stocksRetort)
        if (settings.hasProps) showSupplies()
        for (player in Bukkit.getOnlinePlayers()) if (paused[player.uniqueId] != null) waiting += player.uniqueId
        resumeWaiting(now)
        if (hasTargets || places.isNotEmpty() || waiting.isNotEmpty() || splashes.active) startTimer()
    }

    private fun showSupplies() =
        visuals.supplies(settings.piles.getValue(PilloryThrow.TOMATO), settings.piles.getValue(PilloryThrow.MANURE))

    override fun owns(targetId: UUID) = sentences.any { it.id == targetId && it.kind in notices }

    internal fun usingStage(id: UUID): Boolean =
        active(id) || carry.held(id) != null || fair?.blocksInput(id) == true

    override fun active(playerId: UUID): Boolean {
        val now = clock()
        return paused[playerId] != null || sentences.any {
            it.id == playerId && it.until > now && (incoming[it.kind]?.deadline ?: Long.MAX_VALUE) > now
        }
    }

    override fun execute(actor: String, language: String, args: Array<out String>, targetId: UUID?): Result {
        val now = clock()
        expire(now)
        fun text(key: String, record: PillorySentence? = null) =
            PlainTextComponentSerializer.plainText().serialize(settings.line(key, language, record, now))
        fun reply(key: String, record: PillorySentence? = null) = Result(false, text(key, record))
        val action = args.firstOrNull()?.lowercase()
        if (action == "list" && args.size == 1) {
            if (places.isEmpty()) return reply("empty")
            return Result(false, sentences.joinToString("\n") { text(if (it.kind in incoming) "pending" else "row", it) })
        }
        if (action == "release" && args.size == 2) {
            val record = sentences.find { it.name.equals(args[1], ignoreCase = true) }
                ?: paused.find(args[1]) ?: return reply("absent")
            if (paused[record.id] != null) {
                paused.remove(record.id)
                leaveStains(record, now)
                waiting.remove(record.id)
                stopIfIdle()
                info("ORIGIN_PILLORY action=release by={} player={} kind=paused", actor, record.id)
            } else release(record, actor)
            return reply("removed", record)
        }
        val kind = PilloryKind.entries.firstOrNull { it.id == action } ?: return reply("usage")
        val name = args.getOrNull(1)?.let(NetworkPlayerName::parseOrNull)?.value ?: return reply("usage")
        val options = args.drop(2)
        val words = options.filterNot { it == "--announce" }
        val broadcast = words.size != options.size
        val first = words.firstOrNull()
        val timed = first != null && first.removePrefix("-").all(Char::isDigit)
        val minutes = if (timed) first.toIntOrNull() else 5
        if (minutes == null || minutes !in 1..60) return reply("duration")
        val crime = words.drop(if (timed) 1 else 0).joinToString(" ").trim()
        if (!validPilloryText(crime)) return reply("reason")
        if (targetId == null) return reply("missing")
        if (paused[targetId] != null || sentences.any { it.id == targetId || it.name.equals(name, true) }) return reply("duplicate")
        resumeWaiting(now)
        places[kind]?.let { return reply("taken", it) }
        if (places.size >= PilloryKind.bays.size) return reply("full")
        val slot = freeSlot(kind) ?: return reply("unsafe")

        val player = Bukkit.getPlayer(targetId)
        val opener = settings.opener(world.persistentDataContainer.get(lastOpener, PersistentDataType.STRING), sentences)
        val record = PillorySentence(kind, targetId, name, now + minutes * 60_000L, opener, crime,
            bay = slot.takeUnless { it == kind.preferred })
        if (player == null) {
            if (Bukkit.getPlayerExact(name) != null) return reply("missing")
            places[kind] = record
            incoming[kind] = Arrival(actor, now + 20_000, minutes, broadcast)
            startTimer()
            return Result(true, text("pending", record))
        }
        val error = admit(actor, player, record, broadcast)
        return if (error == null) reply("row", record) else reply(error)
    }

    private fun admit(actor: String, player: Player, pending: PillorySentence, broadcast: Boolean): String? {
        val id = player.uniqueId
        if (id != pending.id || !player.name.equals(pending.name, true) || !player.isOnline ||
            player.isDead || player.gameMode == GameMode.SPECTATOR) return "missing"
        if (fair?.occupied(id) == true) fair?.leave(id)
        if (blocked(player)) return "blocked"
        val record = pending.copy(name = player.name)
        when (seat(record, player)) {
            Placement.TELEPORT_REFUSED -> return if (record.kind in incoming) "pending" else "unsafe"
            Placement.FAILED -> return "unsafe"
            Placement.SEATED -> Unit
        }
        val storage = world.persistentDataContainer
        places[record.kind] = record
        incoming.remove(record.kind)
        storage.set(record.kind.key, PersistentDataType.STRING, record.encode())
        storage.set(lastOpener, PersistentDataType.STRING, record.opener)
        startTimer()
        info("ORIGIN_PILLORY action=assign by={} player={} kind={} until={} crime={}", actor, id, record.kind, record.until, record.crime)
        if (broadcast) runCatching { announce(player) }.onFailure { warn("ORIGIN_PILLORY phase=ANNOUNCE_FAILED player=$id", it) }
        return null
    }

    private fun blocked(player: Player) = busy(player.uniqueId) || player.isInsideVehicle ||
        player.passengers.isNotEmpty() || player.isSleeping

    private fun pause(record: PillorySentence, now: Long) {
        if (record.kind in incoming || record.until <= now) return release(record, "quit")
        paused.save(record, now)
        places.remove(record.kind)
        world.persistentDataContainer.remove(record.kind.key)
        hide(record.kind)
        endSession(record.id)
        stopIfIdle()
    }

    private fun endSession(id: UUID) {
        countdowns.remove(id)
        particles?.release(id)
    }

    private fun leaveStains(record: PillorySentence, now: Long) {
        if (record.stains.isEmpty()) return
        splashes.released(record, now)
        startTimer()
    }

    internal fun anchor(record: PillorySentence) = settings.feet.getValue(record.slot)

    // Reservations, including transfers, count towards both the type and the three physical bays.
    private fun freeSlot(kind: PilloryKind, replacing: UUID? = null): PilloryKind? {
        fun free(slot: PilloryKind) = sentences.none { it.id != replacing && it.slot == slot }
        fun clear(slot: PilloryKind) = safe(settings.feet.getValue(slot), kind.mounted)
        // Keep the safety veto on an original fixture's own bay. A displaced fixture gets a clear alternative.
        if (free(kind.preferred)) {
            if (clear(kind.preferred)) return kind.preferred
            if (kind == kind.preferred) return null
        }
        return PilloryKind.bays.firstOrNull { free(it) && clear(it) }
    }

    private fun resumeWaiting(now: Long) {
        if (waiting.isEmpty() || places.size == PilloryKind.bays.size) return
        val iterator = waiting.iterator()
        while (iterator.hasNext() && places.size < PilloryKind.bays.size) {
            val id = iterator.next()
            val pause = paused[id]
            val player = Bukkit.getPlayer(id)
            if (pause == null || player == null || !player.isOnline) {
                iterator.remove()
                continue
            }
            if (player.isDead || player.gameMode == GameMode.SPECTATOR || blocked(player)) continue
            fun candidate(kind: PilloryKind): PillorySentence? {
                if (kind in places) return null
                val slot = freeSlot(kind) ?: return null
                return pause.resume(kind, player.name, now).copy(bay = slot.takeUnless { it == kind.preferred })
            }
            val record = candidate(pause.record.kind) ?: PilloryKind.entries.firstNotNullOfOrNull(::candidate) ?: break
            val kind = record.kind
            if (seat(record, player) != Placement.SEATED) continue
            places[kind] = record
            world.persistentDataContainer.set(kind.key, PersistentDataType.STRING, record.encode())
            paused.remove(id)
            iterator.remove()
            info("ORIGIN_PILLORY action=resume player={} kind={} until={}", id, kind, record.until)
        }
        if (waiting.isEmpty() && places.isEmpty()) stopIfIdle()
    }

    private fun safe(at: Location, mounted: Boolean = false): Boolean {
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        val block = at.block
        val height = if (mounted) 5 else 3
        return block.getRelative(0, -1, 0).type.isSolid && (0 until height).all { block.getRelative(0, it, 0).type.isAir }
    }

    // Same marker-seat convention as ARC thrones. The client supplies the seated pose.
    private fun sit(player: Player, kind: PilloryKind, at: Location): Boolean {
        val seat = kind.chairPosition(at, 0)
        val carrier = world.spawn(seat, ArmorStand::class.java) {
            it.isMarker = true
            it.isVisible = false
            it.isPersistent = false
            it.isInvulnerable = true
            it.setGravity(false)
        }
        chairs[kind] = Chair(carrier)
        return carrier.isValid && carrier.addPassenger(player) && player.vehicle == carrier && carrier.isValid
    }

    private enum class Placement { SEATED, TELEPORT_REFUSED, FAILED }

    private fun seat(record: PillorySentence, player: Player): Placement {
        val kind = record.kind
        val at = anchor(record)
        if (!safe(at, kind.mounted)) return Placement.FAILED
        val before = player.location
        val sneaking = player.isSneaking
        var moved = false
        var ready = false
        try {
            // Rebuilding an existing place after a cancelled transfer need not teleport again.
            moved = (places[kind]?.id == record.id && atPlace(player, at)) || player.teleport(at.clone())
            if (!moved) return Placement.TELEPORT_REFUSED
            if (!atPlace(player, at)) return Placement.FAILED
            if (kind != PilloryKind.CAGE && player.isSneaking) player.isSneaking = false
            if (kind.mounted && !sit(player, kind, at)) return Placement.FAILED
            val audience = visuals.show(kind, at.clone(), player, record.stains)
            if (!hasTargets) showSupplies()
            val notice = renderer.spawnText(kind.impactAnchor(at), settings.notice(record))
            notices[kind] = notice
            notice.apply {
                brightness = ORIGIN_TEXT_LIGHT
                audienceGroup = audience
                billboard = Display.Billboard.CENTER
                isShadowed = true
                backgroundColor = Color.fromARGB(140, 0, 0, 0)
                viewRange = PLAZA_PART_RANGE
                lineWidth = 112
                transformation = Transformation(Vector3f(0f, kind.noticeLift, 0f), Quaternionf(), Vector3f(1.36f), Quaternionf())
            }
            spectators.drop(record.id)
            splashes.detach(record.id)
            countdowns.show(player, record, clock())
            particles?.suppress(player)
            ready = true
            return Placement.SEATED
        } catch (failure: Exception) {
            warn("ORIGIN_PILLORY phase=SEAT_FAILED kind=$kind player=${record.id}", failure)
            return Placement.FAILED
        } finally {
            if (moved && !ready) {
                hide(kind)
                endSession(record.id)
                val destination = if (kind in places && safe(settings.exit)) settings.exit.clone() else before
                if (player.isOnline && !player.isDead) {
                    if (!player.teleport(destination)) warn("ORIGIN_PILLORY phase=RETURN_REFUSED player={}", record.id)
                    if (sneaking != player.isSneaking) player.isSneaking = sneaking
                }
            }
        }
    }

    private fun atPlace(player: Player, at: Location) =
        player.world.uid == world.uid && player.location.distanceSquared(at) < .0025

    private fun release(record: PillorySentence, by: String) {
        if (!places.remove(record.kind, record)) return
        incoming.remove(record.kind)
        world.persistentDataContainer.remove(record.kind.key)
        val seated = record.kind in notices
        hide(record.kind)
        leaveStains(record, clock())
        stopIfIdle()
        info("ORIGIN_PILLORY action=release by={} player={} kind={}", by, record.id, record.kind)
        try {
            if (!seated) return
            val player = Bukkit.getPlayer(record.id) ?: return
            if (player.world.uid != world.uid || player.isDead) return
            player.sendActionBar(settings.line("freed", player.locale().language))
            if (safe(settings.exit) && player.location.distanceSquared(anchor(record)) <= 9.0)
                player.teleport(settings.exit.clone())
        } finally {
            endSession(record.id)
        }
    }

    private fun stopIfIdle() {
        if (waiting.isNotEmpty()) nextUpdate = 0L
        else if (places.isEmpty() && !settings.hasProps && fair == null && !splashes.active) {
            ticker?.cancel()
            ticker = null
        }
    }

    private fun hide(kind: PilloryKind, moving: Boolean = false) {
        spectators.clearReply(kind)
        val notice = notices.remove(kind)
        chairs.remove(kind)?.carrier?.remove()
        notice?.remove()
        visuals.hide(kind, restoreProps = !moving)
        if (!moving && !hasTargets) {
            spectators.clear()
            visuals.clearFlights()
            visuals.clearSupplies()
        }
    }

    private fun expire(now: Long) {
        if (places.isEmpty()) return
        for (kind in PilloryKind.entries) {
            val record = places[kind] ?: continue
            if ((incoming[kind]?.deadline ?: record.until) <= now) release(record, "timer")
        }
    }

    private fun startTimer() {
        if (ticker != null) return
        nextUpdate = 0L
        ticker = tasks.runTimer(1, 1) {
            val now = clock()
            expire(now)
            if (now >= nextUpdate) {
                nextUpdate = now + 1000
                resumeWaiting(now)
                for (kind in PilloryKind.entries) {
                    val record = places[kind] ?: continue
                    try {
                        refresh(record, now)
                    } catch (failure: Exception) {
                        warn("ORIGIN_PILLORY phase=REFRESH_FAILED kind=$kind", failure)
                        release(record, "unavailable")
                    }
                }
            }
            for (record in sentences) {
                if (!shown(record.kind)) continue
                val player = Bukkit.getPlayer(record.id) ?: continue
                countdowns.show(player, record, now)
                particles?.suppress(player)
            }
            if (hasTargets) {
                try {
                    spectators.tick()
                    animate(PilloryKind.DUNK, PilloryDunk.DURATION)
                    animate(PilloryKind.SPIN, PillorySpin.DURATION)
                    visuals.tick(::onHit)
                } catch (failure: Exception) {
                    warn("ORIGIN_PILLORY phase=RENDER_FAILED", failure)
                    spectators.clear()
                    visuals.clearFlights()
                }
                // Removing a fixture also clears its flights, so release only after flight iteration.
                expire(now)
            }
            fair?.tick()
            if (splashes.active) {
                splashes.tick(now, ::owns)
                if (!splashes.active) stopIfIdle()
            }
        }
    }

    internal fun throwAtPlayer(thrower: Player, target: Player, item: PilloryThrow, from: Location, impact: Location) {
        val seat = seated(thrower)?.kind
        val scene = notices[seat]
        visuals.throwAtPlayer(item, from, impact) {
            if ((seat == null || notices[seat] === scene && seated(thrower)?.kind == seat && inPlace(thrower, seat)) &&
                Bukkit.getPlayer(thrower.uniqueId) === thrower && thrower.world.uid == world.uid && !thrower.isDead &&
                spectators.canTargetPlayer(thrower, target) && target.boundingBox.expand(.15).contains(impact.toVector())) {
                splashes.hit(target.uniqueId, item, clock())
                target.showPillorySplash(item)
            }
        }
    }

    internal fun moving(kind: PilloryKind) = chairs[kind]?.tick != null

    internal fun bodyCentre(record: PillorySentence): Location =
        chairs[record.kind]?.carrier?.location?.add(.0, .69, .0)
            ?: anchor(record).clone().add(.0, 1.31, .0)

    internal fun dunk(id: UUID) {
        val record = places[PilloryKind.DUNK] ?: return
        val player = Bukkit.getPlayer(id) ?: return
        if (record.id == id && record.until > clock() && player.isOnline && !player.isDead &&
            shown(record.kind) && inPlace(player, record.kind)) startMotion(record.kind)
    }

    private fun startMotion(kind: PilloryKind) {
        val chair = chairs[kind] ?: return
        if (chair.tick != null) return
        chair.tick = 0
        world.playSound(chair.carrier.location, Sound.BLOCK_WOODEN_TRAPDOOR_OPEN, .8f,
            if (kind == PilloryKind.DUNK) .82f else 1.3f)
    }

    private fun animate(kind: PilloryKind, duration: Int) {
        val chair = chairs[kind] ?: return
        val tick = (chair.tick ?: return) + 1
        val record = places[kind] ?: return
        val player = Bukkit.getPlayer(record.id) ?: return
        val at = anchor(record)
        val to = kind.chairPosition(at, tick)
        // Paper carries passengers in same-world teleports. Both the prop and its rider use this tick.
        if (!player.isOnline || player.isDead || !inPlace(player, kind) ||
            !moveChair(chair.carrier, to) || !inPlace(player, kind)) {
            if (chairs[kind] === chair) hide(kind)
            return
        }
        chair.tick = tick.takeIf { it < duration }
        visuals.animate(kind, at, tick)
        if (kind == PilloryKind.DUNK && tick == PilloryDunk.SPLASH) {
            val water = to.clone().apply { y = at.y + 1.15 }
            world.playSound(water, Sound.ENTITY_PLAYER_SPLASH, .95f, .9f)
            world.spawnParticle(Particle.SPLASH, water, 38, .49, .19, .49, .16)
        }
        if (tick == duration) world.playSound(to, Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, .62f, 1.1f)
    }

    private fun onHit(kind: PilloryKind, hit: PilloryHit) {
        val record = places[kind] ?: return
        val player = Bukkit.getPlayer(record.id) ?: return
        if (!shown(kind) || !player.isOnline || player.isDead || !inPlace(player, kind) || record.until <= clock()) return
        val stains = hit.stains
        val updated = record.copy(until = record.until - 1000L, stains = stains)
        places[kind] = updated
        world.persistentDataContainer.set(kind.key, PersistentDataType.STRING, updated.encode())
        // Ordinary damage is blocked on the stage. Never kill a player or heal an already lower value.
        val health = player.health
        if (health > 1.0) {
            player.health = (health - 1.0).coerceAtLeast(1.0)
            player.playHurtAnimation(Location.normalizeYaw(hit.sourceYaw - player.location.yaw))
        }
        val now = clock()
        if (updated.until > now) {
            countdowns.show(player, updated, now)
            if (kind == PilloryKind.SPIN) startMotion(kind)
            spectators.offerReply(player, kind, hit, now)
        }
        if (record.stains != stains && stains.lastOrNull() == PilloryThrow.MANURE) notices[kind]?.text(settings.notice(updated))
        player.showPillorySplash(hit.item)
    }

    /** At most three UUIDs, including rejoin, respawn and module reload. */
    private fun refresh(record: PillorySentence, now: Long) {
        val kind = record.kind
        val player = Bukkit.getPlayer(record.id)
        if (player == null || !player.isOnline) {
            if (kind !in incoming) pause(record, now)
            return
        }
        if (player.isDead) {
            if (kind in notices) hide(kind)
            return
        }
        incoming[kind]?.let {
            val error = admit(it.actor, player, record.copy(until = now + it.minutes * 60_000L), it.broadcast)
            // Login synchronization can veto the first teleport. Retry on the next refresh only
            // while this bay is safe. expire() still enforces the original 20-second reservation.
            if (error != null && error != "pending") release(record, error)
            return
        }
        val at = anchor(record)
        if (kind in notices && inPlace(player, kind)) {
            if (!safe(at, kind.mounted)) return release(record, "unavailable")
            return
        }
        if (kind in notices) hide(kind)
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return
        if (!safe(at, kind.mounted)) return release(record, "unavailable")
        // A temporary teleport veto during recovery must not erase a committed sentence.
        seat(record, player)
    }

    internal fun inPlace(player: Player, kind: PilloryKind): Boolean {
        if (!kind.mounted) return places[kind]?.let { atPlace(player, anchor(it)) } == true
        val seat = chairs[kind]?.carrier ?: return false
        return seat.isValid && player.vehicle == seat
    }

    internal fun shown(kind: PilloryKind) = kind in notices
    internal fun seated(player: Player): PillorySentence? {
        if (notices.isEmpty() || player.world.uid != world.uid) return null
        return sentences.firstOrNull { it.id == player.uniqueId && it.kind in notices && it.until > clock() }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        val record = seated(event.player) ?: return
        if (record.kind.mounted && inPlace(event.player, record.kind)) return
        val at = anchor(record)
        val to = event.to
        val turn = Location.normalizeYaw(to.yaw - at.yaw)
        if (record.kind == PilloryKind.STOCKS && abs(turn) > 45f) {
            event.to = at.clone().apply { yaw = at.yaw + turn.coerceIn(-45f, 45f); pitch = to.pitch }
        } else if (event.hasChangedPosition()) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) {
        val record = seated(event.player) ?: return
        if (record.kind.mounted || event.to.world?.uid != world.uid ||
            event.to.distanceSquared(anchor(record)) > .0001)
            event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (event.isSneaking && seated(event.player)?.kind?.let { it != PilloryKind.CAGE } == true) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        if (event.isCancellable && chairs.values.any { it.carrier == event.dismounted }) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        if (chairs.any { (kind, chair) -> chair.carrier == event.mount && shown(kind) }) event.isCancelled = true
        val player = event.entity as? Player ?: return
        val mount = event.mount as? Player
        if (seated(player) != null || (mount != null && seated(mount) != null)) event.isCancelled = true
    }

    @EventHandler
    fun onInteract(event: PlayerInteractEvent) {
        if (seated(event.player) != null) event.isCancelled = true
    }

    @EventHandler
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        val admin = event.player
        if (OriginPortalsModule.snowInput(admin.uniqueId)) return
        if (seated(admin) != null) {
            event.isCancelled = true
            return
        }
        if (event.hand != EquipmentSlot.HAND || notices.isEmpty()) return
        val player = event.rightClicked as? Player ?: return
        val record = seated(player) ?: return
        if (!canMove(admin, player)) return
        event.isCancelled = true
        val notice = notices.getValue(record.kind)
        val language = admin.locale().language
        openMenu(admin, pilloryPlaceDialog(settings, record, places.keys, language, clock()) { actor, kind ->
            if (actor !== admin || !canMove(actor, player)) return@pilloryPlaceDialog
            // Hits replace the record. A release, move or reconnect also replaces the scene.
            val current = seated(player)
            if (current == null || notices[current.kind] !== notice || !inPlace(player, current.kind)) {
                actor.sendMessage(settings.line("place-changed", language))
                return@pilloryPlaceDialog
            }
            move(actor, player, current, kind)
        })
    }

    private fun canMove(admin: Player, player: Player) =
        admin !== player && admin.isOnline && !admin.isDead && player.isOnline && !player.isDead &&
            admin.world.uid == world.uid && player.world.uid == world.uid && seated(admin) == null &&
            admin.hasPermission("arc.origin.pillory.admin") && admin.canSee(player) &&
            admin.location.distanceSquared(player.location) <= 36.0

    private fun move(admin: Player, player: Player, current: PillorySentence, kind: PilloryKind) {
        val language = admin.locale().language
        places[kind]?.let {
            admin.sendMessage(settings.line("taken", language, it))
            return
        }
        val slot = freeSlot(kind, current.id)
        if (slot == null) {
            admin.sendMessage(settings.line("unsafe", language))
            return
        }
        // Keep the original reservation and world record until the replacement is visible.
        val next = current.copy(kind = kind, bay = slot.takeUnless { it == kind.preferred })
        hide(current.kind, moving = true)
        if (seat(next, player) != Placement.SEATED) {
            if (player.isOnline && !player.isDead && seat(current, player) != Placement.SEATED) {
                warn("ORIGIN_PILLORY phase=RESTORE_PENDING player={} kind={}", current.id, current.kind)
            }
            admin.sendMessage(settings.line("unsafe", language))
            return
        }
        places.remove(current.kind)
        places[kind] = next
        val storage = world.persistentDataContainer
        storage.set(kind.key, PersistentDataType.STRING, next.encode())
        storage.remove(current.kind.key)
        admin.sendActionBar(settings.line("row", language, next, clock()))
        info("ORIGIN_PILLORY action=move by={} player={} from={} to={}", admin.name, current.id, current.kind, kind)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDamage(event: EntityDamageEvent) {
        if (notices.isEmpty()) return
        val target = event.entity as? Player
        val attacker = (event as? EntityDamageByEntityEvent)?.damager as? Player
        if ((target != null && seated(target) != null) || (attacker != null && seated(attacker) != null))
            event.isCancelled = true
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val player = event.player
        splashes.detach(player.uniqueId)
        if (waiting.remove(player.uniqueId)) stopIfIdle()
        val record = sentences.firstOrNull { it.id == player.uniqueId } ?: return
        if (shown(record.kind)) player.persistentDataContainer.set(savedPlace, PersistentDataType.STRING, record.slot.id)
        pause(record, clock())
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        val id = player.uniqueId
        val saved = player.persistentDataContainer.get(savedPlace, PersistentDataType.STRING)
        if (saved == null && paused[id] == null) return
        tasks.runLater(2) {
            if (Bukkit.getPlayer(id) !== player) return@runLater
            player.persistentDataContainer.remove(savedPlace)
            if (paused[id] != null) {
                waiting += id
                resumeWaiting(clock())
                startTimer()
            }
            val place = PilloryKind.bays.firstOrNull { it.id == saved } ?: return@runLater
            if (seated(player) == null && player.world.uid == world.uid && !player.isDead &&
                player.location.distanceSquared(settings.feet.getValue(place)) <= 9.0 && safe(settings.exit))
                player.teleport(settings.exit.clone())
        }
    }

    override fun close() {
        tasks.close()
        val now = clock()
        for (record in sentences) {
            if (record.kind !in incoming && record.until > now) paused.save(record, now)
            world.persistentDataContainer.remove(record.kind.key)
        }
        waiting.clear()
        fair?.close()
        fair = null
        countdowns.close()
        particles?.close()
        splashes.close()
        notices.keys.toList().forEach { hide(it, moving = true) }
        spectators.clear()
        visuals.close()
        places.clear()
        incoming.clear()
    }
}
