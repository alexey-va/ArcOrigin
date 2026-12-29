package ru.arc.origin

import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.paper.display.PacketDisplayAudienceGroup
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
    private val renderer: PaperPacketDisplays, world: World, frame: Int, private val visible: (Player) -> Boolean,
) : AutoCloseable {
    private val viewers = mutableSetOf<Player>()
    private var audience: PacketDisplayAudienceGroup? = null
    private val model = OriginJobScene(renderer, world, frame, displayRange = 32f / 64f, audienceAt = { checkNotNull(audience) })

    val displayCount get() = model.parts.size
    operator fun contains(viewer: Player) = viewer in viewers

    // Called at the normal audience scan, including when a rank changes while the player stands still.
    fun update(viewer: Player, current: List<JobPart>) {
        if (!viewer.hasPermission("group.newbie") || viewer.hasPermission("group.admin")) {
            remove(viewer)
        } else if (viewers.add(viewer)) {
            rebind()
            if (viewers.size == 1) show(current)
        }
    }

    fun remove(viewer: Player) {
        if (viewers.remove(viewer)) rebind()
    }

    // The renderer can sample the two figures on different ticks. Replacing the gate
    // invalidates a partial capture while keeping the same display IDs and pose.
    private fun rebind() {
        val previous = audience
        try {
            if (viewers.isEmpty()) {
                audience = null
                model.show(emptyList())
            } else {
                audience = renderer.createAudienceGroup { it in viewers && visible(it) }
                model.refreshAudience()
            }
        } finally {
            previous?.close()
        }
    }

    fun show(parts: List<JobPart>) {
        if (viewers.isNotEmpty()) model.show(parts.map { it.copy(glow = 0x62F2D1) })
    }

    override fun close() {
        viewers.clear()
        try { model.close() } finally { audience?.close() }
    }
}
