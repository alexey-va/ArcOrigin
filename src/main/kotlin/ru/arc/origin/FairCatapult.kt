package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal class FairCatapult(fair: FairPlay, at: Location, val landing: Location) : FairAct(fair, at) {
    private val model = FairCatapultModel
    init {
        model.checkPath(at, landing)
    }

    private val impact = model.impact(at, landing)
    private val end = model.end(at, landing)
    private val bucket = listOf(target("bucket", model.bucket(at), .71, .46, .65))
    private val lever = listOf(
        target("lever", model.handle(at), .36, .23, .23),
        target("lever", model.handle(at, .42), .16, .29, .21),
    )
    // The hay can be a hundred blocks away. Assign each part once at spawn, before any motion.
    private val origin = at.jobPoint()
    private val machine = scenery(local(.0, 1.8, .0), 3.2)
    private val hay = scenery(landing.clone().add(.0, 1.5, .0), 2.4)
    private val moving = scene { if (it.near(origin, 5.0)) machine else hay }
    private val idle = model.moving(at, landing, 0, false)
    private var rider: Player? = null
    private var waiting = 0
    private var shot = 0

    init {
        scene { machine }.show(model.chassis(at))
        moving.show(idle)
    }

    private fun target(key: String, center: Location, x: Double, y: Double, z: Double): FairTarget {
        val yaw = Math.toRadians(at.yaw.toDouble())
        val c = abs(cos(yaw))
        val s = abs(sin(yaw))
        return FairTarget(key, center, c * x + s * z, y, s * x + c * z)
    }

    override fun owns(id: UUID) = rider?.uniqueId == id
    override fun freeAim(id: UUID) = owns(id) && shot == 0

    // Only the mounted passenger travels outside the fair's local audience.
    override fun inRange(id: UUID, position: Location) = owns(id) || super.inRange(id, position)

    override fun targets(player: Player): List<FairTarget> {
        if (shot != 0 || owns(player.uniqueId) || !fair.free(player)) return emptyList()
        val passenger = rider ?: return bucket
        return if (fair.riding(passenger.uniqueId) && fair.eligible(passenger)) lever else emptyList()
    }

    override fun click(player: Player, key: String) {
        val selfLaunch = freeAim(player.uniqueId) && (key.isEmpty() || key == "lever")
        if (!selfLaunch && targets(player).none { it.key == key }) return
        if (key == "bucket") {
            val seat = model.seat(at, landing, 0)
            if (!fair.ride(player, seat)) return
            rider = player
            moving.show(model.moving(at, landing, 0, true))
            world.playSound(seat, Sound.BLOCK_WOOL_FALL, .47f, .79f)
            prompt(player)
        } else {
            val passenger = rider ?: return
            if (!fair.riding(passenger.uniqueId) || !fair.eligible(passenger)) return
            shot = 1
            passenger.sendActionBar(waiterText("По-о-олетели!"))
            moving.show(model.moving(at, landing, shot, true))
            world.playSound(lever.first().center, Sound.BLOCK_LEVER_CLICK, .64f, .78f)
        }
    }

    private fun prompt(player: Player) {
        player.sendActionBar(waiterText("Пробел, ЛКМ или ПКМ — пуск  ·  Shift — слезть"))
    }

    override fun tick(t: Int, viewers: List<Player>) {
        val player = rider ?: return
        val id = player.uniqueId
        if (!fair.riding(id) || !fair.eligible(player)) return leave(id)
        if (shot == 0) {
            if (++waiting >= 30 * 20) leave(id)
            else if (waiting % 36 == 0) prompt(player)
            return
        }
        if (++shot >= end) return leave(id)
        val seat = model.seat(at, landing, shot)
        if (!fair.move(player, seat) || rider !== player) return leave(id)
        // The arm has already reset during the long flight. Skip unchanged geometry.
        if (shot <= 45 || shot >= impact) moving.show(model.moving(at, landing, shot, true))
        when (shot) {
            5 -> world.playSound(at, Sound.BLOCK_WOODEN_TRAPDOOR_OPEN, .61f, .69f)
            FairCatapultModel.RELEASE -> {
                world.playSound(seat, Sound.ENTITY_GOAT_SCREAMING_LONG_JUMP, .63f, 1.09f)
                fair.say(seat.clone().add(.0, 2.26, .0), "А-а-а-а-а!") {
                    if (rider === player && shot in FairCatapultModel.RELEASE until impact)
                        player.location.add(.0, 2.26, .0) else null
                }
            }
            impact -> {
                world.playSound(seat, Sound.BLOCK_WOOL_FALL, .92f, .62f)
                world.playSound(seat, Sound.BLOCK_GRASS_BREAK, .84f, .91f)
            }
        }
    }

    override fun leave(id: UUID) {
        if (!owns(id)) return
        val exit = if (shot < impact) local(.0, .0, -2.6)
            else model.seat(at, landing, end)
        // Dismount can synchronously re-enter the fair's exit listener.
        rider = null
        waiting = 0
        shot = 0
        fair.dismount(id, exit)
        moving.show(idle)
    }

    override fun close() {
        try {
            rider?.let { leave(it.uniqueId) }
        } finally {
            super.close()
        }
    }
}
