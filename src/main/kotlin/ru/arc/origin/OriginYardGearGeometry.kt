package ru.arc.origin

import org.bukkit.Material

internal enum class OriginYardGear(val title: String) {
    HAY("Сено"), BUCKET("Ведро"), BRUSH("Щётка"), PAD("Вальтрап"),
    SADDLE("Седло"), BRIDLE("Уздечка"), LEAD("Чомбур"), SHOVEL("Лопата"),
}

/** Station and hand props only. The horse wears its native Minecraft saddle. */
internal fun originYardGearPieces(gear: OriginYardGear, filled: Boolean = false): List<OriginWorkshopWorkpiecePiece> = buildList {
    fun box(m: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
        add(OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(x, y, z),
            OriginWorkshopGamePartSize(w.toFloat(), h.toFloat(), d.toFloat()), m))
    }
    fun iron(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) = box(Material.IRON_BLOCK, x,y,z,w,h,d)
    val leather = Material.BROWN_TERRACOTTA
    when (gear) {
        OriginYardGear.SADDLE -> {
            // One pickup target, including the trim and the bells seen again on the horse.
            box(leather, 0.0,.06,0.0, .52,.12,.64)
            box(leather, 0.0,.18,-.30, .56,.12,.12)
            box(leather, 0.0,.20,.30, .58,.16,.14)
            for (side in listOf(-1, 1))
                box(leather, side*.31,-.035,.03, .16,.07,.76)
            if (OriginAttractions.stable) {
                box(Material.CYAN_WOOL, 0.0,-.013,0.0, .54,.026,.697)
                for (side in listOf(-1,1)) {
                    box(Material.RED_WOOL, side*.292,.138,-.304, .052,.147,.05)
                    box(Material.GOLD_BLOCK, side*.292,.052,-.323, .091,.084,.093)
                    box(Material.YELLOW_CONCRETE, side*.292,-.002,-.323, .112,.024,.110)
                }
            }
        }
        OriginYardGear.PAD, OriginYardGear.BRIDLE -> Unit
        OriginYardGear.BUCKET -> {
            iron(0.0,.025,0.0,.32,.05,.30)
            iron(-.175,.16,0.0,.03,.32,.30); iron(.175,.16,0.0,.03,.32,.30)
            iron(0.0,.16,-.165,.38,.32,.03); iron(0.0,.16,.165,.38,.32,.03)
            iron(-.20,.35,0.0,.025,.24,.025); iron(.20,.35,0.0,.025,.24,.025)
            iron(0.0,.4825,0.0,.425,.025,.025)
            if (filled) box(Material.BLUE_CONCRETE,0.0,.255,0.0,.32,.015,.30)
        }
        OriginYardGear.BRUSH -> {
            box(Material.STRIPPED_OAK_WOOD,0.0,.08,0.0,.30,.08,.17)
            box(Material.BROWN_TERRACOTTA,0.0,.145,0.0,.18,.05,.075)
            for (x in listOf(-.115,-.058,0.0,.058,.115))
                for (z in listOf(-.055,0.0,.055)) box(Material.BLACK_WOOL,x,.02,z,.036,.04,.035)
        }
        OriginYardGear.LEAD -> {
            // Two woven coils with stepped corners keep the small rope readable as a solid object.
            for (z in listOf(-.025,.025)) {
                for (side in listOf(-1,1)) {
                    box(Material.BROWN_WOOL,0.0,side*.18,z,.18,.035,.035)
                    box(Material.BROWN_WOOL,side*.1225,0.0,z,.035,.255,.035)
                    box(Material.BROWN_WOOL,side*.10625,.145,z,.0675,.035,.035)
                    box(Material.BROWN_WOOL,side*.10625,-.145,z,.0675,.035,.035)
                }
            }
            iron(.11,-.225,0.0,.035,.055,.04)
        }
        OriginYardGear.SHOVEL -> {
            box(Material.STRIPPED_OAK_WOOD,0.0,.57,0.0,.055,.84,.055)
            iron(0.0,.13,0.0,.23,.22,.035)
            iron(0.0,.01,.025,.23,.02,.085)
            iron(0.0,.99,0.0,.165,.03,.045)
            iron(-.065,1.035,0.0,.025,.09,.025); iron(.065,1.035,0.0,.025,.09,.025)
            iron(0.0,1.0925,0.0,.155,.025,.025)
            if (filled) box(Material.MUD,0.0,.13,.055,.18,.12,.075)
        }
        OriginYardGear.HAY -> {
            box(Material.HAY_BLOCK,0.0,.18,0.0,.46,.36,.34)
            box(Material.STRIPPED_OAK_WOOD,0.0,.366,0.0,.055,.012,.34)
        }
    }
}

internal fun originYardSaddleStandPieces(): List<OriginWorkshopWorkpiecePiece> = listOf(
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(-.18,.045,-.10), OriginWorkshopGamePartSize(.08f,.09f,.44f), Material.SMOOTH_QUARTZ),
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(.18,.045,-.10), OriginWorkshopGamePartSize(.08f,.09f,.44f), Material.SMOOTH_QUARTZ),
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(-.18,.45,0.0), OriginWorkshopGamePartSize(.06f,.72f,.12f), Material.SMOOTH_QUARTZ),
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(.18,.45,0.0), OriginWorkshopGamePartSize(.06f,.72f,.12f), Material.SMOOTH_QUARTZ),
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(0.0,.845,0.0), OriginWorkshopGamePartSize(.44f,.07f,.62f), Material.SMOOTH_QUARTZ),
)

internal fun originYardSaddleHooksPieces(): List<OriginWorkshopWorkpiecePiece> = listOf(
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(-.28,.80,-.54),OriginWorkshopGamePartSize(.035f,.035f,.10f),Material.IRON_BLOCK),
)

/** Broad pale mounting plate and a raised iron lip remain readable when the shovel is borrowed. */
internal fun originYardShovelHookPieces(): List<OriginWorkshopWorkpiecePiece> = listOf(
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(-.11,1.04,0.0),OriginWorkshopGamePartSize(.04f,.44f,.44f),Material.SMOOTH_QUARTZ),
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(.015,1.055,0.0),OriginWorkshopGamePartSize(.21f,.06f,.07f),Material.IRON_BLOCK),
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(.15,1.105,0.0),OriginWorkshopGamePartSize(.06f,.16f,.07f),Material.IRON_BLOCK),
)
