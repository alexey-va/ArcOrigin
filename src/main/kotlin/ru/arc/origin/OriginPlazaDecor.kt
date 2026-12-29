package ru.arc.origin

import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PaperPacketDisplays
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** FIXED model origins, in blocks. Long light strings can span a gap without stretching their drop. */
internal data class OriginPlazaProp(
    val item: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val scale: Float,
    val scaleX: Float,
    val repair: Boolean,
    val scaleY: Float = scale,
    val dailyGift: Boolean = false,
    val viewRangeBlocks: Float? = null,
    val giftTree: OriginGiftTree? = if (dailyGift) OriginGiftTree.SANTA else null,
) {
    // The sign sits just outside the front of the repair model. Text and FIXED items
    // have opposite forward axes. TextDisplay positions the bottom of its two rows.
    fun signLocation(world: World?): Location {
        val angle = Math.toRadians(yaw.toDouble())
        val offset = scale * (0.35 / 3)
        return Location(world, x + sin(angle) * offset, y + scale * (0.8125 / 3),
            z - cos(angle) * offset, yaw + 180f, 0f)
    }

    companion object {
        fun read(source: Config, portal: OriginPortalAnchor): List<OriginPlazaProp> = buildList {
            val root = source.map<Any?>("plaza-decor", emptyMap())
            val winter = root["new-year"] as? Map<*, *>
            if (winter?.get("enabled") == true) {
                val rows = winter["props"] as? List<*>
                if (rows == null || rows.size > 192) warn("Origin plaza requires a list of at most 192 winter props")
                else rows.forEachIndexed { index, row ->
                    val prop = parse(row, repair = false)
                    if (prop == null) warn("Ignoring invalid Origin plaza prop #{}", index + 1) else add(prop)
                }
            }
            val repair = root["new-biomes-repair"] as? Map<*, *>
            if (repair?.get("enabled") == true && portal.id == OriginPortalId.SURVIVAL &&
                !portal.enabled && portal.worldName == GUILD_WORLD
            ) {
                val gate = parse(repair, repair = true)
                // Never leave a barrier advertising a former entrance after a portal move.
                if (gate != null && hypot(gate.x - portal.x, gate.z - portal.z) <= portal.entryWidth / 2 &&
                    abs(gate.y - portal.y) <= portal.entryHeight / 2
                ) add(gate) else warn("Skipping Origin repair screen: invalid model or displaced portal")
            }
        }

        private fun parse(raw: Any?, repair: Boolean): OriginPlazaProp? {
            val row = raw as? Map<*, *> ?: return null
            val item = (row["item"] as? String)?.takeIf { ':' in it } ?: return null
            fun number(key: String) = (row[key] as? Number)?.toDouble()?.takeIf(Double::isFinite)
            val scale = number("scale")?.takeIf { it in 0.05..12.0 }?.toFloat() ?: return null
            val scaleX = if ("scale-x" !in row) scale else
                number("scale-x")?.takeIf { !repair && it in 0.05..12.0 }?.toFloat() ?: return null
            val scaleY = if ("scale-y" !in row) scale else
                number("scale-y")?.takeIf { !repair && it in 0.05..12.0 }?.toFloat() ?: return null
            val gift = !repair && item == "arc_frost:presents"
            val stage = gift && row["daily-gift"] == true
            val tree = when {
                stage -> OriginGiftTree.SANTA
                gift && "gift-tree" in row -> OriginGiftTree.entries.find {
                    it != OriginGiftTree.SANTA && it.id == row["gift-tree"]
                } ?: return null
                else -> null
            }
            return OriginPlazaProp(
                item, number("x") ?: return null, number("y") ?: return null, number("z") ?: return null,
                number("yaw")?.takeIf { it in -360.0..360.0 }?.toFloat() ?: return null, scale, scaleX, repair, scaleY,
                stage,
                if (repair) null else number("view-range")?.takeIf { it in 1.0..64.0 }?.toFloat(),
                tree,
            )
        }
    }
}

private val WINTER_MODELS = setOf(
    "arc_frost:path_lantern", "arc_frost:wreath", "arc_frost:candy_cane",
    "arc_frost:stocking_pair", "arc_frost:bells",
)

// FIXED model extents in blocks, measured from the 8px model pivot. A horizontal
// radius covers every yaw, including strings stretched independently along X.
private data class PlazaBounds(val radius: Float, val below: Float, val above: Float)

private val PLAZA_BOUNDS = mapOf(
    "arc_frost:fir_tree" to PlazaBounds(1f, 0.5f, 1.5f),
    "arc_frost:garland" to PlazaBounds(1.02f, 0.4f, 0.05f),
    "arc_frost:garland_long" to PlazaBounds(1.02f, 0.3f, 0.05f),
    "arc_frost:lamp_post" to PlazaBounds(0.25f, 0.5f, 1.5f),
    "arc_frost:presents" to PlazaBounds(1.125f, 0.5f, 0.55f),
    "arc_frost:path_lantern" to PlazaBounds(0.5f, 0f, 1.5f),
    "arc_frost:candy_cane" to PlazaBounds(0.7f, 0f, 1.5f),
    "arc_frost:wreath" to PlazaBounds(0.75f, 1.25f, 0f),
    "arc_frost:stocking_pair" to PlazaBounds(0.8f, 1f, 0f),
    "arc_frost:bells" to PlazaBounds(0.7f, 0.85f, 0f),
)

