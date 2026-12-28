package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

internal enum class PillorySurface { SHIRT, HEAD, SLEEVE, FOREARM, FACE, HAIR, BACK, RIGHT_LEG, LEFT_LEG }

internal fun PilloryThrow.stainLimit(): Int = when (this) {
    PilloryThrow.MANURE -> 12
    PilloryThrow.TOMATO -> 6
}

internal data class PilloryStain(
    val surface: PillorySurface,
    val worn: List<OriginWorkshopWorkpiecePiece>,
    val fixed: List<OriginWorkshopWorkpiecePiece> = emptyList(),
)

/** In limb space. Later splashes spread underneath the first flecks, without replacing them. */
internal fun originPilloryStain(kind: PilloryKind?, item: PilloryThrow, index: Int): PilloryStain {
    require(index in 0 until item.stainLimit())
    val tomato = item == PilloryThrow.TOMATO
    val seated = kind?.mounted == true
    // The exposed forearms below the stocks sit inside the iron cuffs, even in a chestplate.
    val arm = if (kind == PilloryKind.STOCKS) PillorySurface.FOREARM else PillorySurface.SLEEVE
    val side = if (tomato) -1 else 1
    val base = if (tomato) Material.RED_CONCRETE else Material.BROWN_CONCRETE
    val edge = if (tomato) Material.RED_WOOL else Material.PACKED_MUD
    val fleck = if (tomato) Material.MOSS_BLOCK else Material.HAY_BLOCK
    fun pixel(mat: Material, x: Double, y: Double, z: Double, w: Float, h: Float, d: Float) =
        OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(side * x, y, z), OriginWorkshopGamePartSize(w, h, d), mat)
    fun patch(surface: PillorySurface, vararg pieces: OriginWorkshopWorkpiecePiece) =
        PilloryStain(surface, pieces.toList())
    val soil = Material.SOUL_SOIL
    return when (index) {
        0 -> {
            // The stocks cover the upper chest. Show the spill just below the lower board.
            val low = kind == PilloryKind.STOCKS
            val y = (if (low) -.327 else -.146) - if (tomato) .0 else .069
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
            val (rail, front) = when (kind) {
                PilloryKind.STOCKS -> (if (tomato) 1.24 else 1.303) to .262
                PilloryKind.CAGE -> .974 to .909
                PilloryKind.HANGING -> 1.981 to .8865
                PilloryKind.DUNK, PilloryKind.SPIN, null -> return PilloryStain(PillorySurface.SHIRT, worn)
            }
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
                pixel(base, .175, .418, .252, .124f, .050f, .058f),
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
        2 -> {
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
        3 -> if (tomato) patch(PillorySurface.RIGHT_LEG,
            pixel(base, .031, -.232, .157, .139f, .113f, .081f),
            pixel(edge, -.008, -.317, .158, .047f, .117f, .088f),
        ) else patch(PillorySurface.SHIRT,
            pixel(soil, -.042, -.255, .12, .369f, .384f, .041f),
            pixel(base, .104, -.376, .124, .235f, .393f, .041f),
            pixel(edge, -.098, -.471, .1315, .171f, .247f, .033f),
            pixel(base, -.144, -.598, .131, .053f, .144f, .047f),
        )
        4 -> if (tomato) patch(arm,
            pixel(edge, -.347, -.511, .139, .144f, .075f, .065f),
            pixel(base, -.302, -.535, .14, .068f, .092f, .073f),
        ) else patch(PillorySurface.FACE,
            pixel(soil, -.018, .423, .248, .421f, .088f, .046f),
            pixel(base, .131, .381, .253, .199f, .16f, .064f),
            pixel(edge, .078, .322, .252, .063f, .108f, .076f),
            pixel(fleck, .146, .425, .284, .088f, .026f, .019f),
        )
        // A single thick block can wrap the forearm or shin and be visible on both sides.
        5 -> if (tomato) patch(PillorySurface.LEFT_LEG,
            pixel(base, -.039, -.489, .156, .123f, .108f, .089f),
            pixel(edge, .012, -.436, .155, .074f, .063f, .1f),
        ) else patch(arm,
            pixel(base, -.318, -.228, .0, .166f, .528f, .292f),
            pixel(soil, -.425, -.178, -.002, .137f, .402f, .282f),
            pixel(edge, -.362, -.461, .003, .127f, .213f, .311f),
        )
        // On a seated player the soles face the crowd. Continue each splash around the toe.
        6 -> patch(PillorySurface.LEFT_LEG,
            pixel(base, -.01, -.239, .0, .203f, .378f, .313f),
            pixel(soil, .083, -.367, .0, .147f, .328f, .332f),
            pixel(edge, .02, if (seated) -.609 else -.558, .001, .155f, if (seated) .335f else .233f, .374f),
        )
        7 -> patch(PillorySurface.BACK,
            pixel(soil, .037, -.253, -.124, .383f, .417f, .048f),
            pixel(base, -.115, -.38, -.13, .229f, .434f, .052f),
            pixel(edge, .063, -.514, -.135, .111f, .296f, .058f),
        )
        8 -> patch(arm,
            pixel(soil, .333, -.247, .0, .178f, .545f, .28f),
            pixel(base, .412, -.148, -.002, .169f, .399f, .301f),
            pixel(edge, .305, -.294, .1225, .071f, .21f, .057f),
        )
        9 -> patch(PillorySurface.RIGHT_LEG,
            pixel(soil, .012, -.283, .0, .193f, .456f, .319f),
            pixel(edge, -.085, -.217, -.001, .144f, .296f, .332f),
            pixel(base, -.031, if (seated) -.591 else -.527, .0, .179f, if (seated) .362f else .234f, .379f),
        )
        10 -> patch(PillorySurface.HAIR,
            pixel(soil, -.036, .273, -.241, .423f, .359f, .132f),
            pixel(base, .224, .315, -.058, .162f, .266f, .479f),
            pixel(edge, -.233, .276, .018, .133f, .362f, .408f),
            pixel(base, -.262, .159, .151, .089f, .173f, .165f),
        )
        else -> patch(PillorySurface.FACE,
            pixel(base, -.101, .097, .249, .261f, .113f, .05f),
            pixel(soil, .065, .023, .252, .202f, .048f, .04f),
            pixel(edge, -.159, .062, .253, .071f, .123f, .066f),
        )
    }
}

/** Vanilla 26.1.2 AvatarRenderer scales humanoid texels by 15/16 before posing the limbs. */
internal data class PilloryPose(
    val bodyYaw: Float, val headYaw: Float, val pitch: Float, val crouching: Boolean, val seated: Boolean,
    val helmet: Boolean = false, val chestplate: Boolean = false,
) {
    fun on(surface: PillorySurface, item: PilloryThrow = PilloryThrow.TOMATO): OriginWorkshopCarryPose {
        val head = surface == PillorySurface.HEAD || surface == PillorySurface.FACE || surface == PillorySurface.HAIR
        val sleeve = surface == PillorySurface.SLEEVE || surface == PillorySurface.FOREARM
        val texel = .9375 / 16
        val yaw = Math.toRadians(-(if (head) headYaw else bodyYaw).toDouble()).toFloat()
        if (surface == PillorySurface.RIGHT_LEG || surface == PillorySurface.LEFT_LEG) {
            // HumanoidModel rotates each leg about its own hip, after moving the hips back on sneak.
            val side = if (surface == PillorySurface.LEFT_LEG) 1f else -1f
            val turn = Quaternionf().rotationY(yaw)
            val hip = turn.transform(Vector3f(side * 1.9f, 0f, if (crouching) -4f else 0f))
            val height = .9375 * 1.501 - 12 * texel - if (crouching) .125 else .0
            if (seated) turn.rotateZYX(side * .07853982f, side * .31415927f, -1.4137167f)
            return OriginWorkshopCarryPose(OriginWorkshopPoint(hip.x * texel, height, hip.z * texel), turn)
        }
        val pivot = .9375 * 1.501 - if (sleeve) 2 * texel else .0
        val drop = if (crouching) .125 + (if (head) 4.2 else 3.2) * texel else .0
        val tilt = when {
            head -> Math.toRadians(pitch.toDouble()).toFloat()
            seated && sleeve -> -.62831855f
            crouching -> if (sleeve) .4f else .5f
            else -> 0f
        }
        // Shift the whole patch in limb space, including its wrap over the side of the helmet.
        val turn = Quaternionf().rotationYXZ(yaw, tilt, 0f)
        val offset = when {
            helmet && surface == PillorySurface.HEAD -> Vector3f(if (item == PilloryThrow.TOMATO) -.041f else .041f, 0f, .038f)
            helmet && surface == PillorySurface.FACE -> Vector3f(0f, 0f, .038f)
            chestplate && surface == PillorySurface.BACK -> Vector3f(0f, 0f, -.045f)
            chestplate && (surface == PillorySurface.SLEEVE || surface == PillorySurface.SHIRT) -> Vector3f(0f, 0f, .045f)
            else -> Vector3f()
        }
        turn.transform(offset)
        return OriginWorkshopCarryPose(OriginWorkshopPoint(offset.x.toDouble(), pivot - drop + offset.y, offset.z.toDouble()), turn)
    }
}

/** F5 shares the connection. Test each real cuboid against the wearer's useful view in camera space. */
internal class PillorySight(eyeHeight: Double, intoView: Quaternionf, limb: OriginWorkshopCarryPose) {
    private val view = Matrix4f().rotation(intoView)
        .translate(limb.center.x.toFloat(), (limb.center.y - eyeHeight).toFloat(), limb.center.z.toFloat())
        .rotate(limb.rotation)
    private val low = Vector3f()
    private val high = Vector3f()

    fun coversAim(piece: OriginWorkshopWorkpiecePiece, hidden: Boolean): Boolean {
        val x = piece.center.x.toFloat()
        val y = piece.center.y.toFloat()
        val z = piece.center.z.toFloat()
        val w = piece.size.x / 2f
        val h = piece.size.y / 2f
        val d = piece.size.z / 2f
        view.transformAab(x - w, y - h, z - d, x + w, y + h, z + d, low, high)
        if (high.z <= .05f) return false
        // A broad patch can fill the screen without crossing the exact aim ray. Small flecks can stay closer.
        // At 70° vertical FOV these openings span 83% and 57% of the screen height respectively.
        val broad = (high.x - low.x) * (high.y - low.y) > .03f * high.z * high.z
        val depth = high.z * if (hidden) 1.04f else 1f
        val side = depth * if (broad) 1.10f else .60f
        val top = depth * if (broad) .58f else .40f
        return low.x < side && high.x > -side && low.y < top && high.y > -top
    }
}

/** A hit adds a bounded set of passengers. The small spill on the rail stays in the frame's space. */
internal class OriginPilloryStains(
    private val renderer: PaperPacketDisplays,
    private val kind: PilloryKind?,
    private val feet: Location,
    private val player: Player,
    private val audience: PacketDisplayAudienceGroup? = null,
) : AutoCloseable {
    private class Mark(
        val item: PilloryThrow,
        val surface: PillorySurface,
        val worn: OriginWorkshopProp,
        val fixed: OriginWorkshopProp?,
    ) {
        private val hidden = BooleanArray(worn.pieces.size)

        fun protectAim(id: UUID, sight: PillorySight) {
            worn.pieces.forEachIndexed { index, piece ->
                val mask = sight.coversAim(piece.geometry, hidden[index])
                if (mask != hidden[index]) {
                    if (mask) piece.display?.hideFrom(id) else piece.display?.showTo(id)
                    hidden[index] = mask
                }
            }
        }
    }

    private val marks = mutableListOf<Mark>()
    private var last: PilloryPose? = null
    private var lastHeight = 0.0
    private var lastEye = 0.0

    private fun pose(): PilloryPose {
        val gear = player.inventory
        val helmet: ItemStack? = gear.helmet
        val chestplate: ItemStack? = gear.chestplate
        return PilloryPose(player.bodyYaw, player.yaw, player.pitch,
            (kind == null || kind == PilloryKind.CAGE) && player.pose == Pose.SNEAKING,
            kind?.mounted ?: player.isInsideVehicle,
            helmet != null && Tag.ITEMS_HEAD_ARMOR.isTagged(helmet.type),
            chestplate != null && Tag.ITEMS_CHEST_ARMOR.isTagged(chestplate.type))
    }

    fun add(item: PilloryThrow): List<PilloryThrow>? {
        val index = marks.count { it.item == item }
        if (index >= item.stainLimit()) return null
        val stain = originPilloryStain(kind, item, index)
        val pending = mutableListOf<PacketDisplay>()
        fun prop(parts: List<OriginWorkshopWorkpiecePiece>) =
            OriginWorkshopProp(renderer, feet, parts, onSpawn = { pending.add(it) })
        try {
            val worn = prop(stain.worn)
            val current = pose()
            val limb = current.on(stain.surface, item)
            worn.carry(player, limb)
            if (marks.isEmpty()) {
                last = current
                lastHeight = player.height
                lastEye = player.eyeHeight
            }
            val fixed = if (stain.fixed.isEmpty()) null else prop(stain.fixed).also {
                it.place(feet, Quaternionf().rotationY(-Math.toRadians(feet.yaw.toDouble()).toFloat()))
            }
            pending.forEach {
                // A passenger is anchored above the head. Its transformed surface can be well below it.
                it.displayWidth = 0f
                it.displayHeight = 0f
                it.viewRange = PILLORY_VIEW_RANGE
                it.brightness = Display.Brightness(15, 15)
                it.pauseWhenNotObserved = false
            }
            // Only the rail belongs to the fixture. The worn layer follows the native carrier.
            if (audience != null) fixed?.displays()?.forEach { display ->
                display.audienceGroup = audience
                display.viewRange = PLAZA_PART_RANGE
            }
            val mark = Mark(item, stain.surface, worn, fixed)
            mark.protectAim(player.uniqueId, PillorySight(player.eyeHeight, current.intoView(), limb))
            marks += mark
        } catch (failure: Exception) {
            pending.forEach(PacketDisplay::remove)
            throw failure
        }
        return snapshot()
    }

    fun snapshot(): List<PilloryThrow> = buildList(marks.size) { marks.mapTo(this) { it.item } }

    private fun PilloryPose.intoView() = on(PillorySurface.HEAD).rotation.conjugate()

    fun tick() {
        if (marks.isEmpty()) return
        val pose = pose()
        val before = last
        // The native passenger anchor can change one tick after the sneak input.
        val height = player.height
        val eye = player.eyeHeight
        if (pose == before && height == lastHeight && eye == lastEye) return
        val intoView = pose.intoView()
        for (mark in marks) {
            val next = pose.on(mark.surface, mark.item)
            val previous = before?.on(mark.surface, mark.item)
            if (height != lastHeight || next != previous) mark.worn.carry(player, next, next.wornInterpolation(previous))
            // Turning the head can reveal a stationary patch on the shirt without moving that patch.
            mark.protectAim(player.uniqueId, PillorySight(eye, intoView, next))
        }
        last = pose
        lastHeight = height
        lastEye = eye
    }

    override fun close() {
        marks.forEach { it.worn.remove(); it.fixed?.remove() }
        marks.clear()
    }
}
