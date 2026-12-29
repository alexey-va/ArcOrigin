package ru.arc.origin

import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** Advances with the two-tick Santa rig. Wind up after the flinch, then let the released ball fly freely. */
internal class OriginSantaReturn(
    private val world: World, private val actor: OriginPlazaProp, displays: PaperPacketDisplays,
    private val launch: (Player, JobPoint) -> Unit,
) : AutoCloseable {
    private val mitten = OriginJobScene(displays, world, 2, displayRange = PILLORY_VIEW_RANGE)
    private val line = ArrayDeque<Player>()
    private var age = -6
    private var look = OriginSantaPose.REST

    fun challenge(player: Player) {
        // Keep the current throw intact. A crowd cannot queue minutes of stale replies.
        if (line.size < 3 && line.drop(1).none { it === player }) line.addLast(player)
    }

    private fun finish() {
        mitten.close()
        line.removeFirst()
        age = -6
    }

    fun frame(base: OriginSantaPose): OriginSantaPose {
        val player = line.firstOrNull() ?: return base
        val eye = player.eyeLocation
        if (!player.canPlaySnow(world) || !eye.jobPoint().near(JobPoint(actor.x, actor.y, actor.z), 22.0) ||
            originBusyElsewhere(player.uniqueId)) {
            finish()
            return base
        }
        val tick = age
        age += 2
        if (tick < 0) return base
        if (tick >= OriginSantaPose.THROW_TICKS) {
            finish()
            return base
        }
        if (tick <= OriginSantaPose.RELEASE_TICK) look = OriginSantaPose.look(actor, eye.jobPoint()) ?: OriginSantaPose.REST
        val pose = base.throwing(tick, look)
        if (tick in 4..OriginSantaPose.RELEASE_TICK) {
            val center = pose.snowballCenter(actor)
            if (tick == OriginSantaPose.RELEASE_TICK) {
                mitten.close()
                launch(player, center)
            } else {
                mitten.show(OriginSnowEffect.ball().map { part ->
                    part.copy(at = center.offset(part.at.x, part.at.y, part.at.z))
                })
            }
        }
        return pose
    }

    fun leave(id: UUID) {
        if (line.firstOrNull()?.uniqueId == id) finish()
        line.removeAll { it.uniqueId == id }
    }

    override fun close() {
        mitten.close()
        line.clear()
        age = -6
    }
}
