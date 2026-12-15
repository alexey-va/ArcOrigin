package ru.arc.origin

import org.bukkit.Material

// One front-facing motif, also laid flat along both margins of the cloth under the needle.
private data class Stitch(val x: Double, val y: Double, val width: Double, val height: Double)
private val stars = listOf(
    Stitch(-0.15, 0.0, 0.032, 0.032),
    Stitch(-0.065, 0.0, 0.05, 0.024),
    Stitch(-0.027, 0.0, 0.026, 0.078),
    Stitch(0.0, 0.0, 0.028, 0.18),
    Stitch(0.027, 0.0, 0.026, 0.078),
    Stitch(0.065, 0.0, 0.05, 0.024),
    Stitch(0.15, 0.0, 0.032, 0.032),
)
private val wave = listOf(0, 1, 2, 1, 0, -1, -2, -1, 0).mapIndexed { i, y ->
    Stitch((i - 4) * 0.04, y * 0.031, 0.04, 0.046)
}
private val OriginWorkshopFabric.stitches get() = if (this == OriginWorkshopFabric.STARS) stars else wave

private fun part(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, material: Material) =
    OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(x, y, z),
        OriginWorkshopGamePartSize(w.toFloat(), h.toFloat(), d.toFloat()), material)

/** Feet-relative to the tabletop, supported by the existing sewing arm and needle guide. */
internal fun originWorkshopThreadPieces() = listOf(
    part(0.932, 0.820, -0.52, 0.184, 0.040, 0.17, Material.OAK_PLANKS),
    part(0.932, 0.918, -0.52, 0.132, 0.156, 0.132, Material.GOLD_BLOCK),
    part(0.932, 1.016, -0.52, 0.184, 0.040, 0.17, Material.OAK_PLANKS),
    part(0.42, 0.855, -0.573, 0.030, 0.11, 0.03, Material.IRON_BLOCK),
    part(0.643, 0.917, -0.573, 0.446, 0.014, 0.014, Material.GOLD_BLOCK),
    part(0.42, 0.917, -0.603, 0.014, 0.014, 0.046, Material.GOLD_BLOCK),
    part(0.42, 0.785, -0.618, 0.014, 0.25, 0.016, Material.GOLD_BLOCK),
)

/** Count only needle strikes that have reached the cloth. The second pass follows a half turn. */
internal fun originWorkshopStitchCount(progress: Double): Int =
    (progress.coerceIn(0.0, 1.0) * ORIGIN_WORKSHOP_STITCHES_PER_PASS + 0.5).toInt()

internal fun originWorkshopEmbroider(
    pieces: List<OriginWorkshopWorkpiecePiece>, fabric: OriginWorkshopFabric, seams: Int, strikes: Int,
    padded: Boolean, tuckedEdges: Int,
): List<OriginWorkshopWorkpiecePiece> {
    if (padded && tuckedEdges != 2 || seams == 0 && strikes == 0) return pieces
    // The top of the turned-in edge carries the embroidery once the padding is covered.
    val top = pieces.filter { it.material == Material.RED_WOOL || it.material == Material.RED_TERRACOTTA }
        .maxOf { it.center.y + it.size.y / 2.0 }
    return buildList {
        for (piece in pieces) add(if (piece.material == Material.WHITE_WOOL) piece.copy(material = Material.GOLD_BLOCK) else piece)
        for (pass in 0..1) {
            val count = if (pass < seams) ORIGIN_WORKSHOP_STITCHES_PER_PASS else if (pass == seams) strikes else 0
            val sign = if (pass == 0) 1.0 else -1.0
            for (s in fabric.stitches) {
                if (s.x > (count.toDouble() / ORIGIN_WORKSHOP_STITCHES_PER_PASS - 0.5) * 0.60) continue
                add(part(sign * s.x, top + 0.001, sign * (-0.143 + s.y * 0.42),
                    s.width, 0.002, s.height * 0.42, Material.GOLD_BLOCK))
            }
        }
    }
}

/** Local front is -Z. These are the clear bays of the four physical benches. */
internal fun originWorkshopProjectAnchor(role: OriginWorkshopTableRole, height: Double): OriginWorkshopPoint =
    when (role) {
        OriginWorkshopTableRole.CARPENTER -> OriginWorkshopPoint(1.35, height, -0.35)
        OriginWorkshopTableRole.UPHOLSTERER -> OriginWorkshopPoint(0.96, height, 0.264)
        else -> OriginWorkshopPoint(0.0, height, -0.45)
    }

internal fun originWorkshopProjectPieces(
    role: OriginWorkshopTableRole, plan: OriginWorkshopBlueprint,
): List<OriginWorkshopWorkpiecePiece> = buildList {
    fun box(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, material: Material) {
        add(part(x, y, z, w, h, d, material))
    }
    fun motif(y: Double, face: Double) {
        for (s in plan.fabric.stitches)
            box(s.x, y + s.y, face - 0.006, s.width, s.height, 0.012, Material.GOLD_BLOCK)
    }
    fun legs(x: Double, h: Double) {
        for (i in listOf(-x, x)) for (z in listOf(-0.15, 0.15))
            box(i, h / 2, z, 0.078, h, 0.078, plan.wood.leg)
    }
    val wood = plan.wood.planks
    val fabric = plan.fabric.wool
    when (role) {
        OriginWorkshopTableRole.CARPENTER, OriginWorkshopTableRole.UPHOLSTERER -> {
            val sofa = role == OriginWorkshopTableRole.UPHOLSTERER
            val width = if (sofa) 0.76 else 0.58
            val h = if (sofa) 0.12 else 0.32
            legs(width / 2 - 0.075, h)
            box(0.0, h + 0.04, 0.0, width, 0.08, 0.44, wood)
            box(0.0, h + 0.31, 0.175, width, 0.46, 0.09, wood)
            box(0.0, h + 0.358, 0.109, width - 0.16, 0.29, 0.042, fabric)
            box(0.0, h + 0.133, -0.043, width - 0.16, 0.106, 0.346, fabric)
            for (x in listOf(-1, 1)) {
                box(x * (width / 2 - 0.04), h + 0.18, -0.043, 0.08, 0.20, 0.346,
                    if (sofa) plan.fabric.trim else plan.wood.leg)
            }
            motif(h + 0.358, 0.088)
        }
        OriginWorkshopTableRole.ASSEMBLER -> {
            legs(0.27, 0.48)
            box(0.0, 0.515, 0.0, 0.76, 0.07, 0.45, wood)
            box(0.0, 0.563, -0.013, 0.46, 0.026, 0.476, fabric)
            box(0.0, 0.422, -0.238, 0.46, 0.256, 0.026, fabric)
            motif(0.422, -0.251)
        }
        OriginWorkshopTableRole.FINISHER -> {
            box(0.0, 0.03, 0.0, 0.74, 0.06, 0.30, wood)
            for (x in listOf(-0.31, 0.31)) box(x, 0.455, 0.0, 0.08, 0.79, 0.09, plan.wood.leg)
            box(0.0, 0.46, 0.0, 0.54, 0.68, 0.06, plan.wood.finish)
            box(0.0, 0.46, -0.043, 0.46, 0.58, 0.026, fabric)
            box(0.0, 0.875, 0.0, 0.74, 0.05, 0.12, wood)
            motif(0.46, -0.056)
        }
    }
}
