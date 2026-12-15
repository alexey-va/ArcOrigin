package ru.arc.origin

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.util.TextUtils
import java.util.UUID

internal fun CharmPoint.inWorld(world: World) = Location(world, x, y, z)
internal fun Location.charmPoint() = CharmPoint(x, y, z)
internal fun OriginCharmsLayout.line(key: String, n: Int = 0) = TextUtils.mm(text.getValue(key).replace("{n}", n.toString()))

/** The entrance and each private shift borrow the plugin's renderer. No native hitboxes or items. */
internal class OriginCharmsScene(
    private val renderer: PaperPacketDisplays,
    private val world: World,
    private val layout: OriginCharmsLayout,
    private val viewer: UUID?,
) : AutoCloseable {
    private val displays = mutableMapOf<String, PacketDisplay>()
    private var audience: PacketDisplayAudienceGroup? = null
    private var label: PacketTextDisplay? = null
    var parts = emptyList<CharmPart>()
        private set

    fun entrance(visible: (Player) -> Boolean) {
        check(viewer == null && audience == null)
        audience = renderer.createAudienceGroup(visible)
        show(listOf(layout.bottlePart()))
        val caption = layout.line("name").append(Component.newline()).append(layout.line("start"))
        val text = renderer.spawnText(layout.bottle.offset(dy = layout.labelHeight).inWorld(world), caption)
        label = text
        text.audienceGroup = audience
        text.billboard = Display.Billboard.VERTICAL
        text.isShadowed = true
        text.backgroundColor = Color.fromARGB(160, 30, 18, 40)
        text.lineWidth = 210
        text.viewRange = 14f / 64f
        text.transformation = Transformation(Vector3f(), Quaternionf(), Vector3f(.56f), Quaternionf())
    }

    fun show(frame: List<CharmPart>) {
        for (old in parts) {
            if (frame.none { it.key == old.key }) displays.remove(old.key)?.remove()
        }
        for (part in frame) {
            val before = parts.firstOrNull { it.key == part.key }
            if (before == part) continue
            val at = part.at.inWorld(world)
            val display = displays[part.key] ?: run {
                val created = if (part.depth > 0) renderer.spawnBlock(at, part.material.createBlockData())
                    else renderer.spawnItem(at, ItemStack(part.material))
                displays[part.key] = created
                if (viewer == null) created.audienceGroup = checkNotNull(audience) else {
                    created.isVisibleByDefault = false
                    created.showTo(viewer)
                }
                if (created is PacketItemDisplay) {
                    created.billboard = Display.Billboard.CENTER
                    created.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
                }
                created.brightness = Display.Brightness(15, 15)
                created.teleportDuration = layout.frame
                created.interpolationDuration = layout.frame
                created.viewRange = 14f / 64f
                created
            }
            if (before != null && before.at != part.at) display.teleport(at)
            if (before == null || before.glow != part.glow) {
                display.isGlowing = part.glow != null
                display.glowColorOverride = part.glow?.let(Color::fromRGB)
            }
            val size = Vector3f(part.width.toFloat(), part.height.toFloat(), if (part.depth > 0) part.depth.toFloat() else 1f)
            val rotation = Quaternionf()
            val origin = Vector3f()
            if (part.depth > 0) {
                rotation.rotateY(part.angle.toFloat())
                rotation.transform(origin.set(size).mul(-.5f))
            } else rotation.rotateZ(part.angle.toFloat())
            display.transformation = Transformation(origin, rotation, size, Quaternionf())
        }
        parts = frame
    }

    override fun close() {
        audience?.close()
        audience = null
        label?.remove()
        label = null
        displays.values.forEach(PacketDisplay::remove)
        displays.clear()
        parts = emptyList()
    }
}
