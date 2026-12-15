package ru.arc.origin

import org.bukkit.Material

internal fun OriginForgeMetal.block(): Material = when (this) {
    OriginForgeMetal.IRON -> Material.IRON_BLOCK
    OriginForgeMetal.COPPER -> Material.COPPER_BLOCK
}

/** Dimensions in anvil space. Each forming operation has its own persistent zone, in any strike order. */
internal fun originForgeForm(work: OriginForgeWork, heated: Boolean): List<OriginWorkshopWorkpiecePiece> = buildList {
    fun metal(zone: Int) = when {
        !heated -> work.metal.block()
        work.needsStrike(zone) -> Material.ORANGE_CONCRETE
        work.metal == OriginForgeMetal.COPPER -> Material.COPPER_BLOCK
        else -> Material.ORANGE_TERRACOTTA
    }
    fun part(zone: Int, x: Double, z: Double, width: Double, height: Double, depth: Double,
             base: Double = 0.0, material: Material = metal(zone)) =
        add(forgePiece(material, x, base + height / 2, z, width.toFloat(), height.toFloat(), depth.toFloat()))

    when (work.product) {
        OriginForgeProduct.HINGE -> {
            // The spindle, knuckles and each leaf remain present from pickup through quenching.
            part(1, 0.0, 0.0, .048, .048, .444, .028, Material.POLISHED_BLACKSTONE)
            for (end in -1..1) part(1, 0.0, end * .136, .09, .106, .108)
            for (zone in 0..2) {
                val side = zone - 1
                val raw = work.needsStrike(zone)
                val top = if (zone == 1) .106 else if (raw) .078 else .044
                if (side != 0) {
                    val width = if (raw) .208 else .265
                    part(zone, side * (.045 + width / 2), 0.0, width, top, .22)
                    for (edge in listOf(-1, 1)) part(zone, side * (.045 + (width - .026) / 2),
                        edge * (if (raw) .13 else .145), width - .026, top, if (raw) .04 else .07)
                }
                val diameter = if (raw) .072 else .105
                part(zone, side * FORGE_RIVET_X, 0.0, diameter, if (raw) .072 else .023,
                    diameter, top, Material.GOLD_BLOCK)
            }
        }
        OriginForgeProduct.HORSESHOE -> {
            val bend = .035 * (work.target[1] - work.shape[1])
            part(1, 0.0, -.205 + bend, .32, .085, .102)
            for (zone in listOf(0, 2)) {
                val x = (zone - 1) * .212
                val end = work.shoeEnd(zone)
                part(1, x, -.16 + bend / 2, .104, .085, .192 - bend)
                part(zone, x, (end - .064) / 2, .104, .085, end + .064)
                part(zone, x, end + .036, .081, .085, .072)
            }
        }
        OriginForgeProduct.HOOK -> {
            val stem = if (work.needsStrike(0)) .31 else .355
            part(0, -.17, .11 - stem / 2, .1, .09, stem)
            if (!work.needsStrike(0)) part(0, -.17, -.275, .18, .09, .06)
            val lip = if (work.needsStrike(2)) .095 else .216
            part(1, 0.0, if (work.needsStrike(1)) .171 else .154, .44, .09, if (work.needsStrike(1)) .122 else .088)
            part(2, .17, .11 - lip / 2, .1, .09, lip)
        }
        OriginForgeProduct.BRACKET -> {
            part(0, -.212, 0.0, .096, if (work.needsStrike(0)) .102 else .254, .22)
            part(1, -.032, 0.0, .264, if (work.needsStrike(1)) .096 else .064, .22)
            val toe = if (work.needsStrike(2)) .128 else .205
            part(2, .1 + toe / 2, 0.0, toe, .064, .22)
        }
    }
}

private const val FORGE_RIVET_X = .195
private fun OriginForgeWork.shoeEnd(zone: Int) = .173 + .024 * (target[zone] - 2) - .072 * (target[zone] - shape[zone])

