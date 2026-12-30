package ru.arc.origin

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketDisplayPoseGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.random.Random

/** Visit every customer once per round and keep round boundaries free of repeats. */
internal class OriginJobDeck<T : Any>(private val orders: List<T>, private val random: Random = Random.Default) {
    private val bag = mutableListOf<T>()
    private var last: T? = null

    fun draw(): T {
        if (bag.isEmpty()) {
            bag.addAll(orders.shuffled(random))
            if (bag.last() == last) bag.add(0, bag.removeLast())
        }
        return bag.removeLast().also { last = it }
    }
}

internal typealias JobPoint = OriginWorkshopVec3

internal fun JobPoint.offset(dx: Double = 0.0, dy: Double = 0.0, dz: Double = 0.0) =
    JobPoint(x + dx, y + dy, z + dz)

internal fun JobPoint.near(other: JobPoint, distance: Double) = (this - other).let { it.dot(it) <= distance * distance }
internal fun JobPoint.inWorld(world: World) = Location(world, x, y, z)
internal fun Location.jobPoint() = JobPoint(x, y, z)

/** The hit volume follows the model, including the thin front of a labelled book bay. */
internal data class JobPart(
    val key: String,
    val at: JobPoint,
    val material: Material,
    val width: Double,
    val height: Double = width,
    val depth: Double = 0.0,
    val yaw: Double = 0.0,
    val glow: Int? = null,
    val target: Int? = null,
    val label: Component? = null,
    val item: (() -> ItemStack)? = null,
    val fixed: Boolean = false,
    val pitch: Double = 0.0,
    val focusTarget: Int? = null,
    val basePitch: Double = 0.0,
    val ground: Boolean = false,
    val worldLight: Boolean = false,
    // depth > 0 selects a block. An item such as a scaled player head still needs a third scale axis.
    val itemDepth: Double = 1.0,
) {
    val block get() = depth > 0.0
    val brightness get() = if (worldLight) null else Display.Brightness(15, 15)
    fun stack() = item?.invoke() ?: ItemStack(material)

    // A leaf folds about the tilted spine. Picking and rendering must use the same local axes.
    fun rotation(): Quaternionf = Quaternionf().rotateX(basePitch.toFloat()).rotateY(yaw.toFloat()).rotateX(pitch.toFloat())

    private val tiltedBlock = if (target != null && block && basePitch != .0) {
        Matrix4f().translation(at.x.toFloat(), at.y.toFloat(), at.z.toFloat()).rotate(rotation())
            .scale(width.toFloat(), height.toFloat(), depth.toFloat()).translate(-.5f, -.5f, -.5f)
    } else null

    fun hit(eye: JobPoint, ray: JobPoint, reach: Double = 4.5): Double? {
        if (target == null) return null
        tiltedBlock?.let { return originWorkshopRayTransformedCube(eye, ray, it, reach) }
        if (label != null) {
            // Thin independent planes keep oblique edge clicks inside the correct compartment.
            val ink = OriginCharmsBench.inscription(at)
            val halfBay = OriginCharmsBench.BAY_WIDTH / 2 - .036
            val plaque = originWorkshopRayAabbHit(eye, ray, OriginWorkshopAabb(
                ink.x - halfBay, ink.y - .047, ink.z - .014, ink.x + halfBay, ink.y + .214, ink.z + .014,
            ), reach)
            return plaque ?: originWorkshopRayAabbHit(eye, ray, OriginWorkshopAabb(
                at.x - halfBay, at.y - .38, at.z - .038, at.x + halfBay, at.y + .38, at.z + .038,
            ), reach)
        }
        return originWorkshopRayAabbHit(eye, ray, controlBounds(), reach)
    }

    /** The carrier covers the entire book and its name. hit() still resolves the two precise faces. */
    fun controlBounds(): OriginWorkshopAabb {
        if (label != null) {
            val ink = OriginCharmsBench.inscription(at)
            val halfBay = OriginCharmsBench.BAY_WIDTH / 2 - .036
            return OriginWorkshopAabb(at.x - halfBay, at.y - .38, at.z - .038,
                at.x + halfBay, ink.y + .214, ink.z + .014)
        }
        tiltedBlock?.let { matrix ->
            val min = Vector3f()
            val max = Vector3f()
            matrix.transformAab(0f, 0f, 0f, 1f, 1f, 1f, min, max)
            return OriginWorkshopAabb(min.x - .02, min.y - .02, min.z - .02, max.x + .02, max.y + .02, max.z + .02)
        }
        val r = width * .54 + .10
        val y = height * .54 + .10
        val z = if (block) depth * .54 + .10 else r
        return OriginWorkshopAabb(at.x - r, at.y - y, at.z - z, at.x + r, at.y + y, at.z + z)
    }
}

