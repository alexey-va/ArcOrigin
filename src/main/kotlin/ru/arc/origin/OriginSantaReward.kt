package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.FireworkEffect
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.FireworkMeta
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.potion.PotionType
import java.util.Collections
import java.util.Random
import java.util.UUID

/** IDs and draw slots stay fixed when the plaza is moved or its YAML rows are reordered. */
internal enum class OriginGiftTree(val id: String, val slot: Int) {
    SANTA("santa", 0),
    PLAZA("plaza", 1),
    STAGE_NORTH("stage-north", 2),
    AUCTION_NORTH("auction-north", 3),
    AUCTION_SOUTH("auction-south", 4),
    BREWERY("brewery", 5);

    val claimKey = NamespacedKey("arc", if (slot == 0) "origin_santa_gift_day" else "origin_santa_gift_day_$id")
}

internal enum class OriginSantaReward(val material: Material, val amount: Int, val title: String) {
    GINGERBREAD(Material.COOKIE, 3, "Пряник Санты"),
    STEAK(Material.COOKED_BEEF, 2, "Стейк"),
    TORCH(Material.TORCH, 12, "Факел"),
    ARROW(Material.ARROW, 12, "Стрела"),
    LADDER(Material.LADDER, 6, "Лестница"),
    GLASS(Material.GLASS, 8, "Стекло"),
    LANTERN(Material.LANTERN, 2, "Фонарь"),
    LEAD(Material.LEAD, 1, "Поводок"),
    NIGHT_VISION(Material.POTION, 1, "Ночное зрение · 3 мин"),
    FIREWORK(Material.FIREWORK_ROCKET, 2, "Праздничный салют");

    fun receipt(): Component = Component.text(if (amount > 1) "$title ×$amount" else title, NamedTextColor.GOLD)

    fun create(): ItemStack {
        val gift = ItemStack(material, amount)
        when (this) {
            GINGERBREAD -> check(gift.editMeta { meta ->
                meta.displayName(Component.text(title, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false))
                meta.lore(listOf(Component.text("С корицей и мёдом", TextColor.color(0xFFF1CC))
                    .decoration(TextDecoration.ITALIC, false)))
            })
            NIGHT_VISION -> check(gift.editMeta(PotionMeta::class.java) { it.basePotionType = PotionType.NIGHT_VISION })
            FIREWORK -> check(gift.editMeta(FireworkMeta::class.java) { meta ->
                meta.power = 1
                meta.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.STAR)
                    .withColor(Color.RED, Color.ORANGE).withFade(Color.YELLOW).trail(true).build())
            })
            else -> Unit // Keep ordinary supplies stackable with a player's own items.
        }
        return gift
    }

    companion object {
        private val supplies = listOf(GINGERBREAD, STEAK, TORCH, ARROW, LADDER, GLASS, LANTERN, LEAD)

        /** One reproducible deal per account and Moscow date, independent of click order and inventory space. */
        fun draw(player: UUID, day: Long, tree: OriginGiftTree, legacyCookie: Boolean = false): OriginSantaReward {
            val seed = player.mostSignificantBits xor player.leastSignificantBits.rotateLeft(23)
            val random = Random(seed xor (day * -7046029254386353131L))
            val deck = supplies.toMutableList()
            Collections.shuffle(deck, random)
            if (legacyCookie) Collections.swap(deck, OriginGiftTree.SANTA.slot, deck.indexOf(GINGERBREAD))
            // Six winning tickets out of ten. Each tree gets 5% for either special and 11.25% per supply.
            val special = random.nextInt(10)
            if (special < OriginGiftTree.entries.size && !(legacyCookie && special == OriginGiftTree.SANTA.slot)) {
                deck[special] = if (random.nextBoolean()) NIGHT_VISION else FIREWORK
            }
            return deck[tree.slot]
        }
    }
}
