package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.plugin.ServicePriority
import org.bukkit.event.HandlerList
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.PluginModule
import ru.arc.logging.ArcLogging.info
import ru.arc.network.NetworkPlayerName
import ru.arc.origin.api.ArcOriginPillory
import ru.arc.origin.api.ArcOriginPilloryAudience
import ru.arc.paper.api.ArcNameplateClaim
import ru.arc.text.LocaleCatalog
import ru.arc.text.LocalizedMiniMessage
import java.util.UUID
import kotlin.math.roundToInt

internal enum class PilloryKind {
    STOCKS, CAGE, HANGING, DUNK, SPIN;

    val id = name.lowercase()
    val key = NamespacedKey("arcorigin", "pillory_$id")
    val mounted get() = this == HANGING || this == DUNK || this == SPIN
    val preferred get() = when (this) {
        DUNK -> HANGING
        SPIN -> STOCKS
        else -> this
    }

    companion object {
        val bays = listOf(STOCKS, CAGE, HANGING)
    }
}

internal enum class PilloryThrow(val mark: Char) { TOMATO('t'), MANURE('m') }

internal object OriginPilloryModule : PluginModule {
    override val name = "OriginPillory"
    private var game: OriginPillory? = null
    val snowStage get() = game

    fun flightStatus() = game?.flightStatus() ?: "pillory=inactive"
    fun usingStage(id: UUID) = game?.usingStage(id) == true
    fun mugInput(id: UUID) = game?.fair?.mugInput(id) == true
    fun takeAtPlate(player: Player, plate: Entity) = game?.fair?.takeAtPlate(player, plate) == true

    override fun init() {
        val plugin = ArcOriginPlugin.instance
        val source = ConfigManager.ofModule(plugin.legacyDataPath, "origin-pillory.yml")
        val spawn = ConfigManager.ofModule(plugin.legacyDataPath, "origin-spawn.yml")
        if (!enabled(spawn, source)) return
        val world = checkNotNull(Bukkit.getWorld(OriginDiningLayout.WORLD))
        val settings = PillorySettings(source, world)
        val props = plugin.propDisplays()
        // The hand must disappear in the same submission that creates the projectile.
        val flights = plugin.flightDisplays()
        val visuals = OriginPilloryVisuals(props, flights, settings::retort, settings.monologue, settings::hitLine)
        val host = OriginPillory(world, settings, props, visuals = visuals, announce = { player ->
            plugin.server.servicesManager.load(ArcOriginPilloryAudience::class.java)?.announce(player)
        }, carry = PilloryCarry(flights), santa = { OriginPortalsModule.santa }, particles = PilloryParticles(plugin))
        game = host
        try {
            host.spectators.bindPiles(plugin)
            host.open()
            host.openFair(plugin, source)
            plugin.server.pluginManager.registerEvents(host, plugin)
            plugin.server.pluginManager.registerEvents(host.spectators, plugin)
            plugin.server.servicesManager.register(ArcOriginPillory::class.java, host, plugin, ServicePriority.Normal)
            plugin.server.servicesManager.register(ArcNameplateClaim::class.java, host, plugin, ServicePriority.Normal)
            info("ORIGIN_PILLORY phase=READY world={} places={} active={}", world.name, host.settings.feet.size, host.sentences.size)
        } catch (failure: Exception) {
            shutdown()
            throw failure
        }
    }

    fun enabled(spawn: Config, source: Config) =
        spawn.bool("enabled", false) && source.bool("enabled", false) &&
            spawn.string("world") == OriginDiningLayout.WORLD && source.string("world") == OriginDiningLayout.WORLD

    override fun shutdown() {
        val old = game ?: return
        game = null
        Bukkit.getServicesManager().unregister(ArcNameplateClaim::class.java, old)
        Bukkit.getServicesManager().unregister(ArcOriginPillory::class.java, old)
        HandlerList.unregisterAll(old)
        HandlerList.unregisterAll(old.spectators)
        old.close()
    }
}

internal class PillorySettings(source: Config, world: World) {
    private val yaw = source.real("yaw").also { require(it in -180.0..180.0 && it % 90.0 == 0.0) }

    private fun point(source: Config, key: String, world: World): Location {
        val point = OriginTrainingDummyPoint.parse(source.string(key), yaw, 0.0).inWorld(world)
        require(point.x.isFinite() && point.z.isFinite() && point.y >= world.minHeight && point.y + 3 < world.maxHeight)
        return point
    }

    val feet = PilloryKind.bays.associateWith { point(source, it.id, world) }
    val piles = PilloryThrow.entries.associateWith { point(source, it.name.lowercase(), world) }
    val relic = source.string("relic", "").takeIf { it.isNotBlank() }?.let { point(source, "relic", world) }
    val relicName = source.string("relic-name", "addscoren").also { require(NetworkPlayerName.parseOrNull(it) != null) }
    val stocksSkeleton = source.bool("stocks-skeleton", false)
    val winterAccessories = source.bool("winter-accessories", false)
    val hasProps = relic != null || stocksSkeleton
    val exit = point(source, "exit", world).apply { yaw = Location.normalizeYaw(yaw + 180f) }
    private val openers = source.stringListOrNull("openers").orEmpty().distinct()
    private val hits = PilloryThrow.entries.associateWith { item ->
        source.stringListOrNull("hit-${item.name.lowercase()}").orEmpty()
            .filter { it.length <= 12 && validPilloryText(it) }.distinct()
            .ifEmpty { listOf(if (item == PilloryThrow.TOMATO) "Получай!" else "Обосран!") }
    }

