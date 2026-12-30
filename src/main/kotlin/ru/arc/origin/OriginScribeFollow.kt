package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.origin.scene.OriginAmbientScenesModule
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** Rotate through the short arc across the north seam. Let walking feet catch up in a few frames. */
internal fun bankHeading(previous: Double, target: Double): Double =
    previous + Math.IEEEremainder(target - previous, 360.0).coerceIn(-16.0, 16.0)

/** Sample the real route and hands. A short counter gesture owns neither the NPC nor its workstation. */
internal class OriginScribeFollow(private val id: Int, visibleTo: (Player) -> Boolean = { true }) {
    private val bank = Artisan.byId(id)?.bankActor == true
    // Bank actors now sample each server tick. A full walking stride still travels .13 blocks per tick.
    private val sampleTicks = if (bank) 1 else OriginArtisan.FRAME
    private var performing = false
    private var waitingCue: BankCue? = null
    private var sitting = .0
    val bankVisitor get() = waitingCue?.cycle
    private var last: JobPoint? = null
    private var yaw = .0
    private var pitch = .0
    private var distance = .0
    private var moving = .0
    private var main: ItemStack? = null
    private var off: ItemStack? = null
    private var carrying = false
    private var stroke = .0
    private var strikeAt: JobPoint? = null
    private var contact = 0
    private var elapsed = 0
    private var dirty = true
    private var wait = Random.nextInt(14, 33)
    private var quiet = 0
    val guide = if (id == Artisan.GUIDE.id) OriginGuideGreeting(visibleTo) else null
    private val greeting = if (Artisan.byId(id)?.greetsVisitors == true) OriginDeskGreeting(scribeScale(id), guide) else null
    val waving get() = greeting?.playing == true
    private val hasInterludes = !bank && id != Artisan.DORAN.id && id != Artisan.EDGAR.id && id !in OriginScribeCast.greetingOnly
    private var gesture: ScribeInterlude? = null
    private var props = emptyList<JobPart>()

    fun reset() {
        performing = false
        last = null
        moving = .0
        contact = 0
        stroke = .0
        strikeAt = null
        greeting?.stop()
        gesture = null
        props = emptyList()
        wait = Random.nextInt(8, 15)
        dirty = true
    }

    fun pause() {
        contact = 0
        stroke = .0
        strikeAt = null
        quiet = 60
        greeting?.stop()
        gesture = null
        dirty = true
    }

    fun swing(at: Long, target: JobPoint? = null) {
        pause()
        contact = at.coerceIn(2L, if (target == null) 6L else 12L).toInt()
        strikeAt = target
        elapsed = 0
    }

    fun held(pose: ScribePose) = when {
        bank || gesture != null -> props
        carrying -> emptyList()
        else -> scribeEquipment(pose, main, off, stroke, id)
    }

    private fun equipment(actor: LivingEntity) {
        val hands = actor.equipment
        // Doran's Citizens hammer is a PAPER model authored for the native hand.
        // On this body it would use the raised serving-dish transform. Draw tools only in their work poses.
        val first = hands?.itemInMainHand?.takeUnless {
            it.type.isAir || it.amount <= 0 || (id == Artisan.DORAN.id && it.type == Material.PAPER)
        }
        val second = hands?.itemInOffHand?.takeUnless { it.type.isAir || it.amount <= 0 }
        if (main != first || off != second) {
            main = first
            off = second
            dirty = true
        }
    }

