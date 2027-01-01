package ru.arc.origin

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.Consumable
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapelessRecipe
import org.bukkit.persistence.PersistentDataType

private val toyKey = NamespacedKey("arcorigin", "fair_toy")
private val noteKey = NamespacedKey("arcorigin", "paper_note")
private const val PLANE = "paper_plane"
private val chalks = DyeColor.entries.associateBy { "chalk/" + it.name.lowercase() }
private val left = originControl("lmb", "ЛКМ", '\uE53B')

private fun ItemStack.toyId(): String? {
    if (type != Material.PAPER || amount <= 0) return null
    return persistentDataContainer.get(toyKey, PersistentDataType.STRING)
}

internal fun isOriginPlane(item: ItemStack) = item.toyId() == PLANE
internal fun originChalkColor(item: ItemStack): DyeColor? = item.toyId()?.let(chalks::get)
internal fun isFairToy(item: ItemStack?): Boolean = item?.toyId()?.let { it == PLANE || it in chalks } == true

internal const val PAPER_NOTE_LENGTH = 36

/** Notes are plain text. No formatting, private font glyphs, directional overrides or control characters. */
internal fun cleanPaperNote(input: String): String = input.take(PAPER_NOTE_LENGTH).filter {
    !it.isISOControl() && it !in '\uE000'..'\uF8FF' && it != '§' &&
        it.category != CharCategory.FORMAT && !it.isSurrogate() &&
        it.category != CharCategory.LINE_SEPARATOR && it.category != CharCategory.PARAGRAPH_SEPARATOR
}.trim()

internal fun paperNote(item: ItemStack): String =
    item.persistentDataContainer.get(noteKey, PersistentDataType.STRING)?.let(::cleanPaperNote).orEmpty()

private fun Component.upright() = decoration(TextDecoration.ITALIC, false)
private fun fairText(key: String, ru: String, color: Int = 0xB8B8B8): Component =
    Component.translatable("arc_fair.$key", ru).color(TextColor.color(color)).upright()

private fun gesture(key: String, label: String, shift: Boolean = false): Component {
    val controls = if (shift) originShift else left
    return controls.appendSpace().append(originRightClick).appendSpace()
        .append(fairText(key, label, 0xBCE7F4)).upright()
}

internal fun originPlaneVisual() = originModel("arc_fair:paper_plane")

// Plain paper has no client key-up. Give only the playable sheet the same silent,
// extended use as the darts. Finishing the use must never consume the letter.
internal fun ItemStack.enablePlaneHold() {
    setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
        .consumeSeconds(3600f)
        .animation(ItemUseAnimation.NONE)
        .sound(Key.key("minecraft", "intentionally_empty"))
        .hasConsumeParticles(false)
        .build())
}

/** Upgrade pre-charge sheets in place in their slot. Keep notes, renames and stack count. */
internal fun ItemStack.needsPlaneHold() = isOriginPlane(this) && !hasData(DataComponentTypes.CONSUMABLE)

internal fun originPaperPlane(note: String = ""): ItemStack = originPlaneVisual().apply {
    editMeta { meta ->
        meta.persistentDataContainer.set(toyKey, PersistentDataType.STRING, PLANE)
        meta.displayName(fairText("plane", "Бумажный самолётик", 0xFFFFFF))
    }
    setPaperNote(note)
    enablePlaneHold()
}

internal fun ItemStack.setPaperNote(note: String) {
    val text = cleanPaperNote(note)
    editMeta { meta ->
        if (text.isNotEmpty()) meta.persistentDataContainer.set(noteKey, PersistentDataType.STRING, text)
        else meta.persistentDataContainer.remove(noteKey)
        meta.lore(buildList {
            add(Component.empty().upright())
            if (text.isNotEmpty()) {
                add(Component.text("«$text»", TextColor.color(0xFFE0A6)).upright())
                add(Component.empty().upright())
            }
            add(fairText("catch", "Лови пустой рукой на лету или на земле"))
            add(Component.empty().upright())
            add(gesture("launch", "Запустить"))
            add(gesture("note", "Написать записку", shift = true))
        })
    }
}

private fun DyeColor.label() = when (this) {
    DyeColor.WHITE -> "Белый"
    DyeColor.ORANGE -> "Оранжевый"
    DyeColor.MAGENTA -> "Пурпурный"
    DyeColor.LIGHT_BLUE -> "Голубой"
    DyeColor.YELLOW -> "Жёлтый"
    DyeColor.LIME -> "Лаймовый"
    DyeColor.PINK -> "Розовый"
    DyeColor.GRAY -> "Серый"
    DyeColor.LIGHT_GRAY -> "Светло-серый"
    DyeColor.CYAN -> "Бирюзовый"
    DyeColor.PURPLE -> "Фиолетовый"
    DyeColor.BLUE -> "Синий"
    DyeColor.BROWN -> "Коричневый"
    DyeColor.GREEN -> "Зелёный"
    DyeColor.RED -> "Красный"
    DyeColor.BLACK -> "Чёрный"
}

internal fun originChalk(color: DyeColor): ItemStack {
    val key = color.name.lowercase()
    val id = "chalk/$key"
    return originModel("arc_fair:$id").apply {
        editMeta { meta ->
            meta.persistentDataContainer.set(toyKey, PersistentDataType.STRING, id)
            meta.displayName(fairText("chalk.$key", color.label() + " мелок", 0xFFFFFF))
            meta.lore(listOf(
                Component.empty().upright(),
                fairText("rain", "Дождь смывает рисунки"),
                Component.empty().upright(),
                gesture("draw", "Зажми и рисуй на земле"),
                gesture("erase", "Стирай свои линии", shift = true),
            ))
        }
    }
}

/** Plain materials only. A map voucher or another custom paper item is never an ingredient. */
internal fun fairRecipes(): List<ShapelessRecipe> = buildList {
    fun plain(type: Material) = RecipeChoice.ExactChoice(ItemStack.of(type))
    add(ShapelessRecipe(NamespacedKey("arcorigin", PLANE), originPaperPlane())
        .addIngredient(plain(Material.PAPER)))
    for (color in DyeColor.entries) {
        val key = NamespacedKey("arcorigin", "chalk_" + color.name.lowercase())
        add(ShapelessRecipe(key, originChalk(color)).apply {
            group = "arcorigin_chalk"
            addIngredient(plain(Material.BONE_MEAL))
            addIngredient(plain(Material.valueOf(color.name + "_DYE")))
        })
    }
}