/** Native Display bounds start at the bottom centre. One fixed base keeps every part at the same client cutoff. */
internal class JobBlockBounds(val base: JobPoint, radius: Double) {
    val size = (radius * 2).toFloat()
}

/** A rigid pose moves with the translation in its metadata. Rebase only on long walks.
 * Every part shares one origin, including fixed ItemDisplays, without changing its hit geometry. */
internal class JobLocalPose(var duration: Int) {
    var anchor: JobPoint? = null
        private set

    fun update(feet: JobPoint, ticks: Int) {
        val centre = feet.offset(dy = .95)
        if (anchor?.near(centre, 2.0) != true) anchor = centre
        duration = ticks
    }

    fun clear() { anchor = null }
}

/** The furniture is shared. Each worker's order is a separate, private set of displays. */
internal class OriginJobScene(
    private val renderer: PaperPacketDisplays,
    private val world: World,
    private val frameTicks: Int,
    private val viewer: UUID? = null,
    private val displayRange: Float = 14f / 64f,
    private val blockBounds: JobBlockBounds? = null,
    private val localPose: JobLocalPose? = null,
    private val poseAt: ((String) -> PacketDisplayPoseGroup?)? = null,
    // A public fixture can lend the same gate to several scenes.
    private val audienceAt: ((JobPoint) -> PacketDisplayAudienceGroup)? = null,
) : AutoCloseable {
    private val displays = mutableMapOf<String, PacketDisplay>()
    var parts = emptyList<JobPart>()
        private set

    private var focused: Int? = null

    private fun outline(part: JobPart): Color? {
        val color = part.glow ?: return null
        val aimed = focused != null && (part.focusTarget ?: part.target) == focused
        return Color.fromRGB(if (aimed && color == OriginJobFocus.NEXT) OriginJobFocus.NOW else color)
    }

    /** Only an already lit part responds to aim. */
    fun focus(target: Int?) {
        val previous = focused
        if (previous == target) return
        focused = target
        for (part in parts) {
            if (part.glow != OriginJobFocus.NEXT) continue
            val group = part.focusTarget ?: part.target ?: continue
            if (group == previous || group == target) displays[part.key]?.glowColorOverride = outline(part)
        }
    }

    private fun <T : PacketDisplay> T.mount(key: String, point: JobPoint): T {
        displays[key] = this
        if (audienceAt != null) audienceGroup = audienceAt(point)
        if (poseAt != null) poseGroup = poseAt(key)
        // These are targets and their supports. Even a stationary player pressing F must see the reset.
        // Cosmetic rigs use Core's per-viewer rear cone, retaining the last admitted pose.
        pauseWhenNotObserved = localPose != null
        isVisibleByDefault = viewer == null
        if (viewer != null) showTo(viewer)
        viewRange = displayRange
        return this
    }

    fun setVisibleFor(id: UUID, visible: Boolean) {
        check(viewer == null)
        displays.values.forEach { if (visible) it.showTo(id) else it.hideFrom(id) }
    }

    fun refreshAudience() {
        val groupAt = checkNotNull(audienceAt)
        for (part in parts) {
            val group = groupAt(part.at)
            displays[part.key]?.audienceGroup = group
            if (part.label != null) displays["label-${part.key}"]?.audienceGroup = group
        }
    }

    private fun label(part: JobPart) {
        val at = OriginCharmsBench.inscription(part.at).inWorld(world)
        val label = renderer.spawnText(at, checkNotNull(part.label)).mount("label-${part.key}", part.at)
        label.brightness = ORIGIN_TEXT_LIGHT
        label.billboard = Display.Billboard.FIXED
        label.isShadowed = false
        label.backgroundColor = Color.fromARGB(0)
        label.transformation = Transformation(Vector3f(), Quaternionf(), Vector3f(OriginCharmsBench.INK_SCALE), Quaternionf())
    }

    private var previousAnchor: JobPoint? = null
    private var previousDuration = frameTicks

    fun show(frame: List<JobPart>) {
        val anchor = localPose?.anchor
        val rebase = previousAnchor != anchor
        val duration = localPose?.duration ?: frameTicks
        for (old in parts) {
            val next = frame.firstOrNull { it.key == old.key }
            if (next == null || next.block != old.block) displays.remove(old.key)?.remove()
            if (old.label != null && old.label != next?.label) displays.remove("label-${old.key}")?.remove()
        }
        for (part in frame) {
            val before = parts.firstOrNull { it.key == part.key }
            if (!rebase && duration == previousDuration && before == part) continue
            val bounds = if (part.block) blockBounds else null
            val display = displays[part.key] ?: run {
                val at = (anchor ?: bounds?.base ?: part.at).inWorld(world)
                val created = if (part.block) renderer.spawnBlock(at, part.material.createBlockData())
                    else renderer.spawnItem(at, part.stack())
                created.mount(part.key, part.at)
                if (bounds != null) {
                    created.displayWidth = bounds.size
                    created.displayHeight = bounds.size
                }
                created
            }
            if (before == null || before.block != part.block || previousDuration != duration) {
                display.interpolationDuration = duration
                display.teleportDuration = duration
            }
            if (before == null || before.block != part.block || before.worldLight != part.worldLight) {
                display.brightness = part.brightness
            }
            if (before != null && part.block == before.block) {
                if (rebase && anchor != null) display.teleport(anchor.inWorld(world))
                else if (anchor == null && bounds == null && before.at != part.at) display.teleport(part.at.inWorld(world))
                if (before.material != part.material || before.item != part.item) {
                    if (display is PacketItemDisplay) display.itemStack = part.stack()
                    if (display is PacketBlockDisplay) display.blockData = part.material.createBlockData()
                }
            }
            if (part.label != null) {
                if (before?.label != part.label) label(part)
                else if (before.at != part.at)
                    displays["label-${part.key}"]?.teleport(OriginCharmsBench.inscription(part.at).inWorld(world))
            }
            if (before == null || before.block != part.block || before.glow != part.glow ||
                before.focusTarget != part.focusTarget || before.target != part.target) {
                display.isGlowing = part.glow != null
                display.glowColorOverride = outline(part)
            }
            // With a shared anchor, even pure movement must update the local transform.
            if (!rebase && before != null && ((bounds == null && anchor == null) || before.at == part.at) &&
                part.width == before.width && part.height == before.height &&
                part.depth == before.depth && part.itemDepth == before.itemDepth &&
                part.pitch == before.pitch && part.yaw == before.yaw &&
                part.basePitch == before.basePitch && part.fixed == before.fixed && part.ground == before.ground) continue
            val depth = when {
                part.block -> part.depth.toFloat()
                part.ground -> part.width.toFloat()
                else -> part.itemDepth.toFloat()
            }
            val scale = Vector3f(part.width.toFloat(), part.height.toFloat(), depth)
            val rotation = part.rotation()
            val origin = Vector3f()
            if (part.block) {
                rotation.transform(origin.set(scale).mul(-.5f))
            } else if (display is PacketItemDisplay && (before == null || before.block ||
                    before.fixed != part.fixed || before.ground != part.ground)) {
                display.itemDisplayTransform = if (part.ground) ItemDisplay.ItemDisplayTransform.GROUND
                    else ItemDisplay.ItemDisplayTransform.FIXED
                display.billboard = if (part.fixed || part.ground) Display.Billboard.FIXED else Display.Billboard.CENTER
            }
            val base = anchor ?: bounds?.base
            if (base != null) {
                val offset = part.at - base
                origin.add(offset.x.toFloat(), offset.y.toFloat(), offset.z.toFloat())
            }
            display.transformation = Transformation(origin, rotation, scale, Quaternionf())
        }
        previousAnchor = anchor
        previousDuration = duration
        parts = frame
    }

    override fun close() {
        displays.values.forEach(PacketDisplay::remove)
        displays.clear()
        previousAnchor = null
        focused = null
        parts = emptyList()
    }
}
