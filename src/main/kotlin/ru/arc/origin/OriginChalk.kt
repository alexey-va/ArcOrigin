package ru.arc.origin

import org.bukkit.DyeColor
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import java.util.concurrent.CancellationException

private const val PLAYER_PIXELS = 192
private const val WORLD_PIXELS = 512
private const val HANDS = 12
private const val SIGNAL_GAP = 8
private const val DRY_LIFETIME = 20 * 60 * 20

/** Main-thread gestures are short lived. Public drawings outlive the hand, never the owning scene. */
internal class OriginChalk(private val world: World, private val displays: PaperPacketDisplays) : AutoCloseable {
    private val terrain = OriginChalkSurface(world)
    var walls: Collection<SnowFort> by terrain::walls
    private val hands = mutableMapOf<UUID, Hand>()
    private val drawing = linkedMapOf<ChalkCell, Mark>()
    private val byOwner = mutableMapOf<UUID, LinkedHashSet<ChalkCell>>()
    private val checks = linkedSetOf<ChalkCell>()
    private val palette = mutableMapOf<DyeColor, BlockData>()
    private var now = 0L
    private var warnAfter = 0L
    private var closed = false

    private class Hand(val player: Player, val color: DyeColor, val erase: Boolean) {
        val slot = player.inventory.heldItemSlot
        var pulse = 0L
        var last: ChalkCell? = null
        val path = ArrayDeque<Step>()
        var confirmed = 0
    }

    private class Step(val cell: ChalkCell, val otherHeight: Double)

    private class Mark(val owner: UUID, val color: DyeColor, val display: PacketBlockDisplay, val born: Long) {
        var checked = born
        var wet = 0
    }

    fun stroke(player: Player, color: DyeColor, erase: Boolean) {
        if (closed || player.world !== world) return
        val id = player.uniqueId
        val held = hands[id]
        if (held == null && hands.size >= HANDS) return
        val hand = if (held != null && held.player === player && held.color == color && held.erase == erase &&
            held.slot == player.inventory.heldItemSlot && now - held.pulse <= SIGNAL_GAP) held
        else Hand(player, color, erase).also { hands[id] = it }
        // A swing and interact can describe the same input. Only the shared tick samples the crosshair.
        hand.pulse = now
    }

    fun leave(id: UUID) {
        hands.remove(id)
    }

    fun tick() {
        if (closed || hands.isEmpty() && drawing.isEmpty()) return
        val active = hands.values.iterator()
        while (active.hasNext()) {
            val hand = active.next()
            try {
                if (!sample(hand)) active.remove()
            } catch (failure: RuntimeException) {
                active.remove()
                report(failure)
            }
        }
        maintain()
        now++
    }

