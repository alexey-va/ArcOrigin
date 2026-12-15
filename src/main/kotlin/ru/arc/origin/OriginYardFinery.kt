package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.entity.Horse
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PaperPacketDisplays

/**
 * Relative to the existing PAD pivot (back + 2 cm, Z = -8 cm, nose towards -Z).
 * 26.1.2 AbstractEquineModel has a 10.1 px wide torso, native saddle 11 px at 1.1x.
 * The cloth sits below the native seat. Bells hang from the breast strap, clear of the moving head.
 */
internal val originYardFineryPieces: List<OriginWorkshopWorkpiecePiece> = buildList {
    fun box(m: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
        add(OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(x, y, z),
            OriginWorkshopGamePartSize(w.toFloat(), h.toFloat(), d.toFloat()), m))
    }
    val gold = Material.GOLD_BLOCK
    val trim = Material.YELLOW_CONCRETE
    val weave = Material.CYAN_WOOL
    val border = Material.WARPED_PLANKS
    box(weave, 0.0, -.007, .057, .810, .026, .996)
    box(border, 0.0, -.257, -.758, .744, .105, .046)
    for (side in listOf(-1, 1)) {
        // Edge, hem and the troupe's four-point star.
        box(weave, side * .386, -.253, .057, .047, .466, .994)
        box(trim, side * .389, -.508, .057, .052, .044, .996)
        for (z in listOf(-.420, .534)) {
            box(border, side * .412, -.250, z, .023, .444, .034)
            box(Material.RED_WOOL, side * .385, -.565, z, .052, .07, .069)
            box(gold, side * .385, -.620, z, .060, .04, .078)
        }
        box(trim, side * .416, -.26, .07, .022, .322, .063)
        box(gold, side * .429, -.26, .07, .022, .066, .269)
        box(Material.SMOOTH_SANDSTONE, side * .443, -.26, .07, .022, .111, .109)

        // Continuous strap from the cloth around the chest, with a scarlet loop and brass clapper.
        box(border, side * .362, -.257, -.586, .042, .104, .298)
        box(Material.RED_WOOL, side * .253, -.29, -.794, .06, .146, .045)
        box(gold, side * .253, -.391, -.817, .118, .096, .115)
        box(trim, side * .253, -.46, -.817, .146, .042, .139)
        box(gold, side * .253, -.503, -.817, .054, .044, .054)
    }
}

/** Core attaches cosmetics after native passengers. Translation and viewer tracking stay with the carrier. */
internal class OriginYardFinery : AutoCloseable {
    private val handles = mutableListOf<PacketDisplay>()
    private var cloth: OriginWorkshopProp? = null
    private var bodyYaw: Float? = null
    private var lastScale = 0f
    private var lastChime: Location? = null
    private var highNote = false

    fun render(renderer: PaperPacketDisplays, horse: Horse) {
        val at = horse.location
        val last = lastChime
        if (last == null || last.world != at.world) lastChime = at
        else if (at.distanceSquared(last) >= 6.25) {
            lastChime = at
            highNote = !highNote
            horse.world.playSound(at, Sound.BLOCK_NOTE_BLOCK_BELL, .22f, if (highNote) 1.5f else 1.19f)
        }
        val scale = originYardHorseScale(horse)
        val yaw = horse.bodyYaw
        if (bodyYaw == yaw && lastScale == scale) return
        val pose = originYardGearHorsePose(OriginYardGear.PAD, at, yaw, scale)
        val prop = cloth ?: OriginWorkshopProp(renderer, pose.at, originYardFineryPieces,
            onSpawn = { handles += it }).also { cloth = it }
        prop.attach(horse, pose.at, pose.rotation, originYardHorsePassengerOrigin(horse), scale)
        bodyYaw = yaw
        lastScale = scale
    }

    override fun close() {
        // Handles are recorded before configuration, including a partially constructed prop.
        handles.filter { it.isValid }.forEach { it.remove() }
        handles.clear()
        cloth = null
        bodyYaw = null
    }
}
