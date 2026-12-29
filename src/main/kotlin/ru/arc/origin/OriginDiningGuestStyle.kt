package ru.arc.origin

import org.bukkit.Material
import ru.arc.config.Config
import java.util.UUID

/** A reused Citizens number alone never authorizes masking another character. */
internal data class DiningGuestStyle(
    val uuid: UUID, val coat: Material, val trim: Material, val tankard: Boolean, val hat: OriginHeadwear?,
) {
    companion object {
        fun load(source: Config, path: String): DiningGuestStyle? {
            val uuid = try { UUID.fromString(source.string("$path.uuid", "")) } catch (_: IllegalArgumentException) { return null }
            fun block(key: String, fallback: Material) =
                Material.getMaterial(source.string("$path.$key", ""))?.takeIf { it.isBlock && !it.isAir } ?: fallback
            return DiningGuestStyle(uuid, block("coat", Material.CYAN_TERRACOTTA), block("trim", Material.SMOOTH_SANDSTONE),
                source.boolean("$path.tankard", false), OriginHeadwear.load(source, "$path.headwear"))
        }
    }
}
