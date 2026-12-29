package ru.arc.origin

import org.bukkit.Material
import kotlin.math.cos
import kotlin.math.sin

/** The cover, ivory page edges and brass bank seal rotate together around the same spine. */
internal fun bankPassbook(parts: MutableList<JobPart>, center: JobPoint, yaw: Double, tilt: Double) {
    fun layer(key: String, material: Material, y: Double, w: Double, h: Double, d: Double) {
        val at = center.offset(-sin(yaw) * y * sin(tilt), y * cos(tilt), -cos(yaw) * y * sin(tilt))
        parts.add(JobPart("bank-$key", at, material, w, h, d, yaw, pitch = -tilt, worldLight = true))
    }
    layer("cover", Material.WARPED_PLANKS, -.027, .294, .018, .357)
    layer("pages", Material.SMOOTH_SANDSTONE, .0, .279, .039, .343)
    layer("binding", Material.WARPED_PLANKS, .027, .294, .018, .357)
    layer("seal", Material.GOLD_BLOCK, .040, .127, .011, .082)
}

/** One sheet pivots about the ledger's crease; its free edge drives Nina's fingertips. */
internal fun bankLedger(parts: MutableList<JobPart>, desk: JobPoint, page: Double): JobPoint {
    fun layer(key: String, at: JobPoint, material: Material, w: Double, h: Double, d: Double) {
        parts.add(JobPart("ledger-$key", at, material, w, h, d, worldLight = true))
    }
    layer("cover", desk.offset(dy = .015), Material.RED_TERRACOTTA, .529, .030, .337)
    for (s in intArrayOf(-1, 1)) {
        layer("side-$s", desk.offset(dx = s * .123, dy = .054), Material.SMOOTH_SANDSTONE, .235, .048, .310)
    }
    val angle = Math.PI * page
    val center = desk.offset(.109 * cos(angle), .087 + .109 * sin(angle))
    parts.add(JobPart("ledger-leaf", center, Material.WHITE_WOOL, .218, .013, .295, angle,
        pitch = -Math.PI / 2, basePitch = Math.PI / 2, worldLight = true))
    return center.offset(.072 * cos(angle), .090 + .072 * sin(angle), .048)
}

/** The shopping list has one red header and two rows of ink, legible even when shown face-on. */
internal fun bankList(parts: MutableList<JobPart>, at: JobPoint, yaw: Double, tilt: Double) {
    fun strip(key: String, material: Material, z: Double, w: Double, d: Double) {
        val depth = z * cos(tilt) - .013 * sin(tilt)
        val center = at.offset(sin(yaw) * depth, z * sin(tilt) + .013 * cos(tilt), cos(yaw) * depth)
        parts.add(JobPart("list-$key", center, material, w, .006, d, yaw, pitch = -tilt, worldLight = true))
    }
    parts.add(JobPart("list-sheet", at, Material.WHITE_WOOL, .264, .020, .365, yaw, pitch = -tilt, worldLight = true))
    strip("heading", Material.RED_TERRACOTTA, .111, .181, .032)
    strip("ink", Material.GRAY_TERRACOTTA, .033, .200, .022)
    strip("total", Material.GRAY_TERRACOTTA, -.038, .143, .024)
}
