package ru.arc.origin

import org.bukkit.World
import org.bukkit.inventory.ItemStack
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays

/** The two speakers have articulated, clickable bodies. Share their audience and reuse the other seated figures. */
internal class OriginBankBenchDisplay(
    private val id: Int, private val renderer: PaperPacketDisplays, private val world: World, private val frameTicks: Int,
    private val audience: () -> PacketDisplayAudienceGroup,
) : AutoCloseable {
    private val figures = mutableMapOf<BankVisitor, OriginJobScene>()
    private val backs = mutableListOf<OriginJobScene>()
    private var stage: BankStage? = null
    private var speaker: String? = null
    val displayCount get() = figures.values.sumOf { it.parts.size } + backs.sumOf { it.parts.size }

    fun show(current: BankStage?, active: String?, skin: (() -> ItemStack)?) {
        if (stage === current && speaker == active) return
        try {
            if (stage !== current) close()
            stage = current
            speaker = active
            val seats = current?.seats ?: return
            if (id == Artisan.ZINAIDA.id && backs.isEmpty()) {
                for ((first, second) in seats.benches) {
                    val parts = bankBenchParts(first.tread, second.tread, first.exit.yaw.toDouble())
                    val back = OriginJobScene(renderer, world, frameTicks, displayRange = 32f / 64f,
                        blockBounds = JobBlockBounds(parts.first().at.offset(dy = -.35), 1.65), audienceAt = { audience() })
                    backs.add(back)
                    back.show(parts)
                }
            }
            for ((visitor, seat) in seats.places) {
                if (visitor.actorId != id) continue
                if (visitor.cycle == active) {
                    figures.remove(visitor)?.close()
                    continue
                }
                if (visitor in figures) continue
                val frame = seat.frame(BankCue(visitor.cycle, "idle", 0, current), 1.0)
                val scene = OriginJobScene(renderer, world, frameTicks, displayRange = 32f / 64f,
                    blockBounds = JobBlockBounds(frame.pose.feet, 1.15), audienceAt = { audience() })
                figures[visitor] = scene
                scene.show(scribeActorFrame(id, frame.pose, skin, bankVisitor = visitor.cycle) + frame.parts)
            }
        } catch (failure: Exception) {
            warn("ORIGIN_SCENE phase=BENCH_DISPLAY_FAILED scene=blokbank actor={}", id, failure)
        }
    }

    override fun close() {
        stage = null
        speaker = null
        figures.values.forEach { it.close() }
        figures.clear()
        backs.forEach { it.close() }
        backs.clear()
    }
}
