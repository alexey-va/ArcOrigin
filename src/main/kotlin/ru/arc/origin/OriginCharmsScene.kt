package ru.arc.origin

import org.bukkit.Material
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import ru.arc.util.TextUtils

internal fun OriginCharmsLayout.line(key: String, n: Int = 0, order: CharmOrder? = null) =
    TextUtils.mm(text.getValue(key).replace("{n}", n.toString()).let { line ->
        if (order == null) line else line.replace("{book}", text.getValue("book-${order.key}"))
    })

/** The book and finished piece carry the same enchantment. Neither stack enters an inventory. */
internal fun enchantedStack(material: Material, enchantment: Enchantment) = ItemStack(material).also { stack ->
    if (material == Material.ENCHANTED_BOOK) {
        val meta = stack.itemMeta as EnchantmentStorageMeta
        meta.addStoredEnchant(enchantment, 1, false)
        stack.itemMeta = meta
    } else stack.addEnchantment(enchantment, 1)
}
