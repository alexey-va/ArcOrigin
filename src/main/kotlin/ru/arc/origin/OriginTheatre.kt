package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.core.LifecycleTaskScope
import ru.arc.origin.menu.OriginMenus
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogScreen
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.logging.Level

/** Spawn-local host. A failed decorative effect must never interrupt a shift settlement. */
internal object OriginTheatre {
    private var running: TheatreCompany? = null
    val enabled get() = running != null

    fun apply(spawn: OriginSpawnConfig) {
        close()
        try {
            val settings = OriginAttractions.theatre(spawn) ?: return
            val company = TheatreCompany(settings)
            running = company
            company.start()
        } catch (failure: Exception) {
            close()
            ArcOriginPlugin.instance.logger.log(Level.SEVERE, "Theatre unavailable. Check origin-attractions.yml", failure)
        }
    }

    fun close() {
        val old = running
        running = null
        if (old != null) runCatching { old.close() }.onFailure {
            ArcOriginPlugin.instance.logger.log(Level.WARNING, "Could not retire all theatre props", it)
        }
    }

    fun handle(event: PlayerInteractEntityEvent) = running?.handle(event) == true

    fun contribute(player: Player, craft: TheatreCraft, variant: Int = 0) {
        if (player.world.name == running?.settings?.world) credit(player.uniqueId, craft, variant)
    }

    /** A validated Origin order may finish settling after its maker has left Spawn. */
    fun credit(playerId: UUID, craft: TheatreCraft, variant: Int = 0) {
        val current = running ?: return
        try {
            if (OriginAttractions.offers(craft)) current.deliver(playerId, craft, variant)
        } catch (failure: Exception) {
            ArcOriginPlugin.instance.logger.log(Level.WARNING, "Could not present theatre delivery $craft", failure)
        }
    }
}

private const val GOLD = 0xFFD17D
private const val PAPER = 0xEEE3CF
private const val JADE = 0x83E5CD
private const val ROSE = 0xFFA8B5
private fun line(value: String, color: Int = PAPER) = Component.text(value, TextColor.color(color))
private val moscowTime = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Europe/Moscow"))

private class TheatreCompany(val settings: TheatreSettings) : AutoCloseable {
    private val clock = TheatreProgramme(settings.intervalMinutes, settings.showSeconds)
    private val tasks = LifecycleTaskScope()
    private val sites = buildList {
        val displays = ArcOriginPlugin.instance.propDisplays()
        add(TheatreScenery(displays, settings, settings.stage))
        if (settings.voting) {
            add(TheatreScenery(displays, settings, settings.lantern, false))
            add(TheatreScenery(displays, settings, settings.flower, true))
        }
    }
    private var lastBeat = -1
    private var lastTitle = -1L
    private var nextScan = 0L
    private val nextClick = mutableMapOf<UUID, Long>()
    private var audience = emptyList<UUID>()

    fun start() {
        tasks.runTimer(1L, settings.frameTicks) {
            try {
                tick(System.currentTimeMillis())
            } catch (failure: Exception) {
                OriginTheatre.close()
                ArcOriginPlugin.instance.logger.log(Level.SEVERE, "Origin theatre stopped after a rendering error", failure)
            }
        }
        ArcOriginPlugin.instance.logger.info("Origin theatre ready world=${settings.world} interval=${settings.intervalMinutes}m voting=${settings.voting}")
    }

    fun deliver(playerId: UUID, craft: TheatreCraft, variant: Int) {
        val next = clock.next(System.currentTimeMillis())
        if (!next.deliver(playerId, craft, variant)) return
        val player = Bukkit.getPlayer(playerId)?.takeIf { it.isOnline && it.world.name == settings.world } ?: return
        player.sendMessage(line(settings.text("title"), GOLD)
            .append(line(" · " + settings.text(craft.name.lowercase()), JADE))
            .append(Component.newline()).append(line(settings.text("route") + " · " + time(next))))
    }

    fun handle(event: PlayerInteractEntityEvent): Boolean {
        val entity = event.rightClicked
        val site = sites.firstOrNull { it.targetId == entity.uniqueId } ?: return false
        event.isCancelled = true
        val player = event.player
        if (event.hand != EquipmentSlot.HAND || !site.ready || player.world.name != settings.world ||
            player.world != entity.world || player.location.distanceSquared(entity.location) > 36 ||
            !player.hasLineOfSight(entity)) return true
        val now = System.currentTimeMillis()
        if (now < (nextClick[player.uniqueId] ?: 0L)) return true
        nextClick[player.uniqueId] = now + 300L
        val round = clock.next(now)
        val choice = site.garden
        if (choice == null) {
            OriginMenus.beginDialogFlow(player)
            OriginMenus.openDialog(player, programme(player.uniqueId, round))
        } else {
            if (round.vote(player.uniqueId, choice)) {
                player.playSound(entity.location, Sound.BLOCK_NOTE_BLOCK_CHIME, .58f, if (choice) 1.5f else 1.19f)
                lastTitle = -1L
            }
            player.sendActionBar(line(settings.text("voted") + " · ").append(line(prop(choice), if (choice) ROSE else GOLD))
                .append(line(" · " + time(round))))
        }
        return true
    }

