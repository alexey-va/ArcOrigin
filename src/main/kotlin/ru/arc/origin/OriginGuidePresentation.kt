package ru.arc.origin

import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.paper.display.PaperPacketDisplays

internal fun scribeScale(id: Int) = if (id == Artisan.GUIDE.id) 1.5 else 1.0

internal fun JobPoint.scaledAbout(feet: JobPoint, scale: Double): JobPoint {
    val delta = (this - feet) * scale
    return feet.offset(delta.x, delta.y, delta.z)
}

internal fun List<JobPart>.scaledFigure(feet: JobPoint, scale: Double): List<JobPart> {
    if (scale == 1.0) return this
    return map { part ->
        part.copy(at = part.at.scaledAbout(feet, scale), width = part.width * scale, height = part.height * scale,
            depth = part.depth * scale, itemDepth = if (part.block) part.itemDepth else part.itemDepth * scale)
    }
}

/** One shared second audience for the animated guide. No outline on the invisible Citizens player. */
internal class OriginGuideOutline(
    renderer: PaperPacketDisplays, world: World, frame: Int, visible: (Player) -> Boolean,
) : AutoCloseable {
    private val viewers = mutableSetOf<Player>()
    private val audience = lazy(LazyThreadSafetyMode.NONE) {
        renderer.createAudienceGroup { it in viewers && visible(it) }
    }
    private val model = OriginJobScene(renderer, world, frame, displayRange = 32f / 64f, audienceAt = { audience.value })

    val displayCount get() = model.parts.size
    operator fun contains(viewer: Player) = viewer in viewers

    // Called at the normal audience scan, including when a rank changes while the player stands still.
    fun update(viewer: Player, current: List<JobPart>) {
        if (!viewer.hasPermission("group.newbie") || viewer.hasPermission("group.admin")) {
            remove(viewer)
        } else if (viewers.add(viewer) && viewers.size == 1 && current.isNotEmpty()) {
            show(current)
        }
    }

    fun remove(viewer: Player) {
        if (viewers.remove(viewer) && viewers.isEmpty()) model.show(emptyList())
    }

    fun show(parts: List<JobPart>) {
        if (viewers.isNotEmpty()) model.show(parts.map { it.copy(glow = 0x62F2D1) })
    }

    override fun close() {
        viewers.clear()
        try { model.close() } finally { if (audience.isInitialized()) audience.value.close() }
    }
}
