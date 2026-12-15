package ru.arc.origin

import ru.arc.config.Config
import ru.arc.config.ConfigManager
import java.nio.file.Path

/** Immutable per reload. Installations without the configured Spawn retain the original activities. */
internal object OriginAttractions {
    private var active: Config? = null
    val restaurant get() = active?.bool("restaurant", false) == true
    val forge get() = active?.bool("forge", false) == true
    val stable get() = active?.bool("stable", false) == true
    val workshop get() = active?.bool("workshop", false) == true
    val auction get() = active?.bool("auction", false) == true

    fun load(path: Path) {
        val spawn = ConfigManager.ofModule(path, "origin-spawn.yml")
        active = ConfigManager.ofModule(path, "origin-attractions.yml").takeIf {
            spawn.bool("enabled", false) && spawn.string("world", "").let { world ->
                world.isNotBlank() && world == it.string("world", "")
            }
        }
    }

    fun theatre(spawn: OriginSpawnConfig): TheatreSettings? {
        val config = active ?: return null
        if (!spawn.enabled || spawn.worldName != config.string("world", "") || !config.bool("theatre.enabled", false)) return null
        return TheatreSettings(config, spawn.worldName, auction && spawn.showcaseEnabled)
    }

    fun offers(craft: TheatreCraft): Boolean = when (craft) {
        TheatreCraft.MEAL -> restaurant
        TheatreCraft.HINGE -> forge
        TheatreCraft.HORSE -> stable
        TheatreCraft.CURTAIN -> workshop
    }
}

internal data class TheatreAnchor(val x: Double, val y: Double, val z: Double, val yaw: Float)

internal class TheatreSettings(private val config: Config, val world: String, val voting: Boolean) {
    val intervalMinutes = config.integer("theatre.interval-minutes", 10)
    val showSeconds = config.integer("theatre.show-seconds", 24)
    val frameTicks = config.long("theatre.frame-ticks", 3L).coerceIn(2L, 6L)
    val radius = config.integer("theatre.audience-blocks", 24).coerceIn(10, 40)
    val stage = anchor("stage")
    val lantern = anchor("lantern")
    val flower = anchor("flower")

    fun text(key: String) = config.string("theatre.text.$key", key)

    private fun anchor(key: String): TheatreAnchor {
        fun read(field: String) = requireNotNull(config.doubleOrNull("theatre.$key.$field")?.takeIf(Double::isFinite)) {
            "Missing or invalid theatre.$key.$field"
        }
        return TheatreAnchor(read("x"), read("y"), read("z"), read("yaw").toFloat())
    }
}
