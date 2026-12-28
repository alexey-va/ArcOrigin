package ru.arc.origin

import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControl
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialHitPlane
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialNativeTarget
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.scene.SpatialSceneScope
import java.util.UUID
import kotlin.math.max
import kotlin.math.sqrt

internal object OriginJobFocus {
    const val NEXT = 0xffdc79
    const val NOW = 0xfffbe7
}

/** Block and item fallback. Empty-hand air clicks require a native target in front of the Display. */
internal fun PlayerInteractEvent.isJobClick() = hand == EquipmentSlot.HAND && when (action) {
    Action.LEFT_CLICK_BLOCK, Action.LEFT_CLICK_AIR, Action.RIGHT_CLICK_BLOCK, Action.RIGHT_CLICK_AIR -> true
    else -> false
}

/** Survival clients select an entity at a shorter distance than a block.
 * Bring only the private input carrier onto the same sight lines. The six actual
 * faces, obstruction tests and the domain's reach all stay at the real prop.
 */
internal data class JobView(val eye: JobPoint, val nativeReach: Double) {
    fun carrier(center: JobPoint, width: Double, height: Double, reach: Double): Pair<JobPoint, Double> {
        val delta = center - eye
        val distance = sqrt(delta.dot(delta))
        if (distance <= nativeReach - .12 || distance > reach + max(width, height)) return center to 1.0
        val scale = ((nativeReach - .16).coerceAtLeast(.1) / distance).coerceAtMost(1.0)
        return (eye - (eye - center) * scale) to scale
    }
}

internal fun <A : Any> jobControl(
    world: World, key: String, action: A, bounds: OriginWorkshopAabb, view: JobView? = null, reach: Double = 0.0,
): SpatialControl<A> {
    val x = (bounds.minX + bounds.maxX) / 2
    val y = (bounds.minY + bounds.maxY) / 2
    val z = (bounds.minZ + bounds.maxZ) / 2
    val w = (bounds.maxX - bounds.minX).coerceAtLeast(.10)
    val h = (bounds.maxY - bounds.minY).coerceAtLeast(.10)
    val d = (bounds.maxZ - bounds.minZ).coerceAtLeast(.10)
    fun at(x: Double, y: Double, z: Double) = Location(world, x, y, z)
    val right = Vector(1, 0, 0)
    val up = Vector(0, 1, 0)
    val forward = Vector(0, 0, 1)
    val planes = listOf(
        SpatialHitPlane(at(x, y, z - d / 2), right, up, w, h),
        SpatialHitPlane(at(x, y, z + d / 2), right, up, w, h),
        SpatialHitPlane(at(x - w / 2, y, z), forward, up, d, h),
        SpatialHitPlane(at(x + w / 2, y, z), forward, up, d, h),
        SpatialHitPlane(at(x, y - h / 2, z), right, forward, w, d),
        SpatialHitPlane(at(x, y + h / 2, z), right, forward, w, d),
    )
    val center = JobPoint(x, y, z)
    val width = max(w, d)
    val (p, scale) = view?.carrier(center, width, h, reach) ?: (center to 1.0)
    val target = SpatialNativeTarget(at(p.x, p.y - h * scale / 2, p.z), (width * scale).toFloat(), (h * scale).toFloat())
    return SpatialControl(key, action, planes, target)
}

/**
 * A private set of native input carriers. They never decide which action succeeds.
 * Every route returns to the game's current ray, permissions, stage and one-click guard.
 */
internal class OriginJobControls(
    plugin: Plugin,
    displays: PaperPacketDisplays,
    private val input: SpatialInputProfile,
    click: (Player) -> Boolean,
) : AutoCloseable {
    constructor(plugin: Plugin, displays: PaperPacketDisplays, click: (Player) -> Boolean) :
        this(plugin, displays, SpatialInputProfile.ENTITY_BOTH, click)

    private class State(
        val key: SpatialSceneKey, val world: UUID, val boxes: Map<String, OriginWorkshopAabb>, val reach: Double,
        val frame: SpatialControlFrame<UUID, String>, val view: JobView,
    )

    private val shown = mutableMapOf<UUID, State>()
    private val controls = PaperSpatialControls(plugin, displays, object : SpatialControlController<UUID, String>() {
        override fun current(player: Player, scene: SpatialSceneKey) = shown[player.uniqueId]
            ?.takeIf { it.key == scene && it.world == player.world.uid }?.frame

        override fun activate(player: Player, scene: SpatialSceneKey, context: UUID, action: String) {
            if (current(player, scene)?.context == context) click(player)
        }
    })

    /** Reproject on translation only. Turning the camera never moves entities or emits effects. */
    fun current(player: Player): Boolean {
        val old = shown[player.uniqueId] ?: return false
        return old.world == player.world.uid && controls.contains(old.key) &&
            old.view.eye.near(player.eyeLocation.jobPoint(), .12) &&
            old.view.nativeReach == SpatialReach.NativeInteraction.distance(player)
    }

    /** Share Core's duplicate window with block and swing fallbacks for timed strikes. */
    fun intercept(player: Player): Boolean {
        val state = shown[player.uniqueId] ?: return false
        return controls.intercept(state.key, player)
    }

    fun owns(player: Player, entity: org.bukkit.entity.Entity) =
        shown[player.uniqueId]?.let { controls.ownsNative(it.key, entity) } == true

    fun show(player: Player, order: UUID, targets: List<JobPart>, reach: Double) {
        val boxes = targets.filter { it.target != null }.associate { it.key to it.controlBounds() }
        showBoxes(player, order, boxes, reach)
    }

    fun showBoxes(
        player: Player, order: UUID, boxes: Map<String, OriginWorkshopAabb>, reach: Double,
        keepMatching: Boolean = false,
    ) {
        val id = player.uniqueId
        if (boxes.isEmpty()) return clear(id)
        val old = shown[id]
        val world = player.world
        // Core reconciles native entities by key inside one frame context. A different
        // order, world or stage must still invalidate its controls immediately.
        val changedStep = old == null || old.frame.context != order || old.world != world.uid ||
            old.boxes.keys != boxes.keys && (!keepMatching || old.boxes.none { (key, box) -> boxes[key] == box })
        if (!changedStep && old.boxes == boxes && old.reach == reach && current(player)) return
        if (changedStep) clear(id)
        val key = old?.key ?: SpatialSceneKey("job-controls:$id")
        val view = JobView(player.eyeLocation.jobPoint(), SpatialReach.NativeInteraction.distance(player))
        val frame = SpatialControlFrame(order, SceneAudience.Private(id), SpatialSceneScope.Viewer(id),
            boxes.map { (name, bounds) -> jobControl(world, name, name, bounds, view, reach) },
            input, SpatialReach.Fixed(reach))
        shown[id] = State(key, world.uid, boxes.toMap(), reach, frame, view)
        controls.apply(key, frame)
    }

    fun clear(id: UUID) {
        shown.remove(id)?.let { controls.clear(it.key) }
    }

    override fun close() {
        shown.clear()
        controls.close()
    }
}
