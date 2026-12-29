package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import kotlin.math.PI

/**
 * GROUND models stand upright. Tip the shaft forward and put the north face at (0, -.155, .525)
 * in the same grip coordinates as the block hammer. Scale about the fist when drawing and stowing.
 */
internal class SmithHammerItem private constructor(
    private val item: () -> ItemStack, private val material: Material,
    private val width: Double, private val height: Double, private val up: Double, private val forward: Double,
) {
    fun part(axis: SmithHammer, draw: Double): JobPart {
        val pose = axis.box("hammer", material, up * draw, forward * draw, width * draw, height * draw, .0)
        return pose.copy(item = item, pitch = pose.pitch + PI / 2, ground = true, worldLight = true)
    }

    companion object {
        fun forSmith(role: Artisan?, resolve: (String) -> (() -> ItemStack)?): SmithHammerItem? = when (role) {
            Artisan.DORAN -> resolve("fantasy_npc:blacksmith_hammer")?.let {
                SmithHammerItem(it, Material.PAPER, .8, .8, -.0175, -.05)
            }
            Artisan.EDGAR -> resolve("fantasy_npc:repaier_hammer")?.let {
                SmithHammerItem(it, Material.IRON_AXE, 32 * .155 / 4.5, 1.344, .0, .021)
            }
            else -> null
        }
    }
}
