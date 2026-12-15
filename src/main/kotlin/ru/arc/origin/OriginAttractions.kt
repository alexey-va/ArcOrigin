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
}
