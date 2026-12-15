package ru.arc.origin

import org.bukkit.Material
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.sin

/** Centres and sizes in blocks, in the counter's own frame. Keep the identity of every moving piece. */
internal data class WaiterBite(
    val id: String, val material: Material,
    val x: Double, val y: Double, val z: Double,
    val w: Double, val h: Double, val d: Double, val turn: Float = 0f,
) {
    fun transform(anchor: OriginDiningPoint): Transformation {
        val scale = Vector3f(w.toFloat(), h.toFloat(), d.toFloat())
        val station = Quaternionf().rotateY(-Math.toRadians(anchor.yaw.toDouble()).toFloat())
        val centre = station.transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        val rotation = station.rotateY(-Math.toRadians(turn.toDouble()).toFloat())
        val corner = rotation.transform(Vector3f(scale).mul(-0.5f)).add(centre)
        return Transformation(corner, rotation, scale, Quaternionf())
    }
}

internal val waiterFood = mapOf(
    "fish" to listOf(
        WaiterBite("skin", Material.ORANGE_TERRACOTTA, -0.035, 0.027, 0.0, 0.276, 0.054, 0.134),
        WaiterBite("fillet", Material.ORANGE_CONCRETE, -0.033, 0.059, 0.0, 0.228, 0.036, 0.158),
        WaiterBite("eye", Material.GRAY_TERRACOTTA, -0.119, 0.082, -0.019, 0.026, 0.01, 0.026),
        WaiterBite("grill1", Material.BROWN_TERRACOTTA, -0.053, 0.081, 0.0, 0.017, 0.008, 0.11, 24f),
        WaiterBite("grill2", Material.BROWN_TERRACOTTA, 0.016, 0.081, 0.0, 0.017, 0.008, 0.11, 24f),
        WaiterBite("tail", Material.RED_TERRACOTTA, 0.136, 0.029, 0.0, 0.082, 0.046, 0.084),
        WaiterBite("fin1", Material.ORANGE_TERRACOTTA, 0.164, 0.031, -0.049, 0.067, 0.04, 0.059, -24f),
        WaiterBite("fin2", Material.ORANGE_TERRACOTTA, 0.164, 0.031, 0.049, 0.067, 0.04, 0.059, 24f),
    ),
    "lemon" to listOf(
        WaiterBite("peel", Material.YELLOW_CONCRETE, 0.0, 0.03, 0.0, 0.214, 0.06, 0.143),
        WaiterBite("rind", Material.YELLOW_WOOL, 0.0, 0.071, 0.0, 0.278, 0.052, 0.181),
        WaiterBite("tip", Material.YELLOW_CONCRETE, -0.153, 0.073, 0.0, 0.028, 0.038, 0.069),
        WaiterBite("leaf", Material.GREEN_WOOL, 0.148, 0.084, -0.057, 0.065, 0.025, 0.113, 32f),
        WaiterBite("pith", Material.SMOOTH_QUARTZ, 0.0, 0.101, 0.0, 0.252, 0.012, 0.151),
        WaiterBite("pulp1", Material.GOLD_BLOCK, -0.076, 0.112, -0.006, 0.058, 0.01, 0.096, 19f),
        WaiterBite("pulp2", Material.YELLOW_CONCRETE, 0.0, 0.113, 0.006, 0.053, 0.012, 0.112),
        WaiterBite("pulp3", Material.GOLD_BLOCK, 0.076, 0.112, -0.006, 0.058, 0.01, 0.096, -19f),
    ),
    "herbs" to listOf(
        WaiterBite("stem", Material.GREEN_CONCRETE, 0.0, 0.014, 0.062, 0.038, 0.028, 0.159),
        WaiterBite("tie", Material.YELLOW_TERRACOTTA, 0.0, 0.023, 0.075, 0.065, 0.042, 0.025),
        WaiterBite("leaf1", Material.GREEN_WOOL, -0.065, 0.03, -0.012, 0.177, 0.052, 0.066, 29f),
        WaiterBite("leaf2", Material.LIME_TERRACOTTA, 0.066, 0.033, -0.006, 0.181, 0.045, 0.071, -32f),
        WaiterBite("leaf3", Material.LIME_CONCRETE, -0.028, 0.066, -0.069, 0.066, 0.035, 0.161, -17f),
        WaiterBite("leaf4", Material.GREEN_CONCRETE, 0.037, 0.065, -0.072, 0.068, 0.032, 0.134, 20f),
    ),
    "egg" to listOf(
        WaiterBite("white", Material.WHITE_WOOL, 0.0, 0.017, 0.0, 0.275, 0.034, 0.154),
        WaiterBite("white2", Material.SMOOTH_QUARTZ, -0.012, 0.021, 0.0, 0.207, 0.038, 0.195),
        WaiterBite("yolk", Material.YELLOW_CONCRETE, -0.017, 0.063, 0.0, 0.118, 0.046, 0.105),
        WaiterBite("glint", Material.YELLOW_WOOL, -0.039, 0.09, -0.019, 0.033, 0.008, 0.024),
    ),
    "steak" to listOf(
        WaiterBite("meat", Material.RED_TERRACOTTA, 0.0, 0.036, 0.0, 0.275, 0.072, 0.148),
        WaiterBite("crust", Material.BROWN_TERRACOTTA, -0.02, 0.041, 0.0, 0.183, 0.081, 0.199),
        WaiterBite("grill1", Material.BLACK_TERRACOTTA, -0.07, 0.085, 0.0, 0.019, 0.007, 0.136, 19f),
        WaiterBite("grill2", Material.BLACK_TERRACOTTA, -0.011, 0.085, 0.0, 0.019, 0.007, 0.136, 19f),
        WaiterBite("grill3", Material.BLACK_TERRACOTTA, 0.044, 0.085, 0.0, 0.019, 0.007, 0.13, 19f),
    ),
    "bacon" to listOf(
        WaiterBite("rasher1", Material.RED_TERRACOTTA, -0.1, 0.022, 0.0, 0.1, 0.044, 0.112),
        WaiterBite("rasher2", Material.RED_CONCRETE, 0.0, 0.022, 0.0, 0.1, 0.044, 0.112),
        WaiterBite("rasher3", Material.RED_TERRACOTTA, 0.1, 0.022, 0.0, 0.1, 0.044, 0.112),
        WaiterBite("fat1", Material.WHITE_TERRACOTTA, -0.1, 0.049, 0.009, 0.1, 0.01, 0.031),
        WaiterBite("fat2", Material.PINK_WOOL, 0.0, 0.049, 0.0, 0.1, 0.01, 0.028),
        WaiterBite("fat3", Material.WHITE_TERRACOTTA, 0.1, 0.049, -0.012, 0.1, 0.01, 0.028),
    ),
    "potato" to listOf(
        WaiterBite("skin1", Material.YELLOW_TERRACOTTA, -0.1, 0.035, 0.0, 0.1, 0.07, 0.113),
        WaiterBite("skin2", Material.YELLOW_TERRACOTTA, 0.0, 0.044, 0.0, 0.1, 0.088, 0.151),
        WaiterBite("skin3", Material.YELLOW_TERRACOTTA, 0.1, 0.035, 0.0, 0.1, 0.07, 0.113),
        WaiterBite("flesh1", Material.YELLOW_WOOL, -0.094, 0.079, 0.0, 0.07, 0.018, 0.086),
        WaiterBite("flesh2", Material.YELLOW_WOOL, 0.0, 0.098, 0.0, 0.084, 0.02, 0.118),
        WaiterBite("flesh3", Material.YELLOW_WOOL, 0.094, 0.079, 0.0, 0.07, 0.018, 0.086),
    ),
)