    private fun tick(now: Long) {
        if (now >= nextScan) {
            nextScan = now + 500L
            nextClick.values.removeIf { it <= now }
            val world = Bukkit.getWorld(settings.world)
            val people = world?.players.orEmpty().filterNot { it.hasMetadata("NPC") }
            for (site in sites) {
                val nearby = if (world == null) emptyList() else {
                    val floor = site.anchor.point(world)
                    people.filter { it.location.distanceSquared(floor) <= site.range * site.range }
                }
                if (site.stage) audience = nearby.map { it.uniqueId }
                if (nearby.isEmpty()) {
                    if (site.targetId != null) site.close()
                } else if (!site.ready) {
                    site.open(requireNotNull(world))
                    lastTitle = -1L
                }
            }
        }
        if (sites.none { it.ready }) return
        val world = Bukkit.getWorld(settings.world) ?: return
        val round = clock.next(now)
        val act = clock.show(now)
        val stage = sites.first()
        if (stage.ready) {
            if (act == null) {
                lastBeat = -1
                val left = round.startsAt - now
                val supplied = TheatreCraft.entries.filterTo(mutableSetOf()) { round.has(it) || left <= (4 - it.ordinal) * 2_500L }
                stage.perform(world, null, clock.curtain(round), false, supplied)
            } else {
                val seconds = (now - act.round.startsAt) * 24.0 / clock.duration
                stage.perform(world, seconds, act.wave, act.garden, allCrafts)
                score(world, seconds, act.garden)
            }
        }
        if (lastTitle == now / 1000L) return
        lastTitle = now / 1000L
        for (site in sites) {
            if (!site.ready) continue
            val choice = site.garden
            if (choice == null) {
                val seconds = (round.startsAt - now + 999) / 1000
                val countdown = "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
                site.label(if (act != null) line(settings.text("play"), GOLD) else
                    line(settings.text("title"), GOLD).append(line(" · $countdown", JADE))
                        .append(Component.newline()).append(line(settings.text("programme"))))
            } else {
                val count = if (choice) round.gardenVotes else round.lanternVotes
                site.label(line(prop(choice), if (choice) ROSE else GOLD).append(line(" · $count"))
                    .append(Component.newline()).append(line(settings.text("vote-hint"))))
            }
        }
    }

    private fun programme(visitor: UUID, round: TheatreRound): PaperDialogScreen {
        val body = mutableListOf<PaperDialogBody>()
        fun add(text: Component) { body += PaperDialogBody(text, 310) }
        add(line(settings.text("play"), GOLD).append(line(" · " + time(round), JADE)))
        for (craft in TheatreCraft.entries) {
            val mine = round.by(craft, visitor)
            val done = round.has(craft)
            val symbol = if (done) "✓ " else "· "
            val suffix = if (mine) " · ты" else if (!OriginAttractions.offers(craft)) " · горожане" else ""
            add(line(symbol + settings.text(craft.name.lowercase()) + suffix, if (mine) JADE else if (done) GOLD else PAPER))
        }
        if (settings.voting) {
            add(line(settings.text("poll")))
            round.voteOf(visitor)?.let { add(line(settings.text("voted") + " · " + prop(it), JADE)) }
        }
        add(line(settings.text("residents"), 0xBBB2AB))
        return PaperDialogScreen(
            id = "theatre.programme", title = line(settings.text("title"), GOLD), body = body,
            buttons = emptyList(),
        )
    }

    /** One note per beat at most. Skipped beats are not replayed after lag or late arrival. */
    private fun score(world: World, seconds: Double, garden: Boolean) {
        val beat = (seconds * 2).toInt()
        if (beat == lastBeat) return
        lastBeat = beat
        val pitch = notes[beat] ?: return
        val at = settings.stage.point(world, 2.2, 1.14)
        val finale = beat in 24..36
        for (id in audience) {
            val person = Bukkit.getPlayer(id)?.takeIf { it.world == world } ?: continue
            person.playSound(at, if (finale) Sound.BLOCK_NOTE_BLOCK_CHIME else Sound.BLOCK_NOTE_BLOCK_HARP,
                .52f, if (garden && finale) pitch * .84f else pitch)
            if (finale) person.spawnParticle(if (garden) Particle.CHERRY_LEAVES else Particle.END_ROD, at,
                if (beat == 28) 22 else 6, 1.05, .37, .16, .025)
        }
    }

    private fun prop(garden: Boolean) = settings.text(if (garden) "flower" else "lantern")
    private fun time(round: TheatreRound) = moscowTime.format(Instant.ofEpochMilli(round.startsAt)) + " МСК"

    override fun close() {
        tasks.close()
        sites.forEach { it.close() }
        nextClick.clear()
        audience = emptyList()
    }

    companion object {
        private val allCrafts = TheatreCraft.entries.toSet()
        private val notes = mapOf(1 to .67f, 3 to 1f, 5 to 1.19f, 7 to 1.5f, 11 to .89f, 13 to 1f,
            16 to .75f, 18 to 1f, 20 to 1.19f, 22 to 1.34f, 24 to 1.5f, 25 to 1.78f, 28 to 2f,
            30 to 1.78f, 32 to 1.5f, 36 to 1.19f, 39 to 1f, 40 to .89f, 42 to 1f, 45 to .5f)
    }
}
