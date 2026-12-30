package ru.arc.origin

import org.bukkit.World
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays

internal fun scribeScale(id: Int) = if (id == Artisan.GUIDE.id) 1.5 else 1.0

internal fun Player.isGuideNewcomer() = hasPermission("group.newbie") && !hasPermission("group.admin")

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

/** One outlined copy per actor, shared by selected viewers and absent when nobody needs it. */
internal class OriginFigureOutline(
    private val renderer: PaperPacketDisplays, world: World, frame: Int,
    private val guide: Boolean = false, grouped: Boolean = false, localPose: JobLocalPose? = null,
    private val visible: (Player) -> Boolean,
) : AutoCloseable {
    private class Binding(val actor: LivingEntity) {
        var requested = false
        var lease: AutoCloseable? = null
    }

    private val bindings = mutableMapOf<Player, Binding>()
    private val viewers = mutableSetOf<Player>()
    private var audience: PacketDisplayAudienceGroup? = null
    // A group holds at most eight parts. Never put the second hand rig in the original's group.
    private val poses by lazy(LazyThreadSafetyMode.NONE) { OriginFigurePoses(renderer) }
    private val model = OriginJobScene(renderer, world, frame, displayRange = 32f / 64f,
        localPose = localPose, poseAt = if (grouped) { key -> poses.part(key) } else null, audienceAt = { checkNotNull(audience) })
    private var current = emptyList<JobPart>()

    val displayCount get() = model.parts.size
    operator fun contains(viewer: Player) = viewer in viewers

    // Detach the native packet owner before concealing the citizen, including direct metadata writes.
    fun bind(viewer: Player, actor: LivingEntity) {
        val binding = Binding(actor)
        check(bindings.putIfAbsent(viewer, binding) == null)
        try {
            binding.lease = OriginServices.viewerGlowOrNull?.bindFigure(actor, viewer) { wanted ->
                if (bindings[viewer] === binding) {
                    binding.requested = wanted
                    update(viewer)
                }
            }
            update(viewer)
        } catch (failure: Throwable) {
            // A provider may invoke the initial callback before handing back its lease.
            runCatching { remove(viewer) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    // The usual scan also catches rank and public glow changes while the actor stands still.
    fun update(viewer: Player) {
        val binding = bindings[viewer] ?: return
        val selected = binding.requested || binding.actor.isGlowing ||
            (guide && viewer.isGuideNewcomer())
        if (!selected) {
            if (viewers.remove(viewer)) rebind()
        } else if (viewers.add(viewer)) {
            try {
                rebind()
                if (viewers.size == 1) show(current)
            } catch (failure: Throwable) {
                viewers.remove(viewer)
                runCatching { rebind() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }

    fun remove(viewer: Player) {
        val binding = bindings.remove(viewer) ?: return
        try { if (viewers.remove(viewer)) rebind() } finally { binding.lease?.close() }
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
        current = parts
        if (viewers.isNotEmpty()) model.show(parts.map { it.copy(glow = if (guide) 0x62F2D1 else OriginJobFocus.NEXT) })
    }

    override fun close() {
        current = emptyList()
        viewers.clear()
        for (binding in bindings.values) {
            try { binding.lease?.close() } catch (failure: Exception) {
                warn("ORIGIN_SCENE phase=FIGURE_GLOW_RELEASE_FAILED", failure)
            }
        }
        bindings.clear()
        try { model.close() } finally { audience?.close() }
    }
}
