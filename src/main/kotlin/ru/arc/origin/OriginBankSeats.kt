package ru.arc.origin

import org.bukkit.Material
import ru.arc.npc.NpcRouteCell
import ru.arc.origin.scene.OriginSceneDefinition
import ru.arc.origin.scene.OriginScenePoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** The navigator uses the clear tile in front. The hips rest on the front half of the slab behind it. */
internal class BankSeat(val visitor: BankVisitor, val exit: OriginScenePoint) {
    private val yaw = exit.yaw.toDouble()
    private val forward = JobPoint(sin(-Math.toRadians(yaw)), .0, cos(Math.toRadians(yaw)))
    private val standing = JobPoint(exit.x, exit.y, exit.z)
    val tread = (standing - forward * .75).copy(y = floor(exit.y) + .5)

    fun frame(cue: BankCue, amount: Double, held: Material? = null, look: JobPoint? = null): ArtisanFrame {
        val gaze = look ?: standing.offset(forward.x * 2.0, 1.34, forward.z * 2.0)
        val pose = ScribePose(standing, yaw, gaze, strideWeight = .0)
        return bankSeatFrame(visitor, tread, yaw, bankFrame(visitor.actorId, pose, cue, held), amount)
    }
}

/** Only the two visitors with a speaking part own a route. Every other seat is stationary. */
internal class OriginBankSeats private constructor(
    val places: Map<BankVisitor, BankSeat>, val ticks: Int,
) {
    val benches = places.values.chunked(2).onEach { (first, second) ->
        val delta = first.tread - second.tread
        require(first.exit.yaw == second.exit.yaw && delta.y == .0 &&
            if (first.exit.yaw % 180f == 0f) abs(delta.x) == 2.0 && delta.z == .0
            else abs(delta.z) == 2.0 && delta.x == .0) {
            "Misaligned Blokbank bench for ${first.visitor} and ${second.visitor}"
        }
    }

    private data class Motion(val start: Int, val rising: Boolean, val from: Double)
    private val moving = mutableMapOf<Int, Motion>()

    fun reset() = moving.clear()

    // On the first view of an empty hall the walk to the window has already happened.
    fun stand(id: Int, now: Int) {
        moving[id] = Motion(now, rising = true, from = .0)
    }

    fun rise(id: Int, now: Int): Boolean {
        if (moving[id]?.rising == true) return false
        moving[id] = Motion(now, rising = true, from = amount(id, now))
        return true
    }

    fun sit(id: Int, now: Int): Boolean {
        if (moving[id]?.rising != true) return false
        moving[id] = Motion(now, rising = false, from = amount(id, now))
        return true
    }

    fun amount(id: Int, now: Int): Double {
        val motion = moving[id] ?: return 1.0
        val progress = ((now - motion.start).toDouble() / ticks).coerceIn(.0, 1.0)
        return motion.from * (1 - progress) + if (motion.rising) .0 else progress
    }

    companion object {
        fun from(scene: OriginSceneDefinition): OriginBankSeats? {
            val marks = scene.anchors.filterKeys { it.startsWith("seat-") }
            if (marks.isEmpty()) return null // Older scene files use standing visitors.
            require(marks.size == BankVisitor.entries.size && scene.cycles.size == marks.size) {
                "Blokbank needs one seat per visitor"
            }
            val profile = scene.routeProfiles.getValue("queue")
            val occupied = mutableSetOf<NpcRouteCell>()
            fun cell(x: Double, z: Double) = NpcRouteCell(floor(x).toInt(), floor(z).toInt())
            val places = BankVisitor.entries.associateWith { visitor ->
                val exit = requireNotNull(marks["seat-" + visitor.cycle]) { "Missing seat for $visitor" }
                val seat = BankSeat(visitor, exit)
                val feet = cell(exit.x, exit.z)
                val tread = cell(seat.tread.x, seat.tread.z)
                require(exit.explicitPose && exit.yaw % 90f == 0f && floor(exit.y).toInt() == profile.floorY &&
                    profile.allows(feet) && !profile.allows(tread) && occupied.add(feet) && occupied.add(tread)) {
                    "Invalid Blokbank seat or obstructed exit for $visitor"
                }
                seat
            }
            return OriginBankSeats(places, scene.benchTicks)
        }
    }
}