    fun hitLine(item: PilloryThrow, previous: String?): String {
        val lines = hits.getValue(item)
        return if (previous == null || lines.size == 1) lines.first() else lines.filterNot { it == previous }.random()
    }

    private fun replies(source: Config, key: String, fallback: String) = source.stringListOrNull(key).orEmpty()
        .distinct().filter { it.length <= 23 && validPilloryText(it) }.ifEmpty { listOf(fallback) }

    private val prisoners = replies(source, "retort-prisoner", "Я вам ещё покажу!")
    private val bones = replies(source, "retort-relic", "Я сдох, а вы всё тут?!")
    private val bound = replies(source, "retort-stocks-skeleton", "Руки заняты!")
    val monologue = source.stringListOrNull("relic-monologue").orEmpty()
        .map { episode -> episode.split('|').map(String::trim) }
        .filter { lines -> lines.size in 1..6 && lines.all { it.length <= 23 && validPilloryText(it) } }

    private fun reply(lines: List<String>, previous: String?) =
        if (lines.size == 1) lines.first() else lines.filterNot { it == previous }.random()

    fun retort(skeleton: Boolean, previous: String?) = reply(if (skeleton) bones else prisoners, previous)
    fun stocksRetort(previous: String?) = reply(bound, previous)

    init {
        require(feet.values.all { at ->
            at.distanceSquared(exit) >= 4 && feet.values.all { it === at || at.distanceSquared(it) >= 16 }
        }) { "Leave four blocks between pillories and two blocks to the exit" }
        val props = feet.values + piles.values + exit + listOfNotNull(relic)
        require(props.all { at -> props.all { it === at || at.distanceSquared(it) >= 4 } }) {
            "Leave two blocks between fixtures, supplies and the exit"
        }
        require(openers.size >= 4 && openers.all(::validPilloryText)) { "origin-pillory needs at least four distinct openers" }
    }

    fun opener(previous: String?, occupied: Collection<PillorySentence>): String =
        openers.filter { line -> line != previous && occupied.none { it.opener == line } }.random()

    fun notice(record: PillorySentence): Component {
        val total = PilloryThrow.MANURE.stainLimit()
        val filled = record.stains.count { it == PilloryThrow.MANURE }.coerceAtMost(total)
        val header = Component.text()
            .append(Component.text(record.name, TextColor.color(0xA9E3FF)))
            .appendNewline()
        repeat(filled) { index ->
            val color = TextColor.lerp(index.toFloat() / (total - 1), TextColor.color(0xB87335), TextColor.color(0xFFCF70))
            header.append(Component.text("▌", color))
        }
        return header.append(Component.text("▌".repeat(total - filled), TextColor.color(0x73767E)))
            .append(Component.text(" ${(100.0 * filled / total).roundToInt()}%", NamedTextColor.WHITE))
            .appendNewline().append(line("notice", sentence = record)).build()
    }

    private val text = LocalizedMiniMessage(listOf("ru", "en").associateWith { language ->
        val messages = source.map<String>(language)
        object : LocaleCatalog {
            override fun scalar(path: String) = messages[path]
            override fun lines(path: String): List<String>? = null
        }
    }, { "ru" })

    fun line(key: String, language: String? = null, sentence: PillorySentence? = null, now: Long = 0L): Component {
        return text.render(key, language, if (sentence == null) emptyMap() else mapOf(
            "kind" to text.render(sentence.kind.id, language),
            "player" to Component.text(sentence.name),
            "time" to Component.text(sentence.remaining(now)),
            "opener" to Component.text(sentence.opener),
            "crime" to Component.text(sentence.crime),
        ))
    }
}

/** Active places store absolute deadlines. PilloryPauses freezes the balance on disconnect. */
internal data class PillorySentence(
    val kind: PilloryKind, val id: UUID, val name: String, val until: Long, val opener: String, val crime: String,
    val stains: List<PilloryThrow> = emptyList(),
    // Only a live reservation owns a bay. A resumed sentence gets a fresh allocation.
    val bay: PilloryKind? = null,
) {
    val slot get() = bay ?: kind.preferred
    fun encode() = "$id\n$name\n$until\n$opener\n$crime" +
        if (stains.isEmpty()) "" else stains.joinToString("", prefix = "\n") { it.mark.toString() }
    fun remaining(now: Long): String {
        val seconds = ((until - now).coerceAtLeast(0L) + 999) / 1000
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    companion object {
        fun read(kind: PilloryKind, raw: String, now: Long): PillorySentence? {
            val parts = raw.split('\n', limit = 7)
            if (parts.size !in 5..6 || !validPilloryText(parts[3]) || !validPilloryText(parts[4])) return null
            val id = runCatching { UUID.fromString(parts[0]) }.getOrNull() ?: return null
            val name = NetworkPlayerName.parseOrNull(parts[1]) ?: return null
            val until = parts[2].toLongOrNull()?.takeIf { it > now && it <= now + 3_600_000 } ?: return null
            val marks = readPilloryStains(parts.getOrNull(5).orEmpty())
            return PillorySentence(kind, id, name.value, until, parts[3], parts[4], marks)
        }
    }
}

internal fun readPilloryStains(raw: String) = buildList<PilloryThrow> {
    for (mark in raw.take(PilloryThrow.entries.sumOf { it.stainLimit() })) {
        val item = PilloryThrow.entries.find { it.mark == mark } ?: continue
        if (count { it == item } < item.stainLimit()) add(item)
    }
}

internal fun validPilloryText(value: String) = value.isNotBlank() && value.codePointCount(0, value.length) <= 64 &&
    value.none { it.isISOControl() || it == '§' || it == '\u2028' || it == '\u2029' || it.category == CharCategory.FORMAT }
