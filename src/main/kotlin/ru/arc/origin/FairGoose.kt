package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** The relic lends exactly one head. A prisoner taking the stage can recall it from any state. */
internal class FairGoose(fair: FairPlay, at: Location, private val relic: PilloryRelicScene) : FairAct(fair, at) {
    private sealed interface Head
    private class Beak(var pending: Int = 0) : Head
    private class Ground(val center: Location) : Head
    private class Held(val id: UUID) : Head
    // Keep the actual sessions for the short flight. A reconnect must not inherit a pass.
    private class Flight(val arc: FairGooseToss, val sender: Player? = null, val receiver: Player? = null,
                         val home: Boolean = false) : Head {
        var age = 0
    }

    private val socket = PilloryRelic.pivot(at)
    private val returns = listOf(FairTarget("return", socket, .38, .36, .38))
    private val inHand = PilloryRelic.detached(Location(null, .0, .0, .0))
    private var head: Head? = null
    private var time = 0
    private var phase = 270
    private var nextTheft = 0
    private var expires = 0
    private var splat = -100
    private var pose = FairGoosePose(at, phase)
    private val body = moving(1.6) { pose.feet.clone().add(.0, .75, .0) }
    private val face = moving(1.6) {
        when (val state = head) {
            is Beak -> pose.feet.clone().add(.0, .75, .0)
            is Ground -> state.center
            else -> null // A pass has its own trajectory and must never be gated by the goose.
        }
    }
    private val bird = scene(2) { body }
    val snowParts get() = bird.parts
    private val skull = scene(2) { face }
    private var previous = emptyList<JobPart>()
    val headAway get() = relic.headAway

    override fun tick(t: Int, viewers: List<Player>) {
        time = t
        if (viewers.isEmpty()) {
            relic.returnHead()
            if (bird.parts.isNotEmpty()) bird.close()
            return
        }
        when (val state = head) {
            is Flight -> advance(state, viewers)
            is Held -> if (t >= expires) leave(state.id)
            is Ground -> if (t >= expires) relic.returnHead()
            is Beak -> if (t < state.pending) return
            null -> Unit
        }
        // Waddle at half speed on patrol. During a theft send every second chase pose with interpolation.
        if (t % 2 != 0 && bird.parts.isNotEmpty()) return
        if (t - splat > 8) phase += if (head is Beak) 2 else 1
        if (phase >= FairGoosePose.LAP) {
            phase = 0
            if (head is Beak) relic.returnHead()
            else if (head == null && t >= nextTheft && relic.borrowHead(::recall)) {
                head = Beak()
                nextTheft = t + (48..63).random() * 20
            }
        }
        pose = FairGoosePose(at, phase, t - splat)
        val chase = head as? Beak
        if (chase != null) previous = if (phase == 0) emptyList() else bird.parts + skull.parts
        bird.show(pose.frame())
        if (chase != null) {
            skull.show(pose.skull())
            if (phase == 0) {
                fun voice() = pose.grip.clone().add(.0, .65, .0)
                fair.say(voice(), "ДА КУДА Ж ТЫ МЕНЯ\nТАЩИШЬ, ТВАРЬ", skeleton = true) {
                    if (head === chase) voice() else null
                }
            }
        }
    }

    fun tomatoHit(eye: JobPoint, ray: JobPoint, reach: Double): Double? {
        val chase = head as? Beak ?: return null
        if (time < chase.pending) return null
        return fairGooseHit(bird.parts + skull.parts, previous, eye, ray, reach)
    }

    /** Briefly hold the pose under the crosshair. Only the projectile's contact releases the skull. */
    fun onTomato(): () -> Unit {
        val chase = head as? Beak ?: return {}
        val until = time + 16
        chase.pending = until
        return {
            if (head === chase && time < until && chase.pending == until) {
                splat = time
                val from = pose.grip
                head = Flight(FairGooseToss(from, pose.landing(at), 8, .13))
                previous = emptyList()
                world.playSound(from, Sound.ENTITY_CHICKEN_HURT, .52f, .66f)
            }
        }
    }

    override fun targets(player: Player) = when (val state = head) {
        is Ground -> listOf(FairTarget("skull", state.center, .40, .37, .40))
        is Held -> if (state.id == player.uniqueId) returns else emptyList()
        else -> emptyList()
    }

    override fun owns(id: UUID) = (head as? Held)?.id == id