/** Top of the moving stock under each marker. A strike and its sparks use the same local point. */
internal fun OriginForgeWork.contact(zone: Int): OriginWorkshopPoint = when (product) {
    OriginForgeProduct.HINGE -> OriginWorkshopPoint((zone - 1) * FORGE_RIVET_X, if (zone == 1) .178 else .15, 0.0)
    OriginForgeProduct.HORSESHOE -> if (zone == 1) OriginWorkshopPoint(0.0, .085, -.205 + .035 * (target[1] - shape[1]))
        else OriginWorkshopPoint((zone - 1) * .212, .085, .02)
    OriginForgeProduct.HOOK -> when (zone) {
        0 -> OriginWorkshopPoint(-.17, .09, -.1)
        1 -> OriginWorkshopPoint(0.0, .09, .171)
        else -> OriginWorkshopPoint(.17, .09, .06)
    }
    OriginForgeProduct.BRACKET -> OriginWorkshopPoint((zone - 1) * .2, listOf(.102, .096, .064)[zone], 0.0)
}

internal const val FORGE_MARK_LIFT = .044

internal fun originForgeMarks(work: OriginForgeWork): List<OriginWorkshopWorkpiecePiece> = buildList {
    for (zone in work.shape.indices) if (work.needsStrike(zone)) {
        val p = work.contact(zone)
        add(forgePiece(Material.OCHRE_FROGLIGHT, p.x, p.y + FORGE_MARK_LIFT, p.z, .126f, .022f, .04f))
        add(forgePiece(Material.OCHRE_FROGLIGHT, p.x, p.y + FORGE_MARK_LIFT, p.z, .04f, .024f, .126f))
    }
}

/** The finished part rests against a physical gauge. Hinges instead cycle on their own pin. */
internal fun originForgeGauge(work: OriginForgeWork): List<OriginWorkshopWorkpiecePiece> = buildList {
    fun gauge(x: Double, y: Double, z: Double, width: Float, height: Float, depth: Float) =
        add(forgePiece(Material.GOLD_BLOCK, x, y, z, width, height, depth))
    when (work.product) {
        OriginForgeProduct.HINGE -> Unit
        OriginForgeProduct.HORSESHOE -> {
            gauge(0.0, .014, -.279, .602f, .028f, .034f)
            for (zone in listOf(0, 2)) {
                val end = work.shoeEnd(zone) + .08
                gauge((zone - 1) * .284, .014, (end - .262) / 2, .034f, .028f, (end + .262).toFloat())
                gauge((zone - 1) * .226, .014, end + .017, .15f, .028f, .034f)
            }
        }
        OriginForgeProduct.HOOK -> gauge(0.0, .077, .0, .208f, .154f, .207f)
        OriginForgeProduct.BRACKET -> {
            gauge(-.13, .159, 0.0, .054f, .19f, .08f)
            gauge(.047, .082, 0.0, .30f, .036f, .08f)
        }
    }
}

/** These shapes use the same contact plane, material and progress in hand and on the anvil. */
internal fun originForgeDetailPieces(work: OriginForgeWork, heated: Boolean): List<OriginWorkshopWorkpiecePiece> {
    val material = if (heated) Material.ORANGE_TERRACOTTA else work.metal.block()
    val steps = (3 - work.remainingStrikes).coerceIn(0, 3)
    return buildList {
        fun part(x: Double, y: Double, z: Double, w: Float, h: Float, d: Float) =
            add(forgePiece(material, x, y, z, w, h, d))
        when (work.product) {
            OriginForgeProduct.HOOK -> {
                part(-0.17, 0.045, -0.08, 0.10f, 0.09f, 0.52f)
                if (steps >= 1) part(-0.06, 0.045, 0.23, 0.32f, 0.09f, 0.10f)
                if (steps >= 2) part(0.15, 0.045, 0.17, 0.10f, 0.09f, 0.22f)
                if (steps >= 3) part(-0.17, 0.045, -0.38, 0.20f, 0.09f, 0.08f)
            }
            OriginForgeProduct.HINGE -> {
                part(0.0, 0.05, 0.0, 0.08f, 0.10f, 0.44f)
                for (side in listOf(-1, 1).take(steps.coerceAtMost(2))) {
                    // Two broad leaves with real openings around their fastening holes.
                    part(side * 0.08, 0.025, 0.0, 0.08f, 0.05f, 0.36f)
                    part(side * 0.24, 0.025, 0.0, 0.08f, 0.05f, 0.36f)
                    part(side * 0.16, 0.025, -0.14, 0.08f, 0.05f, 0.08f)
                    part(side * 0.16, 0.025, 0.14, 0.08f, 0.05f, 0.08f)
                }
                if (steps >= 3) {
                    part(0.0, 0.05, -0.25, 0.12f, 0.10f, 0.06f)
                    part(0.0, 0.05, 0.25, 0.12f, 0.10f, 0.06f)
                }
            }
            OriginForgeProduct.BRACKET -> {
                part(0.0, 0.035, 0.0, 0.48f, 0.07f, 0.18f)
                if (steps >= 1) part(0.0, 0.035, -0.14, 0.48f, 0.07f, 0.10f)
                if (steps >= 2) part(-0.205, 0.12, 0.0, 0.07f, 0.10f, 0.18f)
                if (steps >= 3) part(-0.205, 0.22, 0.0, 0.07f, 0.10f, 0.18f)
            }
            OriginForgeProduct.HORSESHOE -> error("horseshoes use their existing profile")
        }
    }
}

