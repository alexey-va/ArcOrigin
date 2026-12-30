package ru.arc.origin

import org.bukkit.World
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays

/** Nina owns the viewers and the lifetime. All blocks share one base and move by local transforms only. */
internal class OriginBankWallDisplay(
    private val renderer: PaperPacketDisplays, private val world: World, private val frameTicks: Int,
    private val audience: () -> PacketDisplayAudienceGroup,
) : AutoCloseable {
    private var sampled: List<JobPart>? = null
    private var guest: OriginBankWallGuest? = null
    private var model: OriginJobScene? = null
    val displayCount get() = model?.parts?.size ?: 0

    fun show(current: OriginBankWallGuest?, now: Int) {
        try {
            if (guest !== current) {
                guest = current
                retire()
                if (current == null) return
                model = OriginJobScene(renderer, world, frameTicks, displayRange = 32f / 64f,
                    fixedBase = current.feet.offset(dy = .95), audienceAt = { audience() })
            }
            val scene = model ?: return
            val parts = current?.sample(now) ?: return
            if (parts === sampled) return
            sampled = parts
            scene.show(OriginBankModels.wall(parts))
        } catch (failure: Exception) {
            // A failed extra must not take the cashier or her click target down. Retry on reload/remount.
            try { retire() } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            warn("ORIGIN_SCENE phase=WALL_GUEST_STOPPED scene=blokbank", failure)
        }
    }

    private fun retire() {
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