internal val waiterPlaceSetting = listOf(
    WaiterBite("napkin", Material.RED_WOOL, 0.0, 0.007, 0.0, 0.158, 0.014, 0.322),
    WaiterBite("stripe", Material.SMOOTH_QUARTZ, -0.059, 0.016, 0.0, 0.012, 0.004, 0.32),
    WaiterBite("handle", Material.DARK_OAK_PLANKS, 0.012, 0.024, 0.054, 0.026, 0.02, 0.153),
    WaiterBite("neck", Material.IRON_BLOCK, 0.012, 0.023, -0.044, 0.065, 0.018, 0.047),
    WaiterBite("tine1", Material.IRON_BLOCK, -0.013, 0.022, -0.099, 0.014, 0.016, 0.064),
    WaiterBite("tine2", Material.IRON_BLOCK, 0.012, 0.022, -0.099, 0.014, 0.016, 0.064),
    WaiterBite("tine3", Material.IRON_BLOCK, 0.037, 0.022, -0.099, 0.014, 0.016, 0.064),
)

internal data class WaiterFoodPose(val anchor: OriginDiningPoint, val pieces: List<WaiterBite>)

private fun Double.progress(start: Double, end: Double): Double = ((this - start) / (end - start)).coerceIn(0.0, 1.0)

private fun WaiterBite.resize(k: Double) = copy(
    x = x * k, y = y * k, z = z * k, w = w * k, h = h * k, d = d * k,
)

/** The counter, the in-flight food and the finished serving use the same local cuboids. */
internal fun waiterFoodPose(
    ingredient: String, source: OriginDiningPoint, plateTop: OriginDiningPoint, progress: Double,
    dish: String,
): WaiterFoodPose {
    val p = progress.coerceIn(0.0, 1.0)
    val raw = waiterFood.getValue(ingredient)
    val start = source.copy(y = source.y - 0.015)
    val cutting = ingredient == "bacon" || ingredient == "potato"
    val seasoning = ingredient == "herbs" || ingredient == "lemon"
    val pour = p.progress(0.30, 0.76)
    val finish = p.progress(0.76, 1.0)
    // The existing fish plate is 18 × 14 model pixels at GROUND scale .5 and entity scale .65.
    val centre = if (dish == "fish") waiterStationLocal(plateTop, forward = 0.037) else plateTop
    val target = when {
        cutting -> waiterStationLocal(plateTop, forward = 0.154)
        ingredient == "lemon" -> waiterStationLocal(plateTop, right = -0.034, forward = -0.079)
            .let { it.copy(yaw = it.yaw + 17f) }
        else -> centre
    }
    val anchor = if (seasoning) {
        val shake = sin(PI * pour * 4) * sin(PI * pour)
        val above = waiterStationLocal(centre, right = (pour - 0.5) * 0.16 + 0.053 * shake,
            up = 0.31 + 0.031 * shake)
        if (p < 0.76) waiterStationTravel(start, above, p / 0.30, 0.053)
        else waiterStationTravel(above, target, finish)
    } else waiterStationTravel(start, target, if (cutting) p.progress(0.54, 1.0) else p, 0.17)
    val parts = when {
        cutting -> cutFood(raw, p)
        ingredient == "lemon" -> squeezeLemon(raw, pour, finish)
        ingredient == "herbs" -> scatterHerbs(raw, p, anchor, centre, dish)
        ingredient == "fish" -> raw.map { it.resize(1.0 - 0.14 * p) }
        else -> raw
    }
    return WaiterFoodPose(anchor, parts)
}