internal fun originForgeCargoPieces(cargo: OriginForgeCargo): List<OriginWorkshopWorkpiecePiece> {
    val material = when (cargo) {
        OriginForgeCargo.IRON -> Material.RAW_IRON_BLOCK
        OriginForgeCargo.COPPER -> Material.RAW_COPPER_BLOCK
        OriginForgeCargo.COAL -> Material.COAL_BLOCK
    }
    return listOf(
        forgePiece(Material.DARK_OAK_PLANKS, 0.0, 0.025, 0.0, 0.56f, 0.05f, 0.44f),
        forgePiece(material, -0.13, 0.17, -0.10, 0.24f, 0.24f, 0.20f),
        forgePiece(material, 0.13, 0.16, -0.08, 0.24f, 0.22f, 0.24f),
        forgePiece(material, 0.0, 0.16, 0.14, 0.32f, 0.22f, 0.16f),
        forgePiece(material, -0.04, 0.34, 0.0, 0.22f, 0.12f, 0.20f),
        forgePiece(Material.DARK_OAK_PLANKS, -0.31, 0.09, 0.0, 0.06f, 0.13f, 0.20f),
        forgePiece(Material.DARK_OAK_PLANKS, 0.31, 0.09, 0.0, 0.06f, 0.13f, 0.20f),
    ).map { piece -> piece.copy(center = OriginWorkshopPoint(piece.center.x * 0.7, piece.center.y * 0.7, piece.center.z * 0.7),
        size = OriginWorkshopGamePartSize(piece.size.x * 0.7f, piece.size.y * 0.7f, piece.size.z * 0.7f)) }
}

private val FORGE_LETTERS = mapOf(
    'Р' to listOf("111", "101", "111", "100", "100"),
    'У' to listOf("101", "101", "111", "001", "110"),
    'С' to listOf("111", "100", "100", "100", "111"),
    'Д' to listOf("011", "101", "101", "111", "101"),
    'О' to listOf("111", "101", "101", "101", "111"),
    'М' to listOf("101", "111", "111", "101", "101"),
    'К' to listOf("101", "110", "100", "110", "101"),
    'Т' to listOf("111", "010", "010", "010", "010"),
)

/** Each accepted strike reveals half a letter; horizontal runs share one display cuboid. */
internal fun originForgeEngravingPieces(work: OriginForgeEngraving): List<OriginWorkshopWorkpiecePiece> = buildList {
    add(forgePiece(work.metal.block(), 0.0, 0.03, 0.0, 0.72f, 0.06f, 0.35f))
    work.word.forEachIndexed { letterIndex, letter ->
        val rows = ((work.strokes - letterIndex * 2).coerceIn(0, 2) * 5 + 1) / 2
        FORGE_LETTERS.getValue(letter).take(rows).forEachIndexed { row, pattern ->
            var column = 0
            while (column < pattern.length) {
                if (pattern[column] == '0') { column++; continue }
                val from = column
                while (column < pattern.length && pattern[column] == '1') column++
                add(forgePiece(Material.GRAY_CONCRETE, -0.275 + letterIndex * 0.20 + (from + column) * 0.025,
                    0.065, -0.104 + row * 0.052, (column - from) * 0.05f, 0.01f, 0.052f))
            }
        }
    }
}

private fun forgePiece(material: Material, x: Double, y: Double, z: Double, w: Float, h: Float, d: Float) =
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(x, y, z), OriginWorkshopGamePartSize(w, h, d), material)
