package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays

/** The cashier and moving actors are always immediate. Only whole seated figures wait. */
internal fun bankSeatDelay(distanceSquared: Double) = when {
    distanceSquared <= 8.0 * 8.0 -> 0
    distanceSquared <= 16.0 * 16.0 -> 2
    else -> 4
}

/** The two speakers have articulated, clickable bodies. Share their audience and reuse the other seated figures. */
internal class OriginBankBenchDisplay(
    private val id: Int, private val renderer: PaperPacketDisplays, private val world: World, private val frameTicks: Int,
    private val visible: (Player) -> Boolean,
) : AutoCloseable {
    private val arrivals = mutableMapOf<Player, Int>()
    private val groups = mutableMapOf<JobPoint, PacketDisplayAudienceGroup>()
    private val figures = mutableMapOf<BankVisitor, OriginJobScene>()
    private val backs = mutableListOf<OriginJobScene>()
    private var stage: BankStage? = null
    private var speaker: String? = null
    val displayCount get() = figures.values.sumOf { it.parts.size } + backs.sumOf { it.parts.size }

    fun enter(viewer: Player) { arrivals[viewer] = Bukkit.getCurrentTick() }
    fun leave(viewer: Player) { arrivals.remove(viewer) }

    // One gate per fixed seat, including its item and head. Seat changes do not reset the clock.
    private fun at(centre: JobPoint) = groups.getOrPut(centre) {
        renderer.createAudienceGroup { player ->
            if (!visible(player)) return@createAudienceGroup false
            val arrival = arrivals[player] ?: return@createAudienceGroup false
            val age = Bukkit.getCurrentTick() - arrival
            if (age !in 0..3) return@createAudienceGroup true
            val dx = player.x - centre.x
            val dz = player.z - centre.z
            age >= bankSeatDelay(dx * dx + dz * dz)
        }
    }

    fun show(current: BankStage?, active: String?, skin: (() -> ItemStack)?) {
        if (stage === current && speaker == active) return
        try {
            if (stage !== current) retire()
            stage = current
            speaker = active
            val seats = current?.seats ?: return
            if (id == Artisan.ZINAIDA.id && backs.isEmpty()) {
                for ((first, second) in seats.benches) {
                    val parts = bankBenchParts(first.tread, second.tread, first.exit.yaw.toDouble())
                    val back = OriginJobScene(renderer, world, frameTicks, displayRange = 32f / 64f,
                        audienceAt = { at(first.tread) })
                    backs.add(back)
                    back.show(OriginBankModels.bench(parts))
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
                    audienceAt = { at(seat.tread) })
                figures[visitor] = scene
                scene.show(OriginBankModels.seated(visitor, frame, skin))
            }
        } catch (failure: Exception) {
            warn("ORIGIN_SCENE phase=BENCH_DISPLAY_FAILED scene=blokbank actor={}", id, failure)
        }
    }

    override fun close() {
        arrivals.clear()
        retire()
    }

    private fun retire() {
        stage = null
        speaker = null
        figures.values.forEach { it.close() }
        figures.clear()
        backs.forEach { it.close() }
        backs.clear()
        groups.values.forEach { it.close() }
        groups.clear()
    }
}