/** Only owns its handles on the shared prop renderer. Never edits the map or loads chunks. */
internal class OriginPlazaDecor {
    private val handles = mutableListOf<PacketDisplay>()
    var santa: OriginSantaScene? = null
        private set
    val size get() = handles.size + (santa?.size ?: 0)

    fun show(
        world: World,
        props: List<OriginPlazaProp>,
        renderer: () -> PaperPacketDisplays,
        settings: OriginSantaSettings? = null,
        resolve: (String) -> ItemStack? = { CustomStack.getInstance(it)?.itemStack },
    ) {
        clear()
        if (world.name != GUILD_WORLD || props.isEmpty()) return
        try {
            val items = props.distinctBy { it.item }.associate {
                it.item to if (it.item in WINTER_MODELS) originModel(it.item) else resolve(it.item)
            }
            val missing = items.filterValues { it == null }.keys
            if (missing.isNotEmpty()) warn("Origin plaza waiting for ItemsAdder models: {}", missing.joinToString())
            val displays = renderer()
            if (settings != null && settings.actor in props && settings.presents in props &&
                items[settings.presents.item] != null && items[settings.actor.item] != null
            ) {
                val scene = OriginSantaScene(world, settings, displays)
                try {
                    scene.open()
                    santa = scene
                } catch (failure: Exception) {
                    scene.close()
                    warn("Origin Santa scene unavailable, using static model: {}", failure.message ?: failure.javaClass.simpleName)
                }
            }
            for (prop in props) {
                if (santa != null && prop == settings?.actor) continue
                val stack = items[prop.item] ?: continue
                val fir = !prop.repair && prop.item == "arc_frost:fir_tree"
                // Native bounds start at the feet. Move only the anchor and compensate
                // in the transform so the mesh and the parcel interaction stay aligned.
                val bounds = if (prop.repair) null else PLAZA_BOUNDS[prop.item]
                val lift = if (bounds == null) 0f else bounds.below * prop.scaleY + 0.125f
                val at = Location(world, prop.x, prop.y - lift, prop.z)
                val model = displays.spawnItem(at, stack).also(handles::add).apply {
                    itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
                    brightness = when {
                        prop.item == "arc_frost:ded_moroz" -> null
                        prop.item == "arc_frost:path_lantern" || (santa != null && prop.giftTree != null) -> Display.Brightness(14, 15)
                        else -> Display.Brightness(11, 15)
                    }
                    viewRange = (prop.viewRangeBlocks ?: if (fir) 36f else 64f) / 64f
                    if (bounds != null) {
                        displayWidth = 2f * bounds.radius * maxOf(prop.scaleX, prop.scale)
                        displayHeight = (bounds.below + bounds.above) * prop.scaleY + 0.25f
                    }
                    // Use the full angle instead of quantized packet yaw at cable joints.
                    transformation = Transformation(Vector3f(0f, lift, 0f), Quaternionf().rotateY(-Math.toRadians(prop.yaw.toDouble()).toFloat()),
                        Vector3f(prop.scaleX, prop.scaleY, prop.scale), Quaternionf())
                }
                if (prop.giftTree != null) santa?.bindParcel(prop, model, at, stack)
                if (prop.repair) {
                    val sign = Component.text(OriginPortalId.SURVIVAL.defaultLabel, NamedTextColor.WHITE)
                        .appendNewline().append(Component.text("Идёт ремонт", NamedTextColor.GOLD, TextDecoration.BOLD))
                    displays.spawnText(prop.signLocation(world), sign).also(handles::add).apply {
                        brightness = ORIGIN_TEXT_LIGHT
                        isShadowed = true
                        backgroundColor = Color.fromARGB(0)
                        viewRange = 1f
                        transformation = Transformation(Vector3f(), Quaternionf(), Vector3f(prop.scale * 0.52f), Quaternionf())
                    }
                }
            }
            info("Origin plaza: {} displays, {} missing models", size, missing.size)
        } catch (failure: Exception) {
            clear()
            warn("Origin plaza decorations unavailable: {}", failure.message ?: failure.javaClass.simpleName)
        }
    }

    fun tick(tick: Int) = santa?.tick(tick)

    fun leave(player: Player) = santa?.leave(player.uniqueId)

    fun clear() {
        santa?.close()
        santa = null
        handles.forEach(PacketDisplay::remove)
        handles.clear()
    }
}

/** Keep the optional provider event out of the main listener when ItemsAdder is absent. */
internal class OriginPlazaModelListener(private val refresh: () -> Unit) : Listener {
    @EventHandler
    fun onLoaded(@Suppress("UNUSED_PARAMETER") event: ItemsAdderLoadDataEvent) = refresh()
}
