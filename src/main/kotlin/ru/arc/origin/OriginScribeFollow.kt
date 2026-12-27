package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.origin.scene.OriginAmbientScenesModule
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** Sample the real route and hands. A short counter gesture owns neither the NPC nor its workstation. */
internal class OriginScribeFollow(private val id: Int) {
    private var last: JobPoint? = null
    private var yaw = .0
    private var pitch = .0
    private var distance = .0
    private var moving = .0
    private var main: ItemStack? = null
    private var off: ItemStack? = null
    private var carrying = false
    private var stroke = .0
    private var contact = 0
    private var elapsed = 0
    private var dirty = true
    private var wait = Random.nextInt(14, 33)
    private var quiet = 0
    private var gesture: ScribeInterlude? = null
    private var props = emptyList<JobPart>()

    fun reset() {
        last = null
        moving = .0
        contact = 0
        stroke = .0
        gesture = null
        props = emptyList()
        wait = Random.nextInt(8, 15)
        dirty = true
    }

    fun pause() {
        quiet = 60
        gesture = null
        dirty = true
    }

    fun swing(at: Long) {
        pause()
        contact = at.coerceIn(2L, 6L).toInt()
        elapsed = 0
    }

    fun held(pose: ScribePose) = when {
        gesture != null -> props
        carrying -> emptyList()
        else -> scribeEquipment(pose, main, off, stroke)
    }

    private fun equipment(actor: LivingEntity) {
        val hands = actor.equipment
        val first = hands?.itemInMainHand?.takeUnless { it.type.isAir || it.amount <= 0 }
        val second = hands?.itemInOffHand?.takeUnless { it.type.isAir || it.amount <= 0 }
        if (main != first || off != second) {
            main = first
            off = second
            dirty = true
        }
    }

    fun sample(actor: LivingEntity, scan: Boolean, blending: Boolean, audience: Set<Player>): ScribePose? {
        val location = actor.location
        val feet = location.jobPoint()
        val before = last
        val stride = if (before == null) .0 else hypot(feet.x - before.x, feet.z - before.z)
        val speed = if (stride in .002..1.5) (stride / .26).coerceAtMost(1.0) else .0
        val saddle = id == 369 && OriginAmbientScenesModule.follows(id, "saddle-seat")
        val tongs = id == 349 && OriginAmbientScenesModule.follows(id, "tongs-hinge")
        val carry = saddle || tongs
        if (scan || dirty || before == null || carry != carrying) equipment(actor)
        val displaced = before == null || !feet.near(before, .001)
        val turned = abs(Math.IEEEremainder(location.yaw - yaw, 360.0)) > .5 || abs(location.pitch - pitch) > .5
        val changed = dirty || displaced || turned || blending || moving != speed || carrying != carry || contact != 0
        carrying = carry
        if (stride in .002..1.5) distance += stride
        moving = speed
        if (contact != 0) {
            elapsed += OriginArtisan.FRAME
            stroke = (elapsed / (2.0 * contact)).coerceAtMost(1.0)
            if (stroke == 1.0) {
                stroke = .0
                contact = 0
            }
        }
        val interrupted = gesture != null && (displaced || carrying || contact != 0 || !free())
        if (interrupted) pause()
        if (gesture == null && wait > 0) wait -= OriginArtisan.FRAME
        if (quiet > 0) quiet -= OriginArtisan.FRAME
        val ready = quiet <= 0 && wait <= 0 && gesture == null && !carry && !blending && !displaced && contact == 0 &&
            id != Artisan.DORAN.id && id != Artisan.EDGAR.id
        val start = if (ready) {
            wait = 8
            OriginSpawnModule.scribes?.takeIf {
                free() && audience.any { !it.isDead && it.gameMode != GameMode.SPECTATOR && it.location.jobPoint().near(feet, 15.0) }
            }
        } else null
        if (!changed && gesture == null && !interrupted && start == null) return null
        dirty = false
        last = feet
        yaw = location.yaw.toDouble()
        pitch = location.pitch.toDouble()
        fun walking(): ScribePose {
            val view = location.direction
            return scribeWalkingPose(feet, yaw, JobPoint(view.x, view.y, view.z), distance, moving,
                main?.type, off?.type, stroke, saddle, tongs)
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
