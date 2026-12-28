package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.CustomModelData
import net.kyori.adventure.key.Key
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Vector3f
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class AuctionShieldTest : FreeSpec({
    "the native shield turns around the upright plate and shows its front first" {
        MockBukkitTestRuntime.open().use {
            val shield = AuctionLotView.resolve(ItemStack(Material.SHIELD))
            shield.stand shouldBe AuctionStand.ITEM
            shield.previewHint shouldBe null
            val height = 1.13f
            for (step in 0..16) {
                val angle = (step * PI / 8).toFloat()
                val pose = shield.pose(angle, inspecting = false)
                val center = 1.36f + .035f * sin(angle)
                val top = pose.shieldPoint(-11f, -1.5f)
                val bottom = pose.shieldPoint(11f, -1.5f)
                top.distance(0f, center + height / 2f, 0f) shouldBe (0f plusOrMinus .00001f)
                bottom.distance(0f, center - height / 2f, 0f) shouldBe (0f plusOrMinus .00001f)
                (bottom.y > AuctionStand.TOP) shouldBe true
                val front = pose.shieldPoint(0f, -2f).sub(pose.shieldPoint(0f, 5f)).normalize()
                front.distance(sin(angle), 0f, cos(angle)) shouldBe (0f plusOrMinus .00001f)
            }
        }
    }

    "a replacement model or ItemsAdder shield keeps the ordinary item pivot" {
        MockBukkitTestRuntime.open().use {
            val ordinary = AuctionLotView.resolve(ItemStack(Material.DIAMOND))
            ordinary shouldBe AuctionLotView(AuctionStand.ITEM)
            val replacement = ItemStack(Material.SHIELD)
            replacement.setData(DataComponentTypes.ITEM_MODEL, Key.key("test", "buckler"))
            AuctionLotView.resolve(replacement) shouldBe ordinary
            val custom = ItemStack(Material.SHIELD)
            custom.setData(DataComponentTypes.CUSTOM_MODEL_DATA, mockk<CustomModelData>())
            AuctionLotView.resolve(custom) shouldBe ordinary
        }
    }
})

// 26.3 ShieldModel coordinates in pixels, then shield.json, ItemTransform.NONE and ItemDisplayRenderer.
private fun Transformation.shieldPoint(y: Float, z: Float): Vector3f =
    Vector3f(0f, -y, -z).div(16f).sub(.5f, .5f, .5f).rotateY(PI.toFloat())
        .rotate(rightRotation).mul(scale).rotate(leftRotation).add(translation)
