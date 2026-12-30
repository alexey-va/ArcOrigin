package ru.arc.origin

import org.bukkit.Material
import kotlin.math.cos
import kotlin.math.sin

/** The three solid slabs carry the seat. Both armrests fit over their outside edges, clear of the aisle. */
internal fun bankBenchParts(first: JobPoint, second: JobPoint, yaw: Double): List<JobPart> {
    val centre = first - (first - second) * .5
    val turn = -Math.toRadians(yaw)
    fun wood(key: String, side: Double, up: Double, depth: Double, width: Double, height: Double, length: Double,
             material: Material = Material.DARK_OAK_PLANKS): JobPart {
        val point = centre.offset(side * cos(turn) + depth * sin(turn), up, depth * cos(turn) - side * sin(turn))
        return JobPart(key, point, material, width, height, length, turn, worldLight = true)
    }
    return listOf(
        wood("back", .0, .246, -.633, 2.98, .492, .21, Material.SPRUCE_PLANKS),
        wood("crest", .0, .549, -.633, 3.0, .114, .232),
        wood("left", -1.438, .142, -.151, .116, .284, .752),
        wood("right", 1.438, .142, -.151, .116, .284, .752),
    )
}
