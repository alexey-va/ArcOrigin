package ru.arc.origin

import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.ResolvableProfile
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.warn

internal fun originModel(key: String) = ItemStack(Material.PAPER).apply {
    check(editMeta { it.setItemModel(requireNotNull(NamespacedKey.fromString(key))) })
}

/** Snapshot once per actor or tool. No inventory change and no ItemsAdder lookup in the frame loop. */
internal fun originNpcItem(id: String): (() -> ItemStack)? {
    if (!Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) return null
    val stack = try {
        CustomStack.getInstance(id)?.itemStack?.clone() ?: return null
    } catch (failure: Exception) {
        warn("ORIGIN_SCENE phase=NPC_ITEM_UNAVAILABLE item={}", id, failure)
        return null
    } catch (failure: LinkageError) {
        warn("ORIGIN_SCENE phase=NPC_ITEM_UNAVAILABLE item={}", id, failure)
        return null
    }
    if (stack.type.isAir || stack.amount < 1) return null
    return { stack }
}

/** Copy the existing Citizens skin. A default skin needs no online profile lookup. */
internal fun actorHead(actor: Player): () -> ItemStack {
    val profile = actor.playerProfile
    val head by lazy(LazyThreadSafetyMode.NONE) {
        ItemStack.of(Material.PLAYER_HEAD).apply {
            if (profile.hasTextures()) setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(profile))
        }
    }
    return { head }
}

/** A GROUND mesh is attached in head space, including its offset from the native model pivot. */
internal data class OriginHeadwear(val item: String, val size: Double, val up: Double, val forward: Double) {
    fun on(head: JobPart, stack: () -> ItemStack) = JobPart(
        "hat", head.localPoint(.0, up, forward), Material.PAPER, size, yaw = head.yaw,
        pitch = head.pitch, item = stack, ground = true, worldLight = true,
    )

    fun resolve(): (() -> ItemStack)? = originNpcItem(item)

    companion object {
        fun load(source: Config, path: String): OriginHeadwear? {
            val item = source.string("$path.item", "").takeIf { it.isNotBlank() } ?: return null
            fun read(key: String, default: Double, range: ClosedFloatingPointRange<Double>) =
                source.real("$path.$key", default).takeIf { it in range } ?: default
            return OriginHeadwear(item, read("scale", 1.0, .1..3.0),
                read("up", .0, -.5.. .5), read("forward", .0, -.5.. .5))
        }
    }
}

internal fun JobPart.localPoint(x: Double, y: Double, z: Double): JobPoint {
    val offset = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
    return at.offset(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble())
}
