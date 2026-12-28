package ru.arc.origin

import org.bukkit.Chunk
import org.bukkit.WeatherType
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import java.lang.reflect.InvocationTargetException
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.floor

/** Main-thread, viewer-only winter scene. The portal module owns the clock and all entry/exit events. */
internal class OriginWinterAtmosphere(
    private val openBiomes: (World) -> OriginWinterBiomes = ::OriginWinterBiomePackets,
) {
    data class Settings(val time: Long, val snowfall: Boolean) {
        companion object {
            fun read(source: Config): Settings? {
                val winter = source.map<Any?>("plaza-decor.new-year", emptyMap())
                val row = winter["atmosphere"] as? Map<*, *> ?: return null
                if (winter["enabled"] != true || row["enabled"] != true) return null
                val time = if ("time" in row) row["time"]?.toString()?.toLongOrNull() else 13_000L
                val snowfall = if ("snowfall" in row) row["snowfall"] else false
                if (time == null || time !in 0L..23_999L || snowfall !is Boolean) {
                    warn("Skipping Origin winter atmosphere: expected time 0..23999 and boolean snowfall")
                    return null
                }
                return Settings(time, snowfall)
            }
        }
    }

    private class Viewer(val player: Player, val appliedTime: Long?) {
        val covered = mutableSetOf<Long>()
        var centerX = 0
        var centerZ = 0
        var dirty = true
        var ownsWeather = false
        var failed = false

        fun resetWeather() {
            if (ownsWeather && player.playerWeather == WeatherType.DOWNFALL) player.resetPlayerWeather()
            ownsWeather = false
        }
    }

    private class Scene(val settings: Settings, val world: World) {
        val viewers = mutableMapOf<UUID, Viewer>()
        var biomes: OriginWinterBiomes? = null
        val warnings = mutableSetOf<String>()
        var announced = false
    }

    private var scene: Scene? = null

    fun start(settings: Settings?, world: World?) {
        clear()
        if (settings == null || world == null || world.name != GUILD_WORLD) return
        val current = Scene(settings, world)
        scene = current
        if (settings.snowfall) current.attempt("biome_setup") { current.biomes = openBiomes(world) }
        world.players.forEach(::update)
    }

    fun update(player: Player) {
        val current = scene ?: return
        if (player.world !== current.world || !player.isOnline || player.hasMetadata("NPC")) return leave(player)
        if (current.viewers[player.uniqueId]?.player === player) return
        current.attempt("arrival") {
            val time = current.settings.time.takeIf { player.isPlayerTimeRelative && player.playerTimeOffset == 0L }
            current.viewers[player.uniqueId] = Viewer(player, time)
            if (time != null) player.setPlayerTime(time, false)
        }
    }

    fun leave(player: Player) {
        val current = scene ?: return
        val viewer = current.viewers[player.uniqueId] ?: return
        if (viewer.player !== player) return
        current.viewers.remove(player.uniqueId)
        // The client has discarded the old world. Never send its palettes into the destination.
        current.release(viewer, restore = false)
    }

    fun clear() {
        val current = scene ?: return
        scene = null
        current.viewers.values.forEach { current.release(it, restore = true) }
    }

    private fun Scene.release(viewer: Viewer, restore: Boolean) {
        stopSnow(viewer, restore)
        val player = viewer.player
        attempt("clock_reset") {
            if (viewer.appliedTime != null && !player.isPlayerTimeRelative && player.playerTimeOffset == viewer.appliedTime) {
                player.resetPlayerTime()
            }
        }
    }

    private fun Scene.stopSnow(viewer: Viewer, restore: Boolean) {
        attempt("weather_reset") { viewer.resetWeather() }
        val player = viewer.player
        if (restore && viewer.covered.isNotEmpty() && player.isOnline && player.world === world) {
            attempt("biome_restore") {
                biomes?.restore(player, viewer.covered)
                viewer.covered.clear()
            }
        }
    }

    fun loaded(player: Player, chunk: Chunk) {
        val viewer = tracking(player, chunk) ?: return
        // A re-sent chunk replaces the client palette even when its coordinates haven't changed.
        viewer.covered.remove(chunk.chunkKey)
        if (abs(chunk.x - viewer.centerX) <= RADIUS && abs(chunk.z - viewer.centerZ) <= RADIUS) viewer.dirty = true
    }

    fun unloaded(player: Player, chunk: Chunk) {
        val viewer = tracking(player, chunk) ?: return
        if (viewer.covered.remove(chunk.chunkKey) && chunk.x == viewer.centerX && chunk.z == viewer.centerZ) {
            viewer.dirty = true
        }
    }

    private fun tracking(player: Player, chunk: Chunk): Viewer? {
        val current = scene ?: return null
        if (current.biomes == null || chunk.world !== current.world) return null
        return current.viewers[player.uniqueId]?.takeIf { it.player === player && !it.failed }
    }

    fun tick(tick: Int) {
        val current = scene ?: return
        val biomes = current.biomes ?: return
        for (viewer in current.viewers.values) {
            if (viewer.failed) continue
            if (!current.attempt("snowfall") { current.sync(viewer, biomes, tick) }) {
                // A failed palette would turn downfall into rain. Only retire this visit's weather.
                viewer.failed = true
                current.stopSnow(viewer, restore = true)
            }
        }
    }

    private fun Scene.sync(viewer: Viewer, biomes: OriginWinterBiomes, tick: Int) {
        val player = viewer.player
        if (!player.isOnline || player.world !== world || player.isDead) return
        val x = floor(player.x).toInt() shr 4
        val z = floor(player.z).toInt() shr 4
        val moved = x != viewer.centerX || z != viewer.centerZ
        if (!viewer.dirty && !moved && tick % 20 != 0) return
        val weather = player.playerWeather
        if (weather != WeatherType.DOWNFALL) viewer.ownsWeather = false
        val refresh = moved || viewer.dirty || weather == null
        viewer.centerX = x
        viewer.centerZ = z
        viewer.dirty = false
        if (weather == WeatherType.CLEAR) return // Respect personal weather, including CMI.
        val center = Chunk.getChunkKey(x, z)
        if (refresh) {
            if (!player.isChunkSent(center)) {
                viewer.resetWeather()
                return
            }
            val fresh = mutableListOf<Long>()
            for (cx in x - RADIUS..x + RADIUS) for (cz in z - RADIUS..z + RADIUS) {
                val key = Chunk.getChunkKey(cx, cz)
                if (key !in viewer.covered && player.isChunkSent(key)) fresh += key
            }
            if (fresh.isNotEmpty()) {
                viewer.covered.addAll(fresh)
                biomes.snow(player, fresh)
            }
        }
        if (center !in viewer.covered) return
        if (weather == null) {
            viewer.ownsWeather = true
            player.setPlayerWeather(WeatherType.DOWNFALL)
        }
        if (!announced) {
            announced = true
            info("ORIGIN_WINTER phase=SNOWFALL_ACTIVE world={} chunks={}", world.name, viewer.covered.size)
        }
    }

    private inline fun Scene.attempt(operation: String, work: () -> Unit): Boolean {
        try {
            work()
            return true
        } catch (failure: Throwable) {
            val cause = (failure as? InvocationTargetException)?.targetException ?: failure
            if (cause is CancellationException || cause is InterruptedException ||
                (cause !is Exception && cause !is LinkageError)) throw cause
            if (warnings.add(operation)) {
                warn("ORIGIN_WINTER phase=FAILED operation={} cause={}", operation, cause.javaClass.simpleName)
            }
            return false
        }
    }

    // Vanilla 26.4 draws weather up to 10 blocks from the camera. Two chunks leave room for F5,
    // biome sampling across borders and movement. Keep sent palettes until unload to avoid remeshing.
    private companion object { const val RADIUS = 2 }
}