    private fun sample(hand: Hand): Boolean {
        val player = hand.player
        if (now - hand.pulse > SIGNAL_GAP || !player.canPlaySnow(world) || player.isInsideVehicle ||
            player.isSneaking != hand.erase ||
            player.inventory.heldItemSlot != hand.slot || originChalkColor(player.inventory.itemInMainHand) != hand.color
        ) return false
        val eye = player.eyeLocation
        val reach = minOf(player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE)?.value ?: 4.5, 5.0)
        val current = terrain.aim(player, eye, reach)
        val previous = hand.last
        if (current != null && previous != current) {
            if (previous == null) hand.path.addLast(Step(current, current.y))
            else previous.lineTo(current) { cell, other -> hand.path.addLast(Step(cell, other)) }
        }
        hand.last = current
        // Held use normally repeats every four ticks. Save the turns between packets, but never
        // commit the unconfirmed tail after release. A missed ray breaks the connecting line.
        if (hand.pulse == now) hand.confirmed = hand.path.size
        // lineTo contributes at most eight squares per sample. Drain at that rate even between
        // pulses, so each hand retains at most one packet gap and never floods a single tick.
        repeat(minOf(CHALK_STEPS, hand.confirmed)) {
            val step = hand.path.removeFirst()
            hand.confirmed--
            var cell = step.cell
            if (!terrain.visible(player, eye, reach, cell)) {
                if (cell.y == step.otherHeight) return@repeat
                cell = cell.copy(y = step.otherHeight)
                if (!terrain.visible(player, eye, reach, cell)) return@repeat
            }
            if (hand.erase) erase(player, eye, reach, cell) else paint(player.uniqueId, cell, hand.color)
        }
        return true
    }

    private fun erase(player: Player, eye: Location, reach: Double, cell: ChalkCell) {
        for (dx in -1..1) for (dz in -1..1) {
            val near = cell.copy(x = cell.x + dx, z = cell.z + dz)
            if (drawing[near]?.owner != player.uniqueId) continue
            if (near == cell || terrain.visible(player, eye, reach, near)) remove(near)
        }
    }

    private fun paint(owner: UUID, cell: ChalkCell, color: DyeColor) {
        val old = drawing[cell]
        if (old != null && (old.owner != owner || old.color == color && old.wet == 0)) return
        val data = palette.getOrPut(color) { Material.valueOf("${color.name}_CONCRETE_POWDER").createBlockData() }
        if (old == null) {
            byOwner[owner]?.let { if (it.size >= PLAYER_PIXELS) remove(it.first()) }
            if (drawing.size >= WORLD_PIXELS) remove(drawing.keys.first())
        }
        val display = old?.display ?: displays.spawnBlock(cell.center(world), data)
        try {
            if (old == null) {
                display.viewRange = 14f / 64f
                display.pauseWhenNotObserved = false
            } else {
                display.blockData = data
                display.interpolationDuration = 0
            }
            display.transformation = pigment(CHALK_WIDTH)
        } catch (failure: RuntimeException) {
            if (old == null) display.remove()
            throw failure
        }
        // A repainted square is fresh, including for eviction and weather, but keeps its display ID.
        drawing.putLast(cell, Mark(owner, color, display, now))
        byOwner.getOrPut(owner, ::linkedSetOf).addLast(cell)
        checks.addLast(cell)
    }

    private fun pigment(width: Float) = Transformation(
        Vector3f(-width / 2, .002f, -width / 2), Quaternionf(), Vector3f(width, .004f, width), Quaternionf(),
    )

    /** Only inspect our own due squares, including after a change of snow depth or chunk unload. */
    private fun maintain() {
        repeat(12) {
            val cell = checks.firstOrNull() ?: return
            val mark = drawing.getValue(cell)
            val elapsed = (now - mark.checked).toInt()
            if (elapsed < 40) return
            checks.remove(cell)
            try {
                if (now - mark.born >= DRY_LIFETIME || !terrain.supported(cell) || washed(cell, mark, elapsed)) {
                    remove(cell)
                } else {
                    mark.checked = now
                    checks.add(cell)
                }
            } catch (failure: RuntimeException) {
                remove(cell)
                report(failure)
            }
        }
    }

    private fun washed(cell: ChalkCell, mark: Mark, elapsed: Int): Boolean {
        // Winter snowfall is a personal weather override. Only real rain on this column counts.
        if (!world.hasStorm() ||
            world.getHighestBlockYAt(cell.blockX, cell.blockZ, HeightMap.MOTION_BLOCKING) > cell.blockY
        ) return false
        val lifetime = 200 + Math.floorMod(cell.x * 733 xor cell.z * 385, 500)
        val before = mark.wet * 3 / lifetime
        mark.wet += elapsed
        if (mark.wet >= lifetime) return true
        val stage = mark.wet * 3 / lifetime
        if (before != stage) {
            mark.display.interpolationDuration = 16
            mark.display.transformation = pigment(CHALK_WIDTH * if (stage == 1) .73f else .39f)
        }
        return false
    }

    private fun remove(cell: ChalkCell) {
        val mark = drawing.remove(cell) ?: return
        checks.remove(cell)
        val owned = byOwner.getValue(mark.owner)
        owned.remove(cell)
        if (owned.isEmpty()) byOwner.remove(mark.owner)
        mark.display.remove()
    }

    private fun report(failure: RuntimeException) {
        if (failure is CancellationException) throw failure
        if (now < warnAfter) return
        warnAfter = now + 1200
        warn("ORIGIN_CHALK update failed", failure)
    }

    override fun close() {
        closed = true
        hands.clear()
        drawing.values.forEach { it.display.remove() }
        drawing.clear()
        byOwner.clear()
        checks.clear()
    }
}