    fun sample(actor: LivingEntity, scan: Boolean, blending: Boolean, audience: Set<Player>,
               greetings: DeskGreetingSettings = DeskGreetingSettings()): ScribePose? {
        val location = actor.location
        val feet = location.jobPoint()
        val before = last
        val stride = if (before == null) .0 else hypot(feet.x - before.x, feet.z - before.z)
        val speed = if (stride in .002..1.5) (stride / (.13 * sampleTicks)).coerceAtMost(1.0) else .0
        val saddle = id == 369 && OriginAmbientScenesModule.follows(id, "saddle-seat")
        val tongs = id == 349 && OriginAmbientScenesModule.follows(id, "tongs-hinge")
        val carry = saddle || tongs
        val cue = if (bank) OriginAmbientScenesModule.bankCue(id) else null
        val waiting = if (bank) OriginAmbientScenesModule.waitingCue(id) else null
        val seats = waiting?.stage?.seats
        val amount = seats?.amount(id, Bukkit.getCurrentTick()) ?: .0
        val refresh = cue != null || performing || waiting !== waitingCue || amount != sitting
        sitting = amount
        waitingCue = waiting
        performing = cue != null
        if (refresh || scan || dirty || before == null || carry != carrying) equipment(actor)
        val displaced = before == null || !feet.near(before, .001)
        // The hall is east of this counter. Citizens can keep the last yaw of a conversation or a pour.
        // Only a stationary display uses this mark. Walking and borrowed work poses keep their own heading.
        val faceHall = id == Artisan.MATEO.id && speed == .0 && contact == 0 &&
            OriginDiningLayout.lifeConfig.bars.any { it.atMateoCounter(feet) }
        val heading = when {
            faceHall -> -90.0
            bank && before != null && stride < 1.5 -> bankHeading(yaw, location.yaw.toDouble())
            else -> location.yaw.toDouble()
        }
        val tilt = if (faceHall) .0 else location.pitch.toDouble()
        val turned = abs(Math.IEEEremainder(heading - yaw, 360.0)) > .5 || abs(tilt - pitch) > .5
        val changed = refresh || dirty || displaced || turned || blending || moving != speed || carrying != carry || contact != 0
        carrying = carry
        if (stride in .002..1.5) distance += stride
        moving = speed
        if (contact != 0) {
            elapsed += sampleTicks
            // A three-tick smithing beat falls between two samples. Keep one actual impact frame.
            val smith = strikeAt != null && main?.type == Material.MACE
            val beat = if (smith)
                Math.ceilDiv(contact, OriginArtisan.FRAME) * OriginArtisan.FRAME else contact
            stroke = if (smith && beat >= 4) {
                // Place the crest on a sampled frame. Leave six ticks for recoil even on a long stroke.
                val crest = beat / 4 * 2
                when {
                    elapsed <= crest -> .25 * elapsed / crest
                    elapsed <= beat -> .25 + .25 * (elapsed - crest) / (beat - crest)
                    else -> (.5 + .5 * (elapsed - beat) / minOf(beat, 6)).coerceAtMost(1.0)
                }
            } else (elapsed / (2.0 * beat)).coerceAtMost(1.0)
            if (stroke == 1.0) {
                stroke = .0
                contact = 0
                strikeAt = null
            }
        }
        val interrupted = gesture != null && (displaced || carrying || contact != 0 || !free())
        if (interrupted) pause()
        if (gesture == null && wait > 0) wait -= sampleTicks
        if (quiet > 0) quiet -= sampleTicks
        val idle = quiet <= 0 && gesture == null && !carry && !blending && !displaced && contact == 0
        val wasWaving = waving
        greeting?.sample(actor, location, audience, scan && gesture == null,
            idle && (scan || wasWaving) && free(), main == null, off == null, greetings)
        if (wasWaving && !waving) wait = 60
        val ready = hasInterludes && idle && !waving && wait <= 0
        val start = if (ready) {
            wait = 8
            OriginSpawnModule.scribes?.takeIf {
                free() && audience.any { !it.isDead && it.gameMode != GameMode.SPECTATOR && it.location.jobPoint().near(feet, 15.0) }
            }
        } else null
        if (!changed && gesture == null && !interrupted && start == null && !waving && !wasWaving) return null
        dirty = false
        last = feet
        yaw = heading
        pitch = tilt
        fun walking(): ScribePose {
            val view = if (faceHall) JobPoint(1.0, .0, .0) else location.direction.let { JobPoint(it.x, it.y, it.z) }
            val pose = scribeWalkingPose(feet, yaw, view, distance, moving,
                main?.type, off?.type, stroke, saddle, tongs, strikeAt)
            return if (greeting != null && moving == .0 && contact == 0) deskStance(id, pose, main?.type) else pose
        }
        if (bank) {
            val frame = if (sitting > .0 && seats != null) {
                val seat = seats.places.getValue(requireNotNull(BankVisitor.byCycle(waiting.cycle)))
                // Keep the seat's own prop and heading while the previous pair finishes their dialogue.
                val glance = if (cue?.cycle == "passbook" && (waiting.cycle == "passbook" || waiting.cycle == "ticket"))
                    walking().look else null
                seat.frame(waiting, sitting, main?.type, glance)
            } else bankFrame(id, walking(), cue ?: waitingCue, main?.type)
            props = frame.parts
            return frame.pose
        }
        if (greeting?.playing == true) {
            val pose = greeting.next(walking())
            if (!greeting.playing) wait = 60
            return pose
        }
        if (start != null) gesture = ScribeInterlude(id, start.draw(id), walking())
        val action = gesture ?: return walking()
        val frame = action.next()
        props = frame.parts
        if (action.done) {
            gesture = null
            wait = Random.nextInt(68, 141)
            return walking()
        }
        return frame.pose
    }

    private fun free() = when (id) {
        393 -> OriginGuildModule.freeForGesture()
        399 -> OriginCharmsModule.available()
        402 -> OriginCharmsModule.freeForGesture()
        369 -> !OriginAmbientScenesModule.busy(id)
        in OriginScribeCast.greetingOnly -> !OriginAmbientScenesModule.busy(id)
        405, 411, 439 -> !OriginAmbientScenesModule.busy(id) && OriginDiningModule.freeForGesture(id)
        else -> false
    }
}

internal class ScribeInterlude(private val id: Int, private val variant: Int, private val idle: ScribePose) {
    private var tick = 0
    val done get() = tick >= GESTURE_TICKS
    fun next(): ArtisanFrame {
        tick += OriginArtisan.FRAME
        return scribeGesture(id, variant, idle, tick)
    }
}
