package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import org.bukkit.util.Transformation
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialSpace
import ru.arc.paper.scene.SpatialInputProfile
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random

private const val PICKUP_TICKS = 45 * 20
private const val REACH = 4.0

/** Capture hand position and aim at release, before the next tick can change either. */
internal fun paperThrow(player: Player, power: Double = 1.0, random: Random = Random.Default): OriginPaperFlight {
    val eye = player.eyeLocation
    val hand = originPilloryRelease(player).add(.0, .30, .0).add(eye.direction.multiply(.16))
    return OriginPaperFlight(hand.jobPoint(), eye.jobPoint(),
        -Math.toRadians(eye.yaw.toDouble()), -Math.toRadians(eye.pitch.toDouble()), random, power)
}

/** Main-thread owner. The shared display only ever sees a clean model, never a player's letter. */
internal class OriginPaperFlights(
    private val world: World,
    private val displays: PaperPacketDisplays,
    private val visual: ItemStack,
    private val onCatch: (Player, ItemStack) -> Boolean,
) : AutoCloseable {
    private class Plane(
        val owner: UUID, val item: ItemStack, val motion: OriginPaperFlight, val display: PacketItemDisplay,
    ) {
        var pickupTicks = PICKUP_TICKS
        var target = motion.pose.bounds().expand(.17)
        var claiming = false
        var support: Pair<SnowFort, Int>? = null
    }

    private val space = PaperSpatialSpace()
    private val planes = mutableListOf<Plane>()
    private var controls: OriginJobControls? = null
    private val aimed = mutableMapOf<UUID, Plane>()
    private var tick = 0
    private var closed = false
    private var warnDelay = 0
    var walls: Collection<SnowFort> = emptyList()
    val active get() = planes.isNotEmpty()

    fun intersects(box: BoundingBox) = planes.any { it.motion.pose.bounds().overlaps(box) }

    fun bind(plugin: Plugin, click: (Player) -> Boolean) {
        check(!closed && controls == null)
        controls = OriginJobControls(plugin, displays, SpatialInputProfile.ENTITY_RIGHT, click)
    }

    fun launch(player: Player, item: ItemStack, random: Random = Random.Default): Boolean =
        launch(player, item, paperThrow(player, random = random))

    fun launch(player: Player, item: ItemStack, motion: OriginPaperFlight): Boolean {
        if (closed || player.world !== world || item.amount != 1 || item.type.isAir ||
            planes.size >= 32 || planes.count { it.owner == player.uniqueId } >= 3) return false
        val eye = player.eyeLocation
        val hand = motion.pose.at.inWorld(world)
        val hull = motion.pose.bounds()
        if (!space.known(world, hull, player) || !visible(player, eye.toVector(), hand.toVector())) return false
        val blocks = terrain(hull) ?: return false
        if (blocks.any(hull::overlaps)) return false
        val display = displays.spawnItem(motion.pose.at.inWorld(world), visual)
        try {
            display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
            display.billboard = Display.Billboard.FIXED
            display.pauseWhenNotObserved = false
            display.viewRange = 32f / 64f
            display.interpolationDuration = 1
            display.teleportDuration = 1
            display.transformation = motion.pose.transform()
            world.playSound(hand, Sound.ITEM_BOOK_PAGE_TURN, .56f, 1.38f)
            planes += Plane(player.uniqueId, item.clone(), motion, display)
            return true
        } catch (failure: Exception) {
            display.remove()
            throw failure
        }
    }

    private fun PaperPose.transform() = Transformation(Vector3f(),
        originWorkshopBoardItemDisplayRotation(Quaternionf(rotation)), Vector3f(PAPER_PLANE_SCALE.toFloat()), Quaternionf())

    private fun visible(player: Player, from: Vector, to: Vector): Boolean {
        if (!space.rayClear(player, from, to)) return false
        if (walls.isEmpty()) return true
        val ray = to.clone().subtract(from)
        val length = ray.length()
        return walls.fortHit(from, ray.multiply(1 / length), length) == null
    }

    private fun target(player: Player, preview: Boolean = false): Plane? {
        val eye = player.eyeLocation
        val origin = eye.jobPoint()
        var distance = REACH
        var selected: Plane? = null
        for (plane in planes) {
            val at = plane.motion.pose.at
            if (plane.claiming || !at.near(origin, REACH)) continue
            val start = eye.toVector()
            val box = if (preview) plane.target.clone().expand(.26) else plane.target
            val hit = if (box.contains(start)) .0 else
                box.rayTrace(start, eye.direction, distance)?.hitPosition?.distance(start) ?: continue
            if (!visible(player, start, at.vector())) continue
            selected = plane
            distance = hit
        }
        return selected
    }

    /** One tick of client interpolation counts for a crossing catch. Reach and sight use the real plane. */
    fun catchPlane(player: Player): Boolean {
        if (!active || player.world !== world) return false
        val plane = target(player) ?: return false
        plane.claiming = true
        // A full bag explicitly rejects the handoff. Never repeat an uncertain inventory write.
        try {
            if (!onCatch(player, plane.item.clone())) {
                plane.claiming = false
                return false
            }
            return true
        } finally {
            if (plane.claiming && planes.remove(plane)) remove(plane)
        }
    }

    fun tick() {
        if (!active) return
        if (warnDelay > 0) warnDelay--
        planes.removeIf { plane ->
            val keep = try {
                advance(plane)
            } catch (failure: RuntimeException) {
                warnOnce(failure)
                false
            }
            if (!keep) remove(plane)
            !keep
        }
        val input = controls ?: return
        val cadence = if (planes.any { !it.motion.resting }) 2 else 4
        if (active && ++tick % cadence == 0) project(input)
    }

    private fun warnOnce(failure: RuntimeException) {
        if (failure is CancellationException) throw failure
        if (warnDelay > 0) return
        warn("Origin skipped one paper plane update: {}", failure.javaClass.simpleName)
        warnDelay = 1_200
    }

    // Vanilla sends no use-item packet on an empty-hand miss. Keep one private Interaction per
    // interested viewer, with a stable key as the plane moves. A click always traces afresh.
    private fun project(input: OriginJobControls) {
        val near = mutableSetOf<UUID>()
        for (player in world.players) {
            try {
                if (player.hasMetadata("NPC") || player.isDead || player.gameMode == GameMode.SPECTATOR ||
                    !player.inventory.itemInMainHand.type.isAir) continue
                val id = player.uniqueId
                val plane = target(player, preview = true) ?: continue
                val box = plane.target.run { OriginWorkshopAabb(minX, minY, minZ, maxX, maxY, maxZ) }
                input.showBoxes(player, id, mapOf("plane" to box), REACH)
                aimed[id] = plane
                near += id
            } catch (failure: RuntimeException) {
                warnOnce(failure)
                hide(player.uniqueId)
            }
        }
        (aimed.keys - near).forEach(::hide)
    }

    private fun hide(id: UUID) {
        aimed.remove(id)
        controls?.clear(id)
    }

    private fun remove(plane: Plane) {
        plane.display.remove()
        aimed.filterValues { it === plane }.keys.forEach(::hide)
    }

    private fun advance(plane: Plane): Boolean {
        val motion = plane.motion
        if (motion.resting) {
            val support = plane.support
            if (support == null || support.first in walls && !support.first.missing(support.second))
                return --plane.pickupTicks > 0
            plane.support = null
            motion.loseSupport()
        }
        val landed = motion.touchedDown
        val previous = motion.pose
        if (!motion.advance(::terrain)) return false
        if (motion.resting && walls.isNotEmpty()) {
            bricks(motion.pose.bounds().expandDirectional(.0, -.02, .0)) { wall, index, _ ->
                plane.support = wall to index
            }
        }
        plane.target = if (motion.resting) motion.pose.bounds().expand(.08)
            else motion.pose.bounds().union(previous.bounds()).expand(.17)
        val at = motion.pose.at.inWorld(world)
        plane.display.teleport(at)
        plane.display.transformation = motion.pose.transform()
        if (!landed && motion.touchedDown) world.playSound(at, Sound.ITEM_BOOK_PAGE_TURN, .32f, .84f)
        return true
    }

    private inline fun bricks(hull: BoundingBox, visit: (SnowFort, Int, BoundingBox) -> Unit) {
        for (wall in walls) {
            if (!wall.bounds.overlaps(hull)) continue
            for ((index, brick) in wall.bricks.withIndex()) {
                if (wall.missing(index)) continue
                val box = brick.snowBounds()
                if (hull.overlaps(box)) visit(wall, index, box)
            }
        }
    }

    /** Fences can protrude from below. Check the entire read set before the first block lookup. */
    private fun terrain(hull: BoundingBox): List<BoundingBox>? {
        val bounds = BoundingBox(floor(hull.minX), floor(hull.minY) - 1, floor(hull.minZ),
            ceil(hull.maxX), ceil(hull.maxY), ceil(hull.maxZ))
        if (!space.known(world, bounds)) return null
        val boxes = mutableListOf<BoundingBox>()
        // Include support under the short landing hop, even if the current pose is clear of it.
        if (walls.isNotEmpty()) bricks(hull.clone().expandDirectional(.0, -.20, .0)) { _, _, box -> boxes += box }
        for (x in bounds.minX.toInt() until bounds.maxX.toInt())
            for (z in bounds.minZ.toInt() until bounds.maxZ.toInt())
                for (y in bounds.minY.toInt() until bounds.maxY.toInt()) {
                    val block = world.getBlockAt(x, y, z)
                    val type = block.type
                    when {
                        type.isAir -> continue
                        type == Material.SNOW -> boxes += BoundingBox(x.toDouble(), y.toDouble(), z.toDouble(),
                            x + 1.0, y + (block.blockData as Snow).layers / 8.0, z + 1.0)
                        block.isLiquid -> boxes += BoundingBox.of(block)
                        else -> for (local in block.collisionShape.boundingBoxes) {
                            boxes += local.clone().shift(x.toDouble(), y.toDouble(), z.toDouble())
                        }
                    }
                }
        return boxes
    }

    fun leave(id: UUID) {
        hide(id)
        planes.removeIf { plane ->
            if (plane.owner != id) false else {
                remove(plane)
                true
            }
        }
    }

    override fun close() {
        closed = true
        controls?.close()
        controls = null
        aimed.clear()
        planes.forEach { it.display.remove() }
        planes.clear()
    }
}
