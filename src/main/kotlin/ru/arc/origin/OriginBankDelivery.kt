package ru.arc.origin

import org.bukkit.entity.Player

/**
 * The native citizen, click volume, speech and snow contacts always use the authored pose.
 * Only the decorative rig may hold an intermediate frame. The closest viewer wins so a
 * second viewer can never halve the frame rate at the window.
 */
internal class OriginBankDelivery(private val frameTicks: Int) {
    val pose = JobLocalPose(frameTicks)
    private var last: Int? = null
    private var previous = emptyList<JobPart>()
    private var pending: List<JobPart>? = null
    private var pendingFeet: JobPoint? = null

    fun submit(now: Int, feet: JobPoint, frame: List<JobPart>, near: Boolean): Boolean {
        val period = if (near) frameTicks else frameTicks * 2
        val elapsed = last?.let { now - it }
        // Never delay appearance, equipment changes, a hand-off, or a switch to full detail.
        if (elapsed != null && elapsed in 0 until period && !near &&
            previous.size == frame.size && frame.indices.all { i ->
                val a = previous[i]
                val b = frame[i]
                a.key == b.key && a.material == b.material && a.item == b.item && a.block == b.block
            }) {
            pending = frame
            pendingFeet = feet
            return false
        }
        pending = null
        pendingFeet = null
        previous = frame
        last = now
        pose.update(feet, period)
        return true
    }

    /** The motion source goes quiet at rest. The last sample must still reach the client. */
    fun settle(now: Int): List<JobPart>? {
        val frame = pending ?: return null
        return frame.takeIf { submit(now, checkNotNull(pendingFeet), it, near = true) }
    }

    fun clear() {
        last = null
        previous = emptyList()
        pending = null
        pendingFeet = null
        pose.clear()
    }
}

internal fun JobPoint.nearViewer(viewers: Collection<Player>, distance: Double): Boolean = viewers.any {
    val dx = it.x - x
    val dz = it.z - z
    dx * dx + dz * dz <= distance * distance
}

/** The cashier and moving actors are always immediate. Only whole seated figures wait. */
internal fun bankSeatDelay(distanceSquared: Double) = when {
    distanceSquared <= 8.0 * 8.0 -> 0
    distanceSquared <= 16.0 * 16.0 -> 2
    else -> 4
}
