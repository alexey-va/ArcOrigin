package ru.arc.origin

import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.hypot
import kotlin.math.sin

/** Boxes are centred on the authored stand, with the bottom at floor level. */
internal data class AuctionStandLayer(val material: Material, val bottom: Float, val width: Float, val height: Float) {
    fun pose() = Transformation(
        Vector3f(-width / 2f, bottom, -width / 2f), Quaternionf(), Vector3f(width, height, width), Quaternionf(),
    )
}

internal enum class AuctionStand(
    foot: Material,
    body: Material,
    top: Material,
    width: Float,
    waist: Float,
) {
    FURNITURE(Material.DARK_OAK_PLANKS, Material.STRIPPED_SPRUCE_WOOD, Material.OAK_PLANKS, 1.80f, 1.64f),
    GEAR(Material.POLISHED_BLACKSTONE, Material.CUT_COPPER, Material.RED_WOOL, 1.38f, 1.10f),
    BLOCK(Material.POLISHED_DEEPSLATE, Material.STONE_BRICKS, Material.SMOOTH_STONE, 1.58f, 1.42f),
    ITEM(Material.DARK_OAK_PLANKS, Material.EXPOSED_CUT_COPPER, Material.DARK_PRISMARINE, 1.32f, .84f);

    val layers = listOf(
        AuctionStandLayer(foot, 0f, width, .12f),
        AuctionStandLayer(body, .12f, waist, .40f),
        AuctionStandLayer(top, .52f, width, .10f),
    )
    // Vertical billboarding turns the offset and card together, clear of the furthest corner.
    val card = Transformation(Vector3f(0f, 0f, width * .71f + .035f), Quaternionf(), Vector3f(.55f), Quaternionf())

    companion object {
        const val TOP = .62f
    }
}

internal data class AuctionLotView(
    val stand: AuctionStand,
    val furniture: OriginWorkshopRewardBounds? = null,
    val slot: EquipmentSlot? = null,
) {
    val hint get() = when (stand) {
        AuctionStand.GEAR -> "try-on"
        AuctionStand.FURNITURE -> "life-size"
        else -> "inspect"
    }

    private val miniature = furniture?.let {
        minOf(.76, 1.48 / hypot(it.width, it.depth), 1.45 / it.height).toFloat()
    }

    /** NONE uses the same native model-space bounds as the workshop. Rotate about the mesh, not the item root. */
    fun pose(angle: Float, inspecting: Boolean): Transformation {
        val turn = if (inspecting && stand == AuctionStand.FURNITURE) Quaternionf() else Quaternionf().rotateY(angle)
        if (stand == AuctionStand.FURNITURE) {
            // Unmeasured IA furniture keeps its own pivot and the ordinary model floor (y=0 of 16).
            val scale = if (inspecting) 1f else miniature ?: .34f
            val offset = if (furniture == null) Vector3f(0f, .5f, 0f) else Vector3f(
                (-(furniture.min.x + furniture.max.x) * .5).toFloat(), -furniture.min.y.toFloat(),
                (-(furniture.min.z + furniture.max.z) * .5).toFloat(),
            )
            // Full-size pieces replace the private viewer's entire stand. Wide legs rest on the real floor.
            offset.mul(scale).rotate(turn)
            if (!inspecting) offset.add(0f, AuctionStand.TOP, 0f)
            return Transformation(offset, turn, Vector3f(scale), Quaternionf())
        }
        val scale = if (inspecting) 1.76f else 1.13f
        val center = if (inspecting) 1.65f else 1.36f + .035f * sin(angle)
        return Transformation(Vector3f(0f, center, 0f), turn, Vector3f(scale), Quaternionf())
    }

    companion object {
        private val furnitureById by lazy { OriginWorkshopRewardPool.entries.associate { it.itemId to it.bounds } }

        fun resolve(stack: ItemStack): AuctionLotView {
            if (Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) {
                runCatching {
                    val custom = CustomStack.byItemStack(stack) ?: return@runCatching null
                    val bounds = furnitureById[custom.namespacedID]
                    if (bounds != null || isFurniture(custom.config, custom.id)) {
                        AuctionLotView(AuctionStand.FURNITURE, furniture = bounds)
                    } else null
                }.getOrNull()?.let { return it }
            }
            return classify(stack.getData(DataComponentTypes.EQUIPPABLE)?.slot(), stack.type.isBlock)
        }

        fun isFurniture(config: ConfigurationSection, id: String): Boolean =
            id.isNotBlank() && '.' !in id && config.isConfigurationSection("items.$id.behaviours.furniture")

        fun classify(slot: EquipmentSlot?, block: Boolean): AuctionLotView = when (slot) {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET ->
                AuctionLotView(AuctionStand.GEAR, slot = slot)
            else -> AuctionLotView(if (block) AuctionStand.BLOCK else AuctionStand.ITEM)
        }
    }
}
