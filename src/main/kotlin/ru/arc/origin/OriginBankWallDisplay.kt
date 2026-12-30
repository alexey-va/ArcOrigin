package ru.arc.origin

import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays

/** Nina owns the viewers and the lifetime. All blocks share one base and move by local transforms only. */
internal class OriginBankWallDisplay(
    private val renderer: PaperPacketDisplays, private val world: World, private val frameTicks: Int,
    private val audience: () -> PacketDisplayAudienceGroup,
) : AutoCloseable {
    private val delivery = OriginBankDelivery(frameTicks)
    private var sampled: List<JobPart>? = null
    private var guest: OriginBankWallGuest? = null
    private var model: OriginJobScene? = null
    val displayCount get() = model?.parts?.size ?: 0

    fun show(current: OriginBankWallGuest?, now: Int, viewers: Collection<Player>) {
        try {
            if (guest !== current) {
                guest = current
                retire()
                if (current == null) return
                model = OriginJobScene(renderer, world, frameTicks, displayRange = 32f / 64f,
                    localPose = delivery.pose, audienceAt = { audience() })
            }
            val scene = model ?: return
            val parts = current?.sample(now) ?: return
            if (parts === sampled) {
                delivery.settle(now)?.let(scene::show)
                return
            }
            sampled = parts
            val frame = OriginBankModels.wall(parts)
            if (delivery.submit(now, current.feet, frame, current.feet.nearViewer(viewers, 12.0))) scene.show(frame)
        } catch (failure: Exception) {
            // A failed extra must not take the cashier or her click target down. Retry on reload/remount.
            try { retire() } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            warn("ORIGIN_SCENE phase=WALL_GUEST_STOPPED scene=blokbank", failure)
        }
    }

    private fun retire() {
        delivery.clear()
        sampled = null
        val previous = model
        model = null
        previous?.close()
    }

    override fun close() {
        guest = null
        retire()
    }
}
