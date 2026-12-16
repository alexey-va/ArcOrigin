package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PaperPacketDisplays

internal enum class PillorySurface { SHIRT, HEAD, SLEEVE }

internal data class PilloryStain(
    val surface: PillorySurface,
    val worn: List<OriginWorkshopWorkpiecePiece>,
    val fixed: List<OriginWorkshopWorkpiecePiece> = emptyList(),
)

/** Geometry in limb coordinates. The two colours occupy different patches even at full coverage. */
internal fun originPilloryStain(kind: PilloryKind, item: PilloryThrow, index: Int): PilloryStain {
    val tomato = item == PilloryThrow.TOMATO
    val side = if (tomato) -1 else 1
    val base = if (tomato) Material.RED_CONCRETE else Material.BROWN_CONCRETE
    val edge = if (tomato) Material.RED_WOOL else Material.PACKED_MUD
    val fleck = if (tomato) Material.MOSS_BLOCK else Material.HAY_BLOCK
    fun pixel(mat: Material, x: Double, y: Double, z: Double, w: Float, h: Float, d: Float) =
        OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(side * x, y, z), OriginWorkshopGamePartSize(w, h, d), mat)
    return when (index) {
        0 -> {
            // The stocks cover the upper chest. Show the spill just below the lower board.
            val low = kind == PilloryKind.STOCKS
            val y = (if (low) -.327 else -.146) - if (tomato) .0 else .069
            val (rail, front) = when (kind) {
                PilloryKind.STOCKS -> (if (tomato) 1.24 else 1.303) to .262
                PilloryKind.CAGE -> .974 to .909
                PilloryKind.HANGING -> 1.981 to .8865
            }
            val worn = if (tomato) listOf(
                pixel(base, .104, y, .133, .145f, .113f, .044f),
                pixel(edge, .171, y + .038, .134, .084f, .046f, .052f),
                pixel(base, .076, y - .08, .132, .041f, .104f, .037f),
                pixel(fleck, .12, y + .04, .155, .057f, .028f, .017f),
                pixel(edge, .195, y - .07, .133, .045f, .041f, .04f),
            ) else listOf(
                pixel(base, .103, y - .012, .133, .099f, .117f, .044f),
                pixel(edge, .168, y + .017, .134, .07f, .083f, .052f),
                pixel(base, .045, y + .013, .132, .045f, .056f, .037f),
                pixel(fleck, .102, y + .022, .155, .057f, .024f, .017f),
                pixel(edge, .156, y - .099, .133, .044f, .047f, .04f),
            )
            val x = if (tomato) .279 else if (low) .423 else .218
            PilloryStain(PillorySurface.SHIRT, worn, listOf(
                pixel(if (tomato) edge else base, x, rail, front + .009, .126f, .063f, .027f),
                pixel(if (tomato) base else edge, x - .032, rail - .041, front + .013, .051f,
                    if (tomato) .089f else .045f, .031f),
            ))
        }
        1 -> {
            // Lateral hairline and lower cheek, with a wrap around the side. Never cross the eyes.
            PilloryStain(PillorySurface.HEAD, if (tomato) listOf(
                pixel(base, .175, .392, .252, .124f, .059f, .058f),
                pixel(edge, .207, .35, .249, .055f, .065f, .054f),
                pixel(base, .249, .392, .201, .056f, .052f, .084f),
                pixel(fleck, .16, .412, .281, .045f, .022f, .014f),
            ) else listOf(
                pixel(base, .201, .097, .252, .074f, .078f, .058f),
                pixel(edge, .179, .046, .249, .043f, .052f, .054f),
                pixel(base, .249, .119, .181, .056f, .074f, .135f),
                pixel(fleck, .222, .117, .281, .023f, .028f, .014f),
            ))
        }
        else -> {
            val y = if (kind == PilloryKind.STOCKS) -.204 else if (tomato) -.069 else -.122
            PilloryStain(PillorySurface.SLEEVE, if (tomato) listOf(
                pixel(edge, .342, y, .133, .136f, .073f, .048f),
                pixel(base, .32, y - .04, .133, .066f, .082f, .056f),
                pixel(base, .385, y + .035, .132, .04f, .058f, .037f),
            ) else listOf(
                pixel(base, .369, y - .025, .133, .073f, .099f, .048f),
                pixel(edge, .318, y + .006, .133, .064f, .057f, .056f),
                pixel(base, .284, y + .061, .132, .038f, .037f, .037f),
            ))
        }
    }
}

