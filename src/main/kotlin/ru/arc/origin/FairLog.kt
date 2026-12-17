package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal class FairLog(fair: FairPlay, at: Location) : FairAct(fair, at) {
    private class Seat(val player: Player, val exit: Location, val rider: FairLogRider) {
        var position = rider.feet(rider.joined)
    }

    private class Throw(
        val owner: UUID, val start: Int, val motion: OriginPilloryMotion, val end: Location, val victim: Seat?,
    )

    private val model = FairLogModel
    private val sides = listOf(-1, 1)
    private val places = sides.associateWith { s -> target("fish$s", s * model.PICK_X, 1.66, .0, model.PICK_HALF, .44, .327) }
    private val crate = listOf(target("tomato", .0, model.CRATE_Y + .35, model.CRATE_Z, .637, .393, .51))
    private val idle = sides.flatMap { model.fish(at, it) }
    private val arena = scenery(local(.0, 1.1, .0), 3.7)
    private val fish = scene { arena }
    private val pile = scene(0) { arena }
    private val fruit = scene()
    private val held = mutableMapOf<UUID, Int>()
    private val seats = mutableMapOf<Int, Seat>()
    private val throws = mutableListOf<Throw>()
    private var now = 0
    private var start = 0
    private var finish = 0
    private var animateThrough = 0
    private val playing get() = seats.size == 2 && now >= start && finish == 0

    init {
        scene(0) { arena }.show(model.arena(at))
        pile.show(model.pile(at, playing = false))
        fish.show(idle)
    }

    private fun target(key: String, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double): FairTarget {
        val yaw = Math.toRadians(at.yaw.toDouble())
        val c = abs(cos(yaw))
        val s = abs(sin(yaw))
        return FairTarget(key, local(x, y, z), w * c + d * s, h, d * c + w * s)
    }

    private fun seat(id: UUID) = seats.values.firstOrNull { it.player.uniqueId == id }

    private fun chair(rider: FairLogRider, p: JobPoint) = local(p.x, p.y, p.z).apply {
        yaw += rider.side * 90f
        pitch = 0f
    }

    override fun owns(id: UUID) = seat(id) != null || id in held

    override fun targets(player: Player): List<FairTarget> {
        val id = player.uniqueId
        val own = seat(id)
        if (own != null || id in held) {
            if (!playing || own?.rider?.ready(now) == false) return emptyList()
            return seats.values.filter { it !== own && player.canSee(it.player) }.map {
                FairTarget("slap", it.player.eyeLocation.subtract(.0, .22, .0), .43, .49, .43)
            }
        }
        if (!fair.free(player)) return emptyList()
        if (playing && held.size + throws.size < 6 && throws.none { it.owner == id }) return crate
        return sides.filter { it !in seats }.map(places::getValue)
    }

    override fun click(player: Player, key: String) {
        val id = player.uniqueId
        val own = seat(id)
        if (own != null) {
            if (!playing || !own.rider.ready(now)) return
            val opponent = seats.getValue(-own.rider.side)
            own.rider.strike(now, fairVictim(player, listOf(opponent.player), 3.0, .18) != null)
            animateThrough = now + FairLogRider.RECOVERY
            return
        }
        if (held.remove(id) != null) {
            fair.drop(id)
            if (playing) toss(player)
            return
        }
        if (targets(player).none { it.key == key }) return
        if (key == "tomato") {
            held[id] = now + 240
            fair.carry(player, originPilloryItem(PilloryThrow.TOMATO))
            player.playSound(player.location, Sound.ENTITY_ITEM_PICKUP, .44f, 1.18f)
            return
        }
        val side = sides.first { places.getValue(it).key == key }
        val next = Seat(player, player.location, FairLogRider(side, now))
        val place = chair(next.rider, next.position)
        if (!fair.ride(player, place)) return
        seats[side] = next
        start = now + 15
        animateThrough = start
        world.playSound(place, Sound.ENTITY_COD_FLOP, .49f, .84f)
        showFish()
    }

    private fun toss(player: Player) {
        val from = originPilloryRelease(player)
        val hit = fairVictim(player, seats.values.map { it.player }, 9.0)
        val end = hit?.eyeLocation?.subtract(.0, .176, .0) ?: fairAim(player, 9.0)
        if (hit != null) {
            val direction = from.toVector().subtract(end.toVector())
            if (direction.lengthSquared() > .09) end.add(direction.normalize().multiply(.242))
        }
        val motion = OriginPilloryMotion(PilloryThrow.TOMATO, from.jobPoint(), end.jobPoint())
        throws += Throw(player.uniqueId, now, motion, end, hit?.let { seat(it.uniqueId) })
        world.playSound(from, Sound.ENTITY_SNOWBALL_THROW, .43f, 1.21f)
        showThrows()
    }

    private fun showThrows() = fruit.show(buildList {
        for (f in throws) for (p in f.motion.frame(now - f.start)) add(p.copy(key = "${f.owner}-${p.key}"))
    })

    private fun tomatoes(viewers: List<Player>) {
        held.entries.removeIf { (id, expiry) ->
            val drop = now >= expiry || viewers.none { it.uniqueId == id && it.location.distanceSquared(at) <= 100 }
            if (drop) fair.drop(id)
            drop
        }
        if (throws.isEmpty()) return
        throws.removeIf { f ->
            val age = now - f.start
            if (age <= f.motion.hitTick && viewers.none { it.uniqueId == f.owner }) return@removeIf true
            if (age == f.motion.hitTick) {
                world.playSound(f.end, Sound.ENTITY_SLIME_SQUISH_SMALL, .61f, 1.28f)
                val victim = f.victim
                if (victim != null && victim.player.eyeLocation.distanceSquared(f.end) < .64) {
                    victim.rider.hit(now, byTomato = true)
                    animateThrough = maxOf(animateThrough, now + 10)
                    fair.smear(victim.player, PilloryThrow.TOMATO)
                }
            }
            age >= f.motion.hitTick + 9
        }
        showThrows()
    }

    override fun tick(t: Int, viewers: List<Player>) {
        now = t
        if (seats.isEmpty()) return
        if (seats.values.any { !fair.riding(it.player.uniqueId) || !fair.eligible(it.player) }) return reset()
        if (seats.size == 1 && t - seats.values.first().rider.joined >= 600) return reset()
        if (playing) {
            if (t == start) {
                pile.show(model.pile(at, playing = true))
                world.playSound(at, Sound.BLOCK_BELL_USE, .45f, 1.43f)
            }
            tomatoes(viewers)
            // Resolve both strikes before choosing the result. A simultaneous double dunk is a draw.
            for ((side, seat) in seats) {
                val rider = seat.rider
                if (t == rider.swing + 2) world.playSound(seat.player.location, Sound.ENTITY_PLAYER_ATTACK_SWEEP, .33f, 1.1f)
                if (!rider.connects(t)) continue
                val victim = seats.getValue(-side)
                victim.rider.hit(t, byTomato = false)
                world.playSound(victim.player.eyeLocation, Sound.ENTITY_SALMON_FLOP, .87f, .73f)
            }
            if (seats.values.any { it.rider.fell != null }) {
                finish = t
                clearTomatoes()
                animateThrough = t + 27
            } else if (t - start >= 600) {
                fair.say(local(.0, 3.12, .0), "Ничья!")
                return reset()
            }
        }
        if (finish != 0 && t - finish >= 27) return reset()
        if (t > animateThrough) return
        for (seat in seats.values) {
            val p = seat.rider.feet(t)
            if (p == seat.position) continue
            if (!fair.move(seat.player, chair(seat.rider, p)) || seats[seat.rider.side] !== seat) return reset()
            seat.position = p
            if (seat.rider.fell == t - FairLogRider.SPLASH) {
                val water = local(p.x, model.WATER, p.z)
                world.playSound(water, Sound.ENTITY_PLAYER_SPLASH, .84f, .94f)
                world.spawnParticle(Particle.SPLASH, water, 25, .33, .125, .27, .14)
                fair.say(local(p.x, 2.09, p.z), if (seats.values.all { it.rider.fell != null }) "Оба в воду!" else "Плюх!")
            }
        }
        showFish()
    }

    private fun showFish() = fish.show(buildList {
        for (s in sides) {
            val rider = seats[s]?.rider
            addAll(model.fish(at, s, rider, now, seats[-s]?.rider))
            if (rider != null) addAll(model.splash(at, rider, now))
        }
    })

    private fun clearTomatoes() {
        held.keys.forEach(fair::drop)
        held.clear()
        throws.clear()
        fruit.show(emptyList())
        pile.show(model.pile(at, playing = false))
    }

    private fun reset() {
        if (seats.isEmpty()) return
        val leaving = seats.values.toList()
        seats.clear()
        finish = 0
        // Dismount can synchronously re-enter leave().
        for (seat in leaving) fair.dismount(seat.player.uniqueId, seat.exit)
        clearTomatoes()
        fish.show(idle)
    }

    override fun leave(id: UUID) {
        if (seat(id) != null) reset() else if (held.remove(id) != null) fair.drop(id)
    }

    override fun close() {
        try {
            reset()
        } finally {
            super.close()
        }
    }
}