private fun cutFood(raw: List<WaiterBite>, p: Double) = buildList {
    val serve = p.progress(0.54, 1.0)
    raw.forEachIndexed { index, piece ->
        val side = index % 3 - 1
        val spread = p.progress(if (side < 0) 0.16 else 0.39, if (side < 0) 0.26 else 0.49)
        val cut = piece.resize(1.0 - 0.36 * serve)
        add(cut.copy(x = cut.x + side * spread * 0.024))
    }
    if (p in 0.015..0.54) {
        val blade = (p - 0.16).let { minOf(kotlin.math.abs(it), kotlin.math.abs(it - 0.23)) }
        val lift = blade.progress(0.0, 0.115) * 0.143
        val x = -0.05 + 0.10 * p.progress(0.24, 0.31)
        add(WaiterBite("blade", Material.IRON_BLOCK, x, lift + 0.046, 0.0, 0.012, 0.092, 0.194))
        add(WaiterBite("grip", Material.DARK_OAK_PLANKS, x, lift + 0.078, 0.163, 0.035, 0.038, 0.132))
    }
}

private fun squeezeLemon(raw: List<WaiterBite>, pour: Double, finish: Double) = buildList {
    val press = 1.0 - sin(PI * pour) * 0.36
    for (piece in raw) {
        val wedge = piece.resize(1.0 - 0.61 * finish)
        add(wedge.copy(w = wedge.w * press, x = wedge.x * press))
    }
    // Stagger the five drops so at most four are in flight alongside the eight-piece wedge.
    for (i in 0..4) {
        val fall = (pour - 0.12 * i) / 0.47
        if (fall > 0.0 && fall <= 1.0) add(WaiterBite("juice$i", Material.YELLOW_WOOL,
            0.033 * sin(i * 5.0), -0.021 - 0.196 * fall * fall, 0.027 * sin(i * 4.0), 0.023, 0.041, 0.023))
    }
}

private fun scatterHerbs(raw: List<WaiterBite>, p: Double, anchor: OriginDiningPoint, plate: OriginDiningPoint,
    dish: String) = buildList {
    val shrink = p.progress(0.51, 0.78)
    if (shrink < 1.0) raw.forEach { add(it.resize(1.0 - shrink)) }
    val yaw = Math.toRadians(plate.yaw.toDouble())
    val offset = (plate.x - anchor.x) * kotlin.math.cos(yaw) + (plate.z - anchor.z) * sin(yaw)
    for (i in 0..5) {
        val f = (p - 0.31 - 0.067 * i) / 0.28
        if (f < 0.0) continue
        val t = f.coerceAtMost(1.0)
        val x = -0.09 + 0.033 * i
        val height = when (dish) {
            "fish" -> 0.077 * 0.86
            "egg" -> if (x in -0.076..0.042) 0.086 else 0.040
            else -> if (x <= 0.071) 0.0815 else 0.072
        }
        add(WaiterBite("pinch$i", if (i % 2 == 0) Material.GREEN_WOOL else Material.LIME_CONCRETE,
            (offset + x) * t, (plate.y + height + 0.007 - anchor.y) * t * t, 0.04 * sin(i * 4.0),
            0.032, 0.014, 0.023, 24f * i))
    }
}

internal fun waiterSoap(action: OriginWaiterWash, p: Double): List<WaiterBite> {
    if (action == OriginWaiterWash.SCRAPE) return emptyList()
    val wet = when (action) {
        OriginWaiterWash.DRY -> 1.0 - p.progress(0.12, 0.47)
        else -> p.progress(0.12, 0.40)
    }
    if (wet <= 0.0) return emptyList()
    val foam = action == OriginWaiterWash.SOAP
    return (0..3).map { i ->
        val width = (0.045 + 0.018 * (i % 2)) * wet
        val height = if (foam) width * 0.66 else 0.009
        WaiterBite("wet$i", if (foam && i != 1) Material.WHITE_WOOL else Material.LIGHT_BLUE_STAINED_GLASS,
            0.088 * sin(i * 4.0), height * 0.5, 0.102 * kotlin.math.cos(i * 4.0), width, height, width * 0.83)
    }
}
