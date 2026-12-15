package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal enum class OriginWorkshopWood(
    val title: String, val planks: Material, val leg: Material, val finish: Material,
) {
    OAK("Дуб", Material.OAK_PLANKS, Material.STRIPPED_OAK_LOG, Material.STRIPPED_OAK_WOOD),
    DARK_OAK("Тёмный дуб", Material.DARK_OAK_PLANKS, Material.STRIPPED_DARK_OAK_LOG, Material.STRIPPED_DARK_OAK_WOOD),
}

internal enum class OriginWorkshopFabric(
    val variant: Int, val title: String, val motif: String, val wool: Material, val trim: Material, val color: Int,
) {
    STARS(0, "вишнёвая", "звёзды", Material.RED_WOOL, Material.RED_TERRACOTTA, 0xFFA3AC),
    WAVE(1, "бирюзовая", "волна", Material.CYAN_WOOL, Material.CYAN_TERRACOTTA, 0x85DFD4),
}

internal val OriginWorkshopTableRole.projectName: String
    get() = when (this) {
        OriginWorkshopTableRole.CARPENTER -> "Кресло"
        OriginWorkshopTableRole.UPHOLSTERER -> "Диван"
        OriginWorkshopTableRole.ASSEMBLER -> "Стол"
        OriginWorkshopTableRole.FINISHER -> "Ширма"
    }

/** A visual commission for the theatre. No item or entitlement is derived from these choices. */
internal data class OriginWorkshopBlueprint(val wood: OriginWorkshopWood, val fabric: OriginWorkshopFabric) {
    val name get() = "${wood.title} · ${fabric.motif}"

    fun material(original: Material): Material = when (original) {
        Material.OAK_PLANKS, Material.SPRUCE_PLANKS -> wood.planks
        Material.STRIPPED_SPRUCE_LOG -> wood.leg
        Material.STRIPPED_DARK_OAK_WOOD -> wood.finish
        Material.RED_WOOL -> fabric.wool
        Material.RED_TERRACOTTA -> fabric.trim
        else -> original
    }

    fun style(pieces: List<OriginWorkshopWorkpiecePiece>) =
        pieces.map { it.copy(material = material(it.material)) }

    fun instruction(stage: OriginWorkshopGameStage, role: OriginWorkshopTableRole): String = when (stage) {
        OriginWorkshopGameStage.UPHOLSTER_FABRIC ->
            if (fabric == OriginWorkshopFabric.STARS) "Возьми вишнёвую ткань." else "Возьми бирюзовую ткань."
        OriginWorkshopGameStage.UPHOLSTER_START_SEWING -> "Поверни маховик и вышей узор."
        OriginWorkshopGameStage.FINISHING, OriginWorkshopGameStage.UPHOLSTER_FINISHING,
        OriginWorkshopGameStage.ASSEMBLER_FINISHING, OriginWorkshopGameStage.FINISHER_FINISHING ->
            "${role.projectName} · $name"
        OriginWorkshopGameStage.REWARDING -> "Выдаю случайную мебель в подарок."
        else -> stage.instruction
    }
}

internal fun originWorkshopBlueprintScreen(
    role: OriginWorkshopTableRole, theatre: Boolean, choose: (OriginWorkshopBlueprint) -> Unit,
): PaperDialogScreen {
    fun text(line: String, color: Int = 0xE8DFD2) =
        Component.text(line, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)
    val options = OriginWorkshopWood.entries.flatMap { wood ->
        OriginWorkshopFabric.entries.map { fabric -> OriginWorkshopBlueprint(wood, fabric) }
    }
    return PaperDialogScreen(
        id = "workshop.blueprints",
        title = text("Чертежи · ${role.projectName} для города", 0xFFB277),
        body = buildList {
            add(PaperDialogBody(text("Вишнёвая ткань со звёздами", OriginWorkshopFabric.STARS.color)
                .append(text(" или ")).append(text("бирюзовая с волной", OriginWorkshopFabric.WAVE.color)), 310))
            if (theatre) add(PaperDialogBody(text("Узор последнего заказа украсит занавес театра."), 310))
            add(PaperDialogBody(text("Тебе в подарок — случайная мебель."), 310))
        },
        columns = 2,
        buttons = options.map { plan ->
            PaperDialogButton(
                id = PaperDialogActionId.of("workshop_${plan.wood.name.lowercase()}_${plan.fabric.name.lowercase()}"),
                label = text(plan.wood.title, 0xFFFFFF).append(text(" · ${plan.fabric.motif}", plan.fabric.color)),
                tooltip = text("Начать сборку · ${plan.fabric.title} ткань"),
                width = 151, closeDialogBeforeAction = true, onClick = { choose(plan) },
            )
        },
        exitButton = PaperDialogButton(
            PaperDialogActionId.of("workshop_close"), text("Закрыть", 0xFFFFFF),
            closeDialogBeforeAction = true, onClick = {},
        ),
    )
}