    override fun click(player: Player, key: String) {
        if (key == "skull") {
            if (head is Ground && fair.free(player)) take(player)
            return
        }
        if (!owns(player.uniqueId)) return
        val eye = player.eyeLocation
        val aim = fairAim(player, 8.0)
        val ray = eye.direction
        val reach = eye.distance(aim)
        val hit = PilloryRelic.hit(at, eye.jobPoint(), JobPoint(ray.x, ray.y, ray.z), reach)
        val friend = fairVictim(player, world.getNearbyPlayers(eye, 8.0).filter(::canCatch), hit ?: reach, .21)
        val home = friend == null && (key == "return" || hit != null)
        val from = palm(player)
        val to = when {
            friend != null -> palm(friend)
            home -> socket
            else -> ground(aim.subtract(ray.multiply(minOf(.38, reach)))) ?: return leave(player.uniqueId)
        }
        fair.drop(player.uniqueId)
        val ticks = (from.distance(to) * 1.65).roundToInt().coerceIn(6, 14)
        val flight = Flight(FairGooseToss(from, to, ticks, .40 + ticks * .034), player, friend, home)
        head = flight
        skull.show(flight.arc.frame(0))
        world.playSound(from, Sound.ENTITY_SNOWBALL_THROW, .46f, .72f)
    }

    // Match the third-person grip, including when a player looks over their shoulder.
    private fun palm(player: Player) = originPilloryRelease(player).apply { yaw = player.bodyYaw - 180f }

    private fun canCatch(player: Player) = !player.isSneaking && player.location.distanceSquared(at) <= 22 * 22 &&
        !OriginPortalsModule.snowInput(player.uniqueId) && !fair.blocksInput(player.uniqueId) && fair.free(player)

    private fun take(player: Player) {
        head = Held(player.uniqueId)
        expires = time + 20 * 15
        skull.close()
        try {
            fair.carry(player, inHand)
        } catch (failure: Exception) {
            leave(player.uniqueId)
            throw failure
        }
        world.playSound(player.location, Sound.ENTITY_ITEM_PICKUP, .44f, .75f)
    }

    private fun ground(point: Location): Location? {
        if (point.distanceSquared(at) > 21 * 21 || !point.isChunkLoaded) return null
        return world.rayTraceBlocks(point.clone().add(.0, .38, .0), Vector(.0, -1.0, .0), 11.0,
            FluidCollisionMode.NEVER, true)?.hitPosition?.toLocation(world)?.add(.0, PilloryRelic.REST_Y, .0)
    }

    private fun advance(flight: Flight, viewers: List<Player>) {
        val sender = flight.sender
        if (sender != null) {
            if (viewers.none { it === sender } || !fair.free(sender)) return relic.returnHead()
            // The eye ray can see over a low wall while the actual path from the palm crosses it.
            val start = flight.arc.center(flight.age)
            val delta = flight.arc.center(flight.age + 1).subtract(start).toVector()
            if (delta.lengthSquared() > 1e-8 &&
                world.rayTraceBlocks(start, delta, delta.length(), FluidCollisionMode.NEVER, true) != null) {
                return land(ground(start))
            }
        }
        if (++flight.age < flight.arc.ticks) return skull.show(flight.arc.frame(flight.age))
        val to = flight.arc.to
        if (flight.home) {
            world.playSound(socket, Sound.ENTITY_SKELETON_STEP, .7f, .82f)
            return relic.returnHead()
        }
        val friend = flight.receiver
        val landing = if (friend == null) to else {
            if (viewers.any { it === friend } && canCatch(friend) && sender?.canSee(friend) == true &&
                palm(friend).distanceSquared(to) < 1.45 * 1.45) return take(friend)
            ground(to)
        }
        land(landing)
    }

    private fun land(landing: Location?) {
        if (landing == null) return relic.returnHead()
        head = Ground(landing)
        expires = time + 20 * 18
        skull.show(PilloryRelic.detached(landing, glow = OriginJobFocus.NEXT))
        world.playSound(landing, Sound.BLOCK_BONE_BLOCK_FALL, .68f, .86f)
    }

    private fun recall() {
        val holder = head as? Held
        head = null
        previous = emptyList()
        if (holder != null) fair.drop(holder.id)
        skull.close()
    }

    override fun leave(id: UUID) {
        if (owns(id)) relic.returnHead()
    }

    override fun close() {
        try {
            relic.returnHead()
        } finally {
            super.close()
        }
    }
}

internal class FairGooseToss(private val from: Location, val to: Location, val ticks: Int, private val lift: Double) {
    fun center(age: Int): Location {
        val f = age.coerceIn(0, ticks).toDouble() / ticks
        return from.clone().add((to.x - from.x) * f, (to.y - from.y) * f + 4 * lift * f * (1 - f),
            (to.z - from.z) * f).apply { yaw += Location.normalizeYaw(to.yaw - from.yaw) * f.toFloat() }
    }

    fun frame(age: Int) = PilloryRelic.detached(center(age), PilloryRelic.PITCH + .48 * sin(PI * age / ticks))
}
