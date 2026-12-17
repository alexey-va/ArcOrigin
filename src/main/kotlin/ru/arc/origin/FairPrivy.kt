package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.UUID
import kotlin.math.abs

internal class FairPrivy(fair: FairPlay, at: Location) : FairAct(fair, at) {
    private val model = FairPrivyModel
    private val front = at.direction
    private val seat = target("seat", local(.0, .76, -.18), .60, .15, .37)
    private val press = target("press", local(.757, 1.16, .95), .166, .2, .133)
    private val knob = target("exit", local(.383, FairPrivyModel.KNOB, .66), .144, .136, .097)
    private val exit = local(.0, .0, FairPrivyModel.EXIT)
    private val idle = model.frame(at, 1.0, 0)
    private val shell = scenery(local(.0, 1.3, -.60), 3.4)
    private val cabin = scene { shell }.also { it.show(idle) }
    private val flies = scene(2)
    private val swarms = mutableMapOf<UUID, Int>()
    private var rider: Player? = null
    private var waiting = 0
    private var door = OPEN
    private var tip = 0
    private var spills = 0

    private fun target(key: String, center: Location, x: Double, y: Double, z: Double): List<FairTarget> {
        val c = abs(front.z)
        val s = abs(front.x)
        return listOf(FairTarget(key, center, c * x + s * z, y, s * x + c * z))
    }

    override fun owns(id: UUID): Boolean = rider?.uniqueId == id

    override fun targets(player: Player): List<FairTarget> {
        if (tip != 0) return emptyList()
        val guest = rider
        if (guest != null && door == 0 && fair.riding(guest.uniqueId)) {
            if (owns(player.uniqueId)) return knob
            if (fair.free(player) && forward(player.location) >= .73) return press
        }
        if (guest != null || door != OPEN || !fair.free(player)) return emptyList()
        // Packet planks do not stop a block ray. Approach the bench through the actual doorway.
        val eye = player.eyeLocation
        val z = forward(eye)
        val x = (eye.x - at.x) * front.z - (eye.z - at.z) * front.x
        return if (z > -.5 && abs(x) <= .61 * maxOf(1.0, (z + .18) / .97)) seat else emptyList()
    }

    private fun forward(p: Location) = (p.x - at.x) * front.x + (p.z - at.z) * front.z

    private fun carrier(tick: Int): Location = model.rider(tick).let { local(it.x, it.y, it.z) }

    override fun click(player: Player, key: String) {
        if (targets(player).none { it.key == key }) return
        when (key) {
            "seat" -> {
                if (!fair.ride(player, carrier(0))) return
                rider = player
                door--
                world.playSound(at, Sound.BLOCK_WOODEN_DOOR_CLOSE, .48f, .86f)
            }
            "press" -> {
                tip = 1
                world.playSound(press.first().center, Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .54f, .72f)
            }
            "exit" -> return leave(player.uniqueId)
        }
        draw()
    }

    private fun draw() {
        cabin.show(if (tip == 0 && door == OPEN) idle else model.frame(at, door.toDouble() / OPEN, tip))
    }

    override fun tick(t: Int, viewers: List<Player>) {
        val guest = rider
        if (guest != null && (!fair.riding(guest.uniqueId) || guest !in viewers)) leave(guest.uniqueId)
        if (tip != 0) {
            tip++
            if (tip == 3) world.playSound(at, Sound.BLOCK_WOODEN_DOOR_OPEN, .51f, 1.26f)
            if (tip in FairPrivyModel.RELEASE + 1..FairPrivyModel.LAND) rider?.let { eject(it, t) }
            if (tip == FairPrivyModel.THUD) world.playSound(local(.0, .0, -3.1), Sound.BLOCK_WOOD_FALL, .9f, .58f)
            if (tip == FairPrivyModel.RESET) {
                tip = 0
                door = OPEN
            }
            draw()
        } else if (rider != null) {
            if (door > 0) {
                door--
                draw()
            }
            if (++waiting >= 30 * 20) leave(checkNotNull(rider).uniqueId)
        } else if (door < OPEN) {
            door++
            draw()
        }
        if (swarms.isNotEmpty() && t % 2 == 0) {
            flies.show(buildList {
                swarms.entries.removeIf { (id, until) ->
                    val player = viewers.firstOrNull { it.uniqueId == id }
                    if (player == null || t >= until) return@removeIf true
                    addAll(model.flies(player.eyeLocation, t, id.toString()))
                    false
                }
            })
        }
    }

    private fun eject(guest: Player, t: Int) {
        val id = guest.uniqueId
        if (tip < FairPrivyModel.LAND) {
            if (!fair.move(guest, carrier(tip)) || rider !== guest) leave(id)
            return
        }
        leave(id)
        if (!fair.eligible(guest) || guest.location.distanceSquared(exit) > 1.0) return
        repeat(PilloryThrow.MANURE.stainLimit()) { fair.smear(guest, PilloryThrow.MANURE) }
        swarms[id] = t + 7 * 20
        world.spawnParticle(Particle.BLOCK, exit.clone().add(.0, .82, .0), 24, .38, .39, .33, .09,
            Material.PACKED_MUD.createBlockData())
        world.playSound(exit, Sound.ENTITY_SLIME_SQUISH_SMALL, .79f, .68f)
        if (++spills % 3 == 1) {
            fair.say(guest.location.add(.0, 2.45, .0), "А мухи откуда?") {
                if (id in swarms && fair.eligible(guest)) guest.location.add(.0, 2.45, .0) else null
            }
        }
    }

    override fun leave(id: UUID) {
        if (!owns(id)) return
        // Clearing the seat first makes the synchronous passenger exit callback harmless.
        rider = null
        waiting = 0
        fair.dismount(id, exit)
        if (tip == 0 && door < OPEN) {
            door++
            draw()
            world.playSound(at, Sound.BLOCK_WOODEN_DOOR_OPEN, .44f, .96f)
        }
    }

    override fun close() {
        try {
            rider?.let { leave(it.uniqueId) }
        } finally {
            swarms.clear()
            super.close()
        }
    }

    private companion object {
        const val OPEN = 9
    }
}
