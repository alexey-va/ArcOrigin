package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.particle.PaperViewerParticles
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Main-thread, viewer-only winter scene. The portal module owns the clock and all entry/exit events. */
internal class OriginWinterAtmosphere(
    private val random: Random = Random.Default,
    private val openParticles: () -> PaperViewerParticles = {
        check(Bukkit.getPluginManager().isPluginEnabled("packetevents")) { "PacketEvents is unavailable" }
        PaperViewerParticles(ArcOriginPlugin.instance, "origin-snow")
    },
) {
    data class Settings(val time: Long, val flakes: Int) {
        companion object {
            fun read(source: Config): Settings? {
                val winter = source.map<Any?>("plaza-decor.new-year", emptyMap())
                val row = winter["atmosphere"] as? Map<*, *> ?: return null
                if (winter["enabled"] != true || row["enabled"] != true) return null
                fun number(key: String, default: Int): Int? =
                    if (key in row) row[key]?.toString()?.toIntOrNull() else default

                val time = number("time", 13_000)
                val flakes = number("flakes", 3)
                if (time == null || time !in 0..23_999 || flakes == null || flakes !in 0..6) {
                    warn("Skipping Origin winter atmosphere: expected time 0..23999 and flakes 0..6")
                    return null
                }
                return Settings(time.toLong(), flakes)
            }
        }
    }

    private class Viewer(val player: Player, val appliedTime: Long?) {
        val phase = Math.floorMod(player.entityId, PERIOD)

        fun release() {
            // A personal clock set by another owner after arrival takes precedence.
            if (appliedTime != null && !player.isPlayerTimeRelative && player.playerTimeOffset == appliedTime) {
                player.resetPlayerTime()
            }
        }
    }

    private class Scene(val settings: Settings, val world: World) {
        val viewers = mutableMapOf<UUID, Viewer>()
        var particles: PaperViewerParticles? = null
        val warnings = mutableSetOf<String>()
    }

    private var scene: Scene? = null

    fun start(settings: Settings?, world: World?) {
        clear()
        if (settings == null || world == null || world.name != GUILD_WORLD) return
        val current = Scene(settings, world)
        scene = current
        if (settings.flakes > 0) current.attempt("particle setup") { current.particles = openParticles() }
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
        current.attempt("clock reset") { viewer.release() }
    }

    fun clear() {
        val current = scene ?: return
        scene = null
        current.viewers.values.forEach { viewer -> current.attempt("clock reset") { viewer.release() } }
        current.particles?.close()
    }

    fun tick(tick: Int) {
        val current = scene ?: return
        val particles = current.particles ?: return
        val phase = tick % PERIOD
        for (viewer in current.viewers.values) {
            if (viewer.phase != phase) continue
            val player = viewer.player
            current.attempt("snow") {
                if (player.isOnline && player.world === current.world && !player.isDead) {
                    snow(player, current.world, particles, current.settings.flakes)
                }
            }
        }
    }

    private fun snow(player: Player, world: World, particles: PaperViewerParticles, flakes: Int) {
        val eye = player.eyeLocation
        if (!world.openSky(eye)) return
        // Rotate a loose fan each pass. Keep the opaque sprites away from the face and spread them
        // across the street, including the sides. The vanilla particle adds its own drift and gravity.
        val turn = random.nextDouble(2 * PI)
        repeat(flakes) { index ->
            val angle = turn + (index + random.nextDouble(.1, .9)) * (2 * PI / flakes)
            val distance = random.nextDouble(3.75, 12.0)
            val at = Location(world, eye.x + cos(angle) * distance, eye.y + random.nextDouble(.35, 4.5),
                eye.z + sin(angle) * distance)
            if (world.openSky(at)) particles.emit(player, at, Particle.SNOWFLAKE, 0, .012, -.035, .004, 1.0)
        }
    }

    private fun World.openSky(at: Location): Boolean =
        at.blockY in minHeight until maxHeight && isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) &&
            getHighestBlockYAt(at.blockX, at.blockZ, HeightMap.MOTION_BLOCKING) < at.blockY

    private inline fun Scene.attempt(operation: String, work: () -> Unit) {
        try {
            work()
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            if (warnings.add(operation)) warn("Origin winter {} failed: {}", operation, failure.javaClass.simpleName)
        }
    }

    private companion object { const val PERIOD = 5 }
}
