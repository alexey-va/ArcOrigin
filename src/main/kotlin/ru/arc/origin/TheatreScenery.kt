package ru.arc.origin

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.TextDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/** Model coordinates are part centres, while a block display starts at its lower corner. */
internal fun TheatrePart.transform(): Transformation {
    val rotation = Quaternionf().rotateZ(roll.toFloat())
    val size = Vector3f(width.toFloat(), height.toFloat(), depth.toFloat())
    val origin = Vector3f(x.toFloat(), y.toFloat(), z.toFloat())
    if (!item) origin.sub(rotation.transform(Vector3f(size).mul(.5f)))
    return Transformation(origin, rotation, size, Quaternionf())
}

internal fun TheatreAnchor.point(world: World, up: Double = 0.0, forward: Double = 0.0): Location {
    val angle = Math.toRadians(yaw.toDouble())
    return Location(world, x - sin(angle) * forward, y + up, z + cos(angle) * forward, yaw, 0f)
}

/** One native click target per occupied site. All visible geometry is packet-only.
 * Stable keys keep the chassis static and interpolate just the moving props. */
internal class TheatreScenery(
    private val displays: PaperPacketDisplays,
    private val settings: TheatreSettings,
    val anchor: TheatreAnchor,
    val garden: Boolean? = null,
) : AutoCloseable {
    private class Piece(var part: TheatrePart, val display: PacketDisplay)
    private val pieces = mutableMapOf<String, Piece>()
    private var target: Interaction? = null
    private var sign: PacketTextDisplay? = null
    private var lastLabel: Component? = null
    private var pose: Int? = null
    val targetId: UUID? get() = target?.uniqueId
    val stage get() = garden == null
    val ready get() = target?.isValid == true
    val range = if (stage) settings.radius else minOf(16, settings.radius)

    fun open(world: World) {
        close()
        val point = anchor.point(world, forward = if (stage) .48 else 0.0)
        if (!world.isChunkLoaded(point.blockX shr 4, point.blockZ shr 4)) return
        target = world.spawn(point, Interaction::class.java) {
            it.isResponsive = true
            it.isPersistent = false
            it.isInvulnerable = true
            it.interactionHeight = if (stage) 2.85f else 1.5f
            it.interactionWidth = if (stage) 2.65f else .93f
        }
        val label = anchor.point(world, if (stage) 3.99 else 1.92, if (stage) .86 else 0.0)
        val text = displays.spawnText(label, Component.empty())
        sign = text
        text.billboard = Display.Billboard.VERTICAL
        text.alignment = TextDisplay.TextAlignment.CENTER
        text.backgroundColor = Color.fromARGB(94, 24, 16, 23)
        text.lineWidth = 224
        text.isShadowed = true
        text.isSeeThrough = false
        text.viewRange = (if (stage) 16 else 10) / 64f
        if (garden != null) render(world, theatreProp(garden))
    }

    fun label(value: Component) {
        if (value == lastLabel) return
        sign?.text(value)
        lastLabel = value
    }

    fun perform(world: World, seconds: Double?, wave: Boolean, garden: Boolean, supplied: Set<TheatreCraft>) {
        val mask = supplied.fold(if (wave) 16 else 0) { n, craft -> n or (1 shl craft.ordinal) }
        if (seconds == null && mask == pose) return
        pose = if (seconds == null) mask else null
        render(world, theatreModel(seconds, wave, garden, TheatreCraft.MEAL in supplied,
            TheatreCraft.HINGE in supplied, TheatreCraft.HORSE in supplied, TheatreCraft.CURTAIN in supplied))
    }

    private fun render(world: World, parts: List<TheatrePart>) {
        val keys = HashSet<String>(parts.size)
        val floor = anchor.point(world)
        for (part in parts) {
            keys += part.key
            val previous = pieces[part.key]
            if (previous?.part == part) continue
            if (previous != null && previous.part.material == part.material && previous.part.item == part.item) {
                previous.part = part
                update(previous.display, part)
                continue
            }
            previous?.display?.remove()
            val display = if (part.item) {
                displays.spawnItem(floor, ItemStack(part.material)).apply {
                    itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
                }
            } else displays.spawnBlock(floor, part.material.createBlockData())
            pieces[part.key] = Piece(part, display)
            display.viewRange = range / 64f
            display.displayWidth = if (stage) 6.5f else 1.4f
            display.displayHeight = if (stage) 4.7f else 2f
            display.interpolationDuration = settings.frameTicks.toInt()
            update(display, part)
        }
        pieces.entries.removeIf { (key, piece) ->
            if (key in keys) false else { piece.display.remove(); true }
        }
    }

    private fun update(display: PacketDisplay, part: TheatrePart) {
        display.brightness = part.light?.let { Display.Brightness(it, 15) }
        display.interpolationDelay = 0
        display.transformation = part.transform()
    }

    override fun close() {
        target?.remove()
        target = null
        sign?.remove()
        sign = null
        lastLabel = null
        pose = null
        pieces.values.forEach { it.display.remove() }
        pieces.clear()
    }
}