/** Vanilla 26.1.2 AvatarRenderer scales humanoid texels by 15/16 before posing the limbs. */
internal data class PilloryPose(
    val bodyYaw: Float, val headYaw: Float, val pitch: Float, val crouching: Boolean, val seated: Boolean,
    val helmet: Boolean = false, val chestplate: Boolean = false,
) {
    fun on(surface: PillorySurface, item: PilloryThrow = PilloryThrow.TOMATO): OriginWorkshopCarryPose {
        val head = surface == PillorySurface.HEAD
        val sleeve = surface == PillorySurface.SLEEVE
        val texel = .9375 / 16
        val pivot = .9375 * 1.501 - if (sleeve) 2 * texel else .0
        val drop = if (crouching) .125 + (if (head) 4.2 else 3.2) * texel else .0
        val yaw = Math.toRadians(-(if (head) headYaw else bodyYaw).toDouble()).toFloat()
        val tilt = when {
            head -> Math.toRadians(pitch.toDouble()).toFloat()
            seated && sleeve -> -.62831855f
            crouching -> if (sleeve) .4f else .5f
            else -> 0f
        }
        // Shift the whole patch in limb space, including its wrap over the side of the helmet.
        val turn = Quaternionf().rotationYXZ(yaw, tilt, 0f)
        val offset = when {
            head && helmet -> Vector3f(if (item == PilloryThrow.TOMATO) -.041f else .041f, 0f, .038f)
            !head && chestplate -> Vector3f(0f, 0f, .045f)
            else -> Vector3f()
        }
        turn.transform(offset)
        return OriginWorkshopCarryPose(OriginWorkshopPoint(offset.x.toDouble(), pivot - drop + offset.y, offset.z.toDouble()), turn)
    }
}

/** A hit adds a bounded set of passengers. The small spill on the rail stays in the frame's space. */
internal class OriginPilloryStains(
    private val renderer: PaperPacketDisplays,
    private val kind: PilloryKind,
    private val feet: Location,
    private val player: Player,
) : AutoCloseable {
    private class Mark(
        val item: PilloryThrow,
        val surface: PillorySurface,
        val worn: OriginWorkshopProp,
        val fixed: OriginWorkshopProp?,
    )

    private val marks = mutableListOf<Mark>()
    private var last: PilloryPose? = null
    private var lastHeight = 0.0

    private fun pose(): PilloryPose {
        val gear = player.inventory
        val helmet: ItemStack? = gear.helmet
        val chestplate: ItemStack? = gear.chestplate
        return PilloryPose(player.bodyYaw, player.yaw, player.pitch,
            kind == PilloryKind.CAGE && player.pose == Pose.SNEAKING, kind == PilloryKind.HANGING,
            helmet != null && Tag.ITEMS_HEAD_ARMOR.isTagged(helmet.type),
            chestplate != null && Tag.ITEMS_CHEST_ARMOR.isTagged(chestplate.type))
    }

    fun add(item: PilloryThrow): List<PilloryThrow>? {
        val index = marks.count { it.item == item }
        if (index >= 3) return null
        val stain = originPilloryStain(kind, item, index)
        val pending = mutableListOf<PacketDisplay>()
        fun prop(parts: List<OriginWorkshopWorkpiecePiece>) =
            OriginWorkshopProp(renderer, feet, parts, onSpawn = { pending.add(it) })
        try {
            val worn = prop(stain.worn)
            // First-person cameras should never see the inside of a stain while looking down.
            pending.forEach { it.hideFrom(player.uniqueId) }
            val current = pose()
            worn.carry(player, current.on(stain.surface, item))
            if (marks.isEmpty()) {
                last = current
                lastHeight = player.height
            }
            val fixed = if (stain.fixed.isEmpty()) null else prop(stain.fixed).also {
                it.place(feet, Quaternionf().rotationY(-Math.toRadians(feet.yaw.toDouble()).toFloat()))
            }
            pending.forEach {
                // A passenger is anchored above the head. Its transformed surface can be well below it.
                it.displayWidth = 0f
                it.displayHeight = 0f
                it.viewRange = 14f / 64f
                it.brightness = Display.Brightness(15, 15)
                it.pauseWhenNotObserved = false
            }
            marks += Mark(item, stain.surface, worn, fixed)
        } catch (failure: Exception) {
            pending.forEach(PacketDisplay::remove)
            throw failure
        }
        return marks.map { it.item }
    }

    fun tick() {
        if (marks.isEmpty()) return
        val pose = pose()
        val before = last
        // The native passenger anchor can change one tick after the sneak input.
        val height = player.height
        if (pose == before && height == lastHeight) return
        for (mark in marks) {
            val next = pose.on(mark.surface, mark.item)
            if (height != lastHeight || next != before?.on(mark.surface, mark.item)) mark.worn.carry(player, next)
        }
        last = pose
        lastHeight = height
    }

    override fun close() {
        marks.forEach { it.worn.remove(); it.fixed?.remove() }
        marks.clear()
    }
}
