package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val GREETING_TICKS = 46

internal data class DeskGreetingSettings(
    val enabled: Boolean = true,
    val range: Double = 7.0,
    val cooldownTicks: Int = 200,
    val durationTicks: Int = GREETING_TICKS,
    val guide: GuideGreetingSettings = GuideGreetingSettings(),
)

/** One greeting per arrival. A crowd shares the same beat, with no queue of late replies. */
internal class OriginDeskGreeting(
    private val actorScale: Double = 1.0,
    private val guide: OriginGuideGreeting? = null,
) {
    private val seen = mutableSetOf<Player>()
    private var visitor: Player? = null
    private var cooldown = 0
    private var right = false
    private var time = 0
    private var duration = GREETING_TICKS
    private var facing = .0
    val playing get() = visitor != null

    fun stop() { visitor = null }

    fun sample(
        actor: LivingEntity, at: Location, audience: Set<Player>, scan: Boolean, available: Boolean,
        mainFree: Boolean, offFree: Boolean, settings: DeskGreetingSettings,
    ) {
        if (cooldown > 0) cooldown -= OriginArtisan.FRAME
        guide?.advance()
        if (!scan && !playing) return
        if (!settings.enabled) {
            stop()
            seen.clear()
            guide?.close()
            return
        }
        val handFree = if (right) mainFree else offFree
        if (!available || !handFree || visitor?.let { it !in audience } == true) stop()
        if (!scan) return
        if (guide != null) {
            val arrival = guide.scan(actor, at, audience, visitor,
                available && cooldown <= 0 && !playing && (mainFree || offFree), settings.guide)
            if (visitor?.let { !guide.present(it) } == true) stop()
            if (arrival != null) start(at, arrival, mainFree, settings.guide.cooldownTicks, settings.durationTicks)
            return
        }
        val exit = settings.range + 1.5
        seen.removeIf { it !in audience || !it.isOnline || it.isDead || it.gameMode == GameMode.SPECTATOR ||
            it.world !== actor.world || it.location.distanceSquared(at) > exit * exit }
        if (visitor?.let { it !in seen } == true) stop()
        val range2 = settings.range * settings.range
        var nearest = range2
        var arrival: Player? = null
        for (viewer in audience) {
            if (viewer in seen || !viewer.isOnline || viewer.isDead || viewer.gameMode == GameMode.SPECTATOR ||
                viewer.world !== actor.world) continue
            val point = viewer.location
            val distance = point.distanceSquared(at)
            if (distance > range2) continue
            // The counter can face across a doorway. Native yaw belongs to the job, not to the entrance.
            if (!actor.isTrackedBy(viewer) || !viewer.hasLineOfSight(actor)) continue
            seen.add(viewer)
            if (distance <= nearest) {
                arrival = viewer
                nearest = distance
            }
        }
        if (arrival == null || !available || cooldown > 0 || !mainFree && !offFree) return
        start(at, arrival, mainFree, settings.cooldownTicks, settings.durationTicks)
    }

    private fun start(at: Location, arrival: Player, mainFree: Boolean, cooldownTicks: Int, durationTicks: Int) {
        visitor = arrival
        facing = deskHeading(at.jobPoint(), arrival.eyeLocation.jobPoint())
        right = mainFree
        cooldown = cooldownTicks
        duration = durationTicks
        time = 0
    }

    fun next(idle: ScribePose): ScribePose {
        val viewer = visitor ?: return idle
        time += OriginArtisan.FRAME
        if (time >= duration || !viewer.isOnline || viewer.isDead) {
            stop()
            return idle
        }
        val tick = (time * GREETING_TICKS.toDouble() / duration).roundToInt()
        // The pose is solved at normal size, then enlarged about the boots.
        val eyes = viewer.eyeLocation.jobPoint()
        val target = if (actorScale == 1.0) eyes else eyes.scaledAbout(idle.feet, 1.0 / actorScale)
        return deskGreeting(idle, target, right, tick, facing)
    }
}

/** Keep the actual book or compass in its original hand while the other arm is free. */
internal fun deskStance(id: Int, pose: ScribePose, main: Material?): ScribePose {
    if (pose.right == null) return pose
    return when {
        id == Artisan.MILA.id && main == Material.WRITABLE_BOOK ->
            pose.copy(right = ScribeGesture(pose, 0).point(.268, 1.168, .373))
        id == Artisan.ARTHUR.id && main == Material.WRITABLE_BOOK ->
            pose.copy(right = ScribeGesture(pose, 0).point(.174, 1.193, .370))
        id == Artisan.GRIGORY.id && main == Material.COMPASS ->
            pose.copy(right = ScribeGesture(pose, 0).point(.304, 1.125, .429))
        else -> pose
    }
}

private fun deskHeading(feet: JobPoint, eyes: JobPoint) = Math.toDegrees(atan2(feet.x - eyes.x, eyes.z - feet.z))

/** Eyes lead, the elbow swings out, then the wrist traces two diminishing arcs beside the face. */
internal fun deskGreeting(
    idle: ScribePose, eyes: JobPoint, right: Boolean, tick: Int, facing: Double = deskHeading(idle.feet, eyes),
): ScribePose {
    if (tick <= 0 || tick >= GREETING_TICKS) return idle
    return ScribeGesture(idle, tick).run {
        val attention = hold(0, 8, 36, GREETING_TICKS)
        val lift = hold(2, 12, 34, GREETING_TICKS)
        val arc = sin(PI * lift)
        val sweep = -cos((t - 12).coerceIn(0, 24) * PI / 6) * (1 - .30 * ease(21, 36))
        val side = .594 + .174 * sweep
        val height = 1.812 - .061 * sweep - .046 * sweep * sweep
        val rest = if (right) rightRest else leftRest
        val raised = point(if (right) side else -side, height, .220)
        val swing = point(if (right) .235 else -.235, .0, .232) - idle.feet
        val hand = mix(rest, raised, lift).offset(swing.x * arc, .0, swing.z * arc)
        val nod = hold(2, 8, 8, 16)
        val eye = idle.feet.offset(dy = 1.65)
        val target = eyes - eye
        val focus = mix(eye, eyes, 1.0 / sqrt(target.dot(target)).coerceAtLeast(.2))
        // Commit the shoulders to the arrival bearing. Only the gaze follows a visitor crossing the aisle.
        val delta = Math.IEEEremainder(facing - idle.yaw, 360.0)
        val turn = (delta - delta.coerceIn(-12.0, 12.0)) * hold(0, 12, 34, GREETING_TICKS)
        val pose = idle.copy(
            right = if (right) hand else idle.right,
            left = if (right) idle.left else hand,
            lean = .052 * nod - .022 * lift,
        ).turnedBy(turn)
        pose.copy(look = mix(pose.look, focus, attention).offset(dy = -.139 * nod))
    }
}
