package ru.arc.origin

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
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
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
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
    private val visuals: OriginPilloryVisuals = OriginPilloryVisuals(renderer),
    carry: PilloryCarry = PilloryCarry(renderer),
    private val busy: (UUID) -> Boolean = ::originBusyElsewhere,
) : Listener, ArcOriginPillory, AutoCloseable {
    private data class Arrival(val actor: String, val deadline: Long, val minutes: Int)
    private val incoming = mutableMapOf<PilloryKind, Arrival>()
    private val places = mutableMapOf<PilloryKind, PillorySentence>()
    val sentences: Collection<PillorySentence> get() = places.values
    private val lastOpener = NamespacedKey("arcorigin", "pillory_last_opener")
    private val savedPlace = NamespacedKey("arcorigin", "pillory_logout")
    private val notices = mutableMapOf<PilloryKind, PacketTextDisplay>()
    private var chair: ArmorStand? = null
    private var ticker: ScheduledTask? = null
    private var nextUpdate = 0L
    val spectators = PillorySpectators(this, visuals, carry, clock)

    fun open() {
        val storage = world.persistentDataContainer
        val now = clock()
        for (kind in PilloryKind.entries) {
            val raw = storage.get(kind.key, PersistentDataType.STRING) ?: continue
            val record = PillorySentence.read(kind, raw, now)
            if (record != null && sentences.none { it.id == record.id }) places[kind] = record
            else storage.remove(kind.key)
        }
        if (places.isNotEmpty()) startTimer()
    }

    override fun active(playerId: UUID): Boolean {
        val now = clock()
        return sentences.any { it.id == playerId && it.until > now && (incoming[it.kind]?.deadline ?: Long.MAX_VALUE) > now }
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
            val record = sentences.find { it.name.equals(args[1], ignoreCase = true) } ?: return reply("absent")
            release(record, actor)
            return reply("removed", record)
        }
        val kind = PilloryKind.entries.firstOrNull { it.id == action } ?: return reply("usage")
        val name = args.getOrNull(1)?.let(NetworkPlayerName::parseOrNull)?.value ?: return reply("usage")
        val first = args.getOrNull(2)
        val timed = first != null && first.removePrefix("-").all(Char::isDigit)
        val minutes = if (timed) first.toIntOrNull() else 5
        if (minutes == null || minutes !in 1..60) return reply("duration")
        val crime = args.drop(if (timed) 3 else 2).joinToString(" ").trim()
        if (!validPilloryText(crime)) return reply("reason")
        if (targetId == null) return reply("missing")
        if (sentences.any { it.id == targetId || it.name.equals(name, true) }) return reply("duplicate")
        places[kind]?.let { return reply("taken", it) }
        if (!safe(settings.feet.getValue(kind), kind == PilloryKind.HANGING)) return reply("unsafe")

        val player = Bukkit.getPlayer(targetId)
        val opener = settings.opener(world.persistentDataContainer.get(lastOpener, PersistentDataType.STRING), sentences)
        val record = PillorySentence(kind, targetId, name, now + minutes * 60_000L, opener, crime)
        if (player == null) {
            if (Bukkit.getPlayerExact(name) != null) return reply("missing")
            places[kind] = record
            incoming[kind] = Arrival(actor, now + 20_000, minutes)
            startTimer()
            return Result(true, text("pending", record))
        }
        val error = admit(actor, player, record)
        return if (error == null) reply("row", record) else reply(error)
    }

    private fun admit(actor: String, player: Player, record: PillorySentence): String? {
        val id = player.uniqueId
        if (id != record.id || !player.name.equals(record.name, true) || !player.isOnline ||
            player.isDead || player.gameMode == GameMode.SPECTATOR) return "missing"
        if (busy(id) || player.isInsideVehicle || player.passengers.isNotEmpty() || player.isSleeping)
            return "blocked"
        if (!seat(record, player)) return "unsafe"
        val storage = world.persistentDataContainer
        places[record.kind] = record
        incoming.remove(record.kind)
        storage.set(record.kind.key, PersistentDataType.STRING, record.encode())
        storage.set(lastOpener, PersistentDataType.STRING, record.opener)
        startTimer()
        info("ORIGIN_PILLORY action=assign by={} player={} kind={} until={} crime={}", actor, id, record.kind, record.until, record.crime)
        runCatching { announce(player) }.onFailure { warn("ORIGIN_PILLORY phase=ANNOUNCE_FAILED player=$id", it) }
        return null
    }

    private fun safe(at: Location, hanging: Boolean = false): Boolean {
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        val block = at.block
        val height = if (hanging) 5 else 3
        return block.getRelative(0, -1, 0).type.isSolid && (0 until height).all { block.getRelative(0, it, 0).type.isAir }
    }

    // Same marker-seat convention as ARC thrones. The client supplies the seated pose.
    private fun sit(player: Player, at: Location): Boolean {
        val seat = at.clone().add(0.0, 1.65, 0.0)
        val carrier = world.spawn(seat, ArmorStand::class.java) {
            it.isMarker = true
            it.isVisible = false
            it.isPersistent = false
            it.isInvulnerable = true
            it.setGravity(false)
        }
        chair = carrier
        return carrier.isValid && carrier.addPassenger(player) && player.vehicle == carrier && carrier.isValid
    }

    private fun seat(record: PillorySentence, player: Player): Boolean {
        val kind = record.kind
        val at = settings.feet.getValue(kind)
        val hanging = kind == PilloryKind.HANGING
        if (!safe(at, hanging)) return false
        val before = player.location
        val sneaking = player.isSneaking
        var moved = false
        var ready = false
        try {
            moved = player.teleport(at.clone())
            if (!moved || !atPlace(player, at)) return false
            if (kind != PilloryKind.CAGE && player.isSneaking) player.isSneaking = false
            if (hanging && !sit(player, at)) return false
            visuals.show(kind, at.clone(), player, record.stains)
            if (notices.isEmpty()) visuals.supplies(settings.piles.getValue(PilloryThrow.TOMATO), settings.piles.getValue(PilloryThrow.MANURE))
            val bottom = if (hanging) 4.42 else 2.65
            val notice = renderer.spawnText(at.clone().add(0.0, bottom, 0.0), settings.line("notice", sentence = record))
            notices[kind] = notice
            notice.apply {
                billboard = Display.Billboard.CENTER
                isShadowed = true
                backgroundColor = Color.fromARGB(140, 0, 0, 0)
                viewRange = 14f / 64f
                lineWidth = 112
                transformation = Transformation(Vector3f(), Quaternionf(), Vector3f(1.36f), Quaternionf())
            }
            spectators.drop(record.id)
            player.sendActionBar(settings.line("timer", player.locale().language, record, clock()))
            ready = true
            return true
        } catch (failure: Exception) {
            warn("ORIGIN_PILLORY phase=SEAT_FAILED kind=$kind player=${record.id}", failure)
            return false
        } finally {
            if (moved && !ready) {
                hide(kind)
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
        if (places.isEmpty()) {
            ticker?.cancel()
            ticker = null
        }
        info("ORIGIN_PILLORY action=release by={} player={} kind={}", by, record.id, record.kind)
        if (!seated) return
        val player = Bukkit.getPlayer(record.id) ?: return
        if (player.world.uid != world.uid || player.isDead) return
        player.sendActionBar(settings.line("freed", player.locale().language))
        if (safe(settings.exit) && player.location.distanceSquared(settings.feet.getValue(record.kind)) <= 9.0)
            player.teleport(settings.exit.clone())
    }

    private fun hide(kind: PilloryKind) {
        val notice = notices.remove(kind)
        if (kind == PilloryKind.HANGING) {
            val carrier = chair
            chair = null
            carrier?.remove()
        }
        notice?.remove()
        visuals.hide(kind)
        if (notices.isEmpty()) {
            spectators.clear()
            visuals.clearSupplies()
        }
    }

    private fun expire(now: Long) {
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
            if (notices.isNotEmpty()) {
                try {
                    spectators.tick()
                    visuals.tick(::saveStains)
                } catch (failure: Exception) {
                    warn("ORIGIN_PILLORY phase=RENDER_FAILED", failure)
                    spectators.clear()
                    visuals.clearFlights()
                }
            }
        }
    }

    private fun saveStains(kind: PilloryKind, stains: List<PilloryThrow>) {
        val record = places[kind] ?: return
        if (!shown(kind) || record.stains == stains) return
        val updated = record.copy(stains = stains.toList())
        places[kind] = updated
        world.persistentDataContainer.set(kind.key, PersistentDataType.STRING, updated.encode())
    }

    /** At most three UUIDs, including rejoin, respawn and module reload. */
    private fun refresh(record: PillorySentence, now: Long) {
        val kind = record.kind
        val player = Bukkit.getPlayer(record.id)
        if (player == null || !player.isOnline || player.isDead) {
            if (kind in notices) hide(kind)
            return
        }
        incoming[kind]?.let {
            val error = admit(it.actor, player, record.copy(until = now + it.minutes * 60_000L))
            if (error != null) release(record, error)
            return
        }
        val at = settings.feet.getValue(kind)
        if (kind in notices && inPlace(player, kind)) {
            if (!safe(at, kind == PilloryKind.HANGING)) return release(record, "unavailable")
            player.sendActionBar(settings.line("timer", player.locale().language, record, now))
            return
        }
        if (kind in notices) hide(kind)
        if (world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) && !seat(record, player)) release(record, "unavailable")
    }

    internal fun inPlace(player: Player, kind: PilloryKind): Boolean {
        if (kind != PilloryKind.HANGING) return atPlace(player, settings.feet.getValue(kind))
        val seat = chair ?: return false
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
        if (record.kind == PilloryKind.HANGING && inPlace(event.player, record.kind)) return
        val at = settings.feet.getValue(record.kind)
        val to = event.to
        val turn = Location.normalizeYaw(to.yaw - at.yaw)
        if (record.kind == PilloryKind.STOCKS && abs(turn) > 45f) {
            event.to = at.clone().apply { yaw = at.yaw + turn.coerceIn(-45f, 45f); pitch = to.pitch }
        } else if (event.hasChangedPosition()) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) {
        val record = seated(event.player) ?: return
        if (record.kind == PilloryKind.HANGING || event.to.world?.uid != world.uid ||
            event.to.distanceSquared(settings.feet.getValue(record.kind)) > .0001)
            event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (event.isSneaking && seated(event.player)?.kind?.let { it != PilloryKind.CAGE } == true) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        if (event.dismounted == chair && event.isCancellable) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        if (event.mount == chair && shown(PilloryKind.HANGING)) event.isCancelled = true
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
        if (seated(event.player) != null) event.isCancelled = true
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
        val kind = seated(player)?.kind ?: return
        player.persistentDataContainer.set(savedPlace, PersistentDataType.STRING, kind.id)
        hide(kind)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        val saved = player.persistentDataContainer.get(savedPlace, PersistentDataType.STRING) ?: return
        player.persistentDataContainer.remove(savedPlace)
        val place = PilloryKind.entries.firstOrNull { it.id == saved } ?: return
        // The deadline might have passed while offline, and a new prisoner may already occupy this spot.
        tasks.runLater(2) {
            if (Bukkit.getPlayer(player.uniqueId) === player && !active(player.uniqueId) &&
                player.world.uid == world.uid && !player.isDead &&
                player.location.distanceSquared(settings.feet.getValue(place)) <= 4.0 && safe(settings.exit))
                player.teleport(settings.exit.clone())
        }
    }

    override fun close() {
        tasks.close()
        PilloryKind.entries.forEach(::hide)
        visuals.close()
        places.clear()
        incoming.clear()
    }
}
