package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Centres in stage coordinates. Positive Z faces the audience, roll rotates about the part's own centre. */
internal data class TheatrePart(
    val key: String,
    val material: Material,
    val x: Double,
    val y: Double,
    val z: Double,
    val width: Double,
    val height: Double,
    val depth: Double,
    val item: Boolean = false,
    val roll: Double = 0.0,
    val light: Int? = null,
)

private const val DECK = 0.93
private val sides = intArrayOf(-1, 1)

private fun MutableList<TheatrePart>.box(
    key: String, material: Material, x: Double, y: Double, z: Double,
    width: Double, height: Double, depth: Double, roll: Double = 0.0, light: Int? = null,
) {
    add(TheatrePart(key, material, x, y, z, width, height, depth, roll = roll, light = light))
}

private fun MutableList<TheatrePart>.sprite(
    key: String, material: Material, x: Double, y: Double, z: Double, size: Double,
    roll: Double = 0.0, light: Int? = null,
) {
    add(TheatrePart(key, material, x, y, z, size, size, size, item = true, roll = roll, light = light))
}

private fun Double.ease(from: Double, to: Double): Double {
    val u = ((this - from) / (to - from)).coerceIn(0.0, 1.0)
    return u * u * (3 - 2 * u)
}

private val wagon = buildList {
    box("chassis", Material.DARK_OAK_PLANKS, 0.0, 0.575, -0.07, 4.93, 0.37, 2.03)
    box("deck", Material.SPRUCE_PLANKS, 0.0, 0.8, -0.045, 5.09, 0.16, 2.27)
    box("boards", Material.OAK_PLANKS, 0.0, 0.905, -0.045, 5.14, 0.05, 2.32)
    box("night", Material.BLUE_TERRACOTTA, 0.0, 1.96, -1.08, 4.64, 2.06, 0.16)
    for (s in sides) {
        val x = s * 1.71
        box("axle.$s", Material.STRIPPED_DARK_OAK_WOOD, x, 0.45, -0.02, 0.25, 0.23, 2.39)
        for (face in sides) {
            // The dark rim occupies 15 by 10 texels. Stretch it into a round wheel behind the wooden spokes.
            add(TheatrePart("wheel.$s.$face", Material.MUSIC_DISC_13, x, 0.45, 1.195 * face, 0.96, 1.44, 1.44, item = true))
        }
        for (i in 0..2) {
            box("spoke.$s.$i", Material.STRIPPED_ACACIA_WOOD, x, 0.45, 1.235 + i * 0.007, 0.704, 0.075, 0.09, i * PI / 3)
        }
        box("hub.$s", Material.STRIPPED_OAK_WOOD, x, 0.45, 1.307, 0.239, 0.239, 0.106, PI / 4)
        box("pin.$s", Material.GOLD_BLOCK, x, 0.45, 1.374, 0.127, 0.127, 0.06)
        box("side.$s", Material.MANGROVE_PLANKS, s * 2.265, 1.955, -0.145, 0.23, 2.05, 2.04)
        box("post.$s", Material.STRIPPED_DARK_OAK_LOG, s * 2.31, 1.96, 0.91, 0.28, 2.06, 0.28)
        box("shoe.$s", Material.STRIPPED_OAK_WOOD, s * 2.31, 1.035, 0.91, 0.4, 0.21, 0.405)
        box("rod.$s", Material.STRIPPED_BAMBOO_BLOCK, s * 2.31, 2.735, 1.225, 0.055, 0.302, 0.055)
        box("lamp.$s", Material.LANTERN, s * 2.31, 2.43, 1.225, 0.88, 0.88, 0.88, light = 15)
        box("flagpole.$s", Material.STRIPPED_BAMBOO_BLOCK, s * 2.12, 3.42, 1.046, 0.068, 0.36, 0.068)
        box("flag.$s", Material.RED_WOOL, s * 2.336, 3.427, 1.046, 0.364, 0.262, 0.055)
    }
    box("cornice", Material.DARK_OAK_PLANKS, 0.0, 2.975, 0.0, 5.25, 0.19, 2.54)
    box("gilt", Material.GOLD_BLOCK, 0.0, 3.093, 0.0, 5.29, 0.046, 2.59)
    box("canopy", Material.CYAN_WOOL, 0.0, 3.193, 0.0, 5.12, 0.154, 2.3)
    box("ridge", Material.WARPED_PLANKS, 0.0, 3.32, 0.0, 5.08, 0.1, 1.48)
    box("valance", Material.MANGROVE_PLANKS, 0.0, 2.81, 1.03, 5.06, 0.14, 0.229)
    for (i in -4..4) {
        if (i == 0) continue
        box("swag.$i", Material.RED_WOOL, i * 0.552, 2.769, 1.059, 0.31, 0.222, 0.263)
        if (i % 2 == 0) box("bulb.$i", Material.OCHRE_FROGLIGHT, i * 0.552, 2.982, 1.286, 0.108, 0.108, 0.064, light = 15)
    }
    box("crest.rim", Material.STRIPPED_DARK_OAK_WOOD, 0.0, 3.117, 1.278, 0.681, 0.681, 0.129, PI / 4)
    box("crest.gold", Material.GOLD_BLOCK, 0.0, 3.117, 1.345, 0.58, 0.58, 0.094, PI / 4)
    box("crest.sky", Material.BLUE_TERRACOTTA, 0.0, 3.117, 1.389, 0.474, 0.474, 0.061, PI / 4)
    sprite("crest.star", Material.NETHER_STAR, 0.0, 3.12, 1.432, 0.55, light = 15)
}

private val moon = buildList {
    // Five stepped strokes leave a real opening between the tips, even when seen from the side.
    box("moon.arc", Material.YELLOW_WOOL, 0.91, 2.392, -0.91, 0.136, 0.326, 0.105, light = 14)
    box("moon.brow", Material.YELLOW_WOOL, 1.017, 2.578, -0.908, 0.231, 0.097, 0.103, light = 14)
    box("moon.tip", Material.YELLOW_WOOL, 1.131, 2.659, -0.906, 0.133, 0.078, 0.101, light = 14)
    box("moon.chin", Material.YELLOW_WOOL, 1.083, 2.199, -0.904, 0.365, 0.128, 0.099, light = 14)
    box("moon.horn", Material.YELLOW_WOOL, 1.271, 2.303, -0.902, 0.106, 0.146, 0.097, light = 14)
}

private val hinges = buildList {
    for (s in sides) {
        box("hinge.leaf.$s", Material.COPPER_BLOCK, s * 0.946, 0.787, 1.103, 0.252, 0.279, 0.055)
        box("hinge.pin.$s", Material.GOLD_BLOCK, s * 0.946, 0.804, 1.157, 0.396, 0.09, 0.099)
    }
}

private val harness = buildList {
    for (s in sides) {
        box("harness.$s", Material.STRIPPED_ACACIA_WOOD, s * 2.31, 1.524, 1.082, 0.112, 0.758, 0.095)
        sprite("bell.$s", Material.BELL, s * 2.31, 1.506, 1.151, 0.385, light = 12)
    }
}

private fun MutableList<TheatrePart>.supper(t: Double) {
    val serve = t.ease(4.6, 6.21) * (1 - t.ease(7.5, 9.0))
    val x = -1.382 + serve * 0.295
    box("plate", Material.SMOOTH_QUARTZ, x, 0.96, 0.927, 0.73, 0.06, 0.348)
    box("fish", Material.ORANGE_CONCRETE, x - 0.067, 1.056, 0.925, 0.403, 0.132, 0.217)
    box("fish.eye", Material.BLACK_TERRACOTTA, x - 0.208, 1.072, 1.042, 0.043, 0.043, 0.032)
    box("fish.tail", Material.ORANGE_TERRACOTTA, x + 0.208, 1.065, 0.925, 0.159, 0.16, 0.135, PI / 4)
    box("lemon", Material.YELLOW_WOOL, x - 0.092, 1.152, 0.916, 0.142, 0.06, 0.104)
    box("herbs", Material.LIME_WOOL, x + 0.037, 1.159, 0.96, 0.079, 0.077, 0.094, 0.37)
}

private fun podium(garden: Boolean) = buildList {
    box("plinth", Material.DARK_OAK_PLANKS, 0.0, 0.075, 0.0, 0.8, 0.15, 0.67)
    box("foot", Material.STRIPPED_BAMBOO_BLOCK, 0.0, 0.18, 0.0, 0.74, 0.06, 0.61)
    box("body", Material.BLUE_TERRACOTTA, 0.0, 0.425, 0.0, 0.66, 0.43, 0.56)
    box("trim", Material.GOLD_BLOCK, 0.0, 0.667, 0.0, 0.735, 0.054, 0.6)
    box("cap", Material.DARK_OAK_PLANKS, 0.0, 0.738, 0.0, 0.8, 0.088, 0.68)
    box("velvet", Material.RED_WOOL, 0.0, 0.798, 0.0, 0.715, 0.032, 0.6)
    for (s in sides) {
        box("flute.$s", Material.STRIPPED_BAMBOO_BLOCK, s * 0.298, 0.425, 0.286, 0.055, 0.43, 0.047)
    }
    box("medallion", Material.GOLD_BLOCK, 0.0, 0.425, 0.3, 0.21, 0.21, 0.04, PI / 4)
    relic(garden, 0.0, 0.814, 0.0, 1.0)
}

private val gardenPodium = podium(true)
private val skyPodium = podium(false)

internal fun theatreProp(garden: Boolean): List<TheatrePart> = if (garden) gardenPodium else skyPodium

internal fun theatreModel(
    seconds: Double?, wave: Boolean, garden: Boolean, meal: Boolean,
    hinge: Boolean, horse: Boolean, curtain: Boolean,
): List<TheatrePart> = buildList {
    addAll(wagon)
    val t = seconds ?: 0.0
    val open = t.ease(0.7, 3.5) * (1 - t.ease(21.7, 24.0))
    if (hinge) addAll(hinges)
    if (horse) addAll(harness)
    if (meal) supper(t)
    drapes(open, wave, curtain)
    if (open > 0) {
        addAll(moon)
        fox(t, garden)
        finale(t, garden)
    }
}

private fun MutableList<TheatrePart>.drapes(open: Double, wave: Boolean, sewn: Boolean) {
    val width = 2.17 - open * 1.79
    val fold = width / 5
    for (s in sides) {
        for (i in 0..4) {
            val shadow = i % 2 == 0
            val cloth = when {
                !sewn -> if (shadow) Material.RED_TERRACOTTA else Material.MANGROVE_PLANKS
                wave -> if (shadow) Material.CYAN_CONCRETE else Material.CYAN_WOOL
                else -> if (shadow) Material.RED_CONCRETE else Material.RED_WOOL
            }
            box("cloth.$s.$i", cloth, s * (2.17 - (i + 0.5) * fold), 1.915,
                if (shadow) 0.595 else 0.649, fold, 1.97, 0.142)
        }
        if (!sewn) continue
        box("hem.$s", Material.STRIPPED_BAMBOO_BLOCK, s * (2.17 - width / 2), 1.02, 0.698, width - 0.014, 0.061, 0.071)
        for (i in 0..2) {
            val x = s * (2.17 - width * (i + 0.5) / 3)
            if (wave) {
                val lean = if (i == 1) -s else s
                box("wave.$s.$i", Material.YELLOW_WOOL, x, 1.285, 0.734 + 0.006 * (i % 2) + 0.002 * s, width * 0.344, 0.054, 0.036, lean * 0.29)
            } else {
                sprite("embroidery.$s.$i", Material.NETHER_STAR, x, 1.31 + 0.24 * (i % 2), 0.751, 0.294 - 0.166 * open)
            }
        }
    }
}

private val flowers = listOf(Material.PINK_TULIP, Material.CORNFLOWER, Material.OXEYE_DAISY,
    Material.ALLIUM, Material.ORANGE_TULIP, Material.AZURE_BLUET)

// Irregular spacing frames the ears and the crescent at the player's eye line.
private val starsLeft = listOf(-1.63 to 2.45, -1.08 to 2.32, -1.78 to 1.94, -1.45 to 1.555, -0.83 to 1.294)
private val starsRight = listOf(0.512 to 2.576, 1.67 to 2.405, 1.29 to 1.805, 0.771 to 1.435, 1.703 to 1.332)

private fun MutableList<TheatrePart>.finale(t: Double, garden: Boolean) {
    if (t <= 11.55 || t >= 22.0) return
    for (s in sides) {
        for (i in 0..4) {
            val start = 11.55 + i * 0.508 + if (s < 0) 0.28 else 0.0
            val p = t.ease(start, start + 1.17) * (1 - t.ease(20.8, 22.0))
            if (p <= 0) continue
            if (garden) {
                val h = p * (0.672 + (i * 3 + s + 5) % 5 * 0.177)
                val width = 0.84 * p
                box("garden.$s.$i", flowers[(i + s + 1) % flowers.size], s * (0.779 + i * 0.231),
                    DECK + h / 2, -0.37 + (i % 3) * 0.223, width, h, width)
            } else {
                val breath = sin(t * 3.13 + i * 2.15 + s)
                val (x, y) = if (s < 0) starsLeft[i] else starsRight[i]
                sprite("sky.$s.$i", Material.NETHER_STAR, 0.48 + (x - 0.48) * p,
                    2.12 + (y + breath * 0.049 - 2.12) * p + 0.38 * sin(p * PI), 0.942 - p * 1.63,
                    p * (0.327 + 0.059 * breath + 0.112 * (i % 2)), 1.25 * (1 - p) + breath * 0.13, 15)
            }
        }
    }
}

// Both the ballot exhibit and the fox's prop use the same local origin at the foot of the stem or lamp.
private fun MutableList<TheatrePart>.relic(garden: Boolean, x: Double, y: Double, z: Double, scale: Double) {
    if (!garden) {
        // The non-hanging vanilla lantern spans 0..11/16 vertically and 5/16..11/16 horizontally.
        box("relic.lamp", Material.LANTERN, x, y + 0.425 * scale, z, 1.02 * scale, 0.85 * scale, 1.02 * scale, light = 15)
        return
    }
    fun piece(id: String, mat: Material, dx: Double, dy: Double, dz: Double, w: Double, h: Double, d: Double, r: Double = 0.0) {
        box("relic.$id", mat, x + dx * scale, y + dy * scale, z + dz * scale, w * scale, h * scale, d * scale, r)
    }
    piece("stem", Material.GREEN_CONCRETE, 0.0, 0.2, 0.0, 0.05, 0.4, 0.065)
    piece("leaf", Material.LIME_WOOL, -0.07, 0.193, 0.0, 0.18, 0.072, 0.08, -0.61)
    piece("sprig", Material.MOSS_BLOCK, 0.078, 0.11, 0.0, 0.185, 0.068, 0.09, 0.67)
    piece("petals", Material.MAGENTA_WOOL, 0.0, 0.426, 0.0, 0.305, 0.305, 0.114)
    piece("corolla", Material.PINK_WOOL, 0.0, 0.426, 0.02, 0.284, 0.284, 0.128, PI / 4)
    piece("heart", Material.GOLD_BLOCK, 0.0, 0.426, 0.093, 0.143, 0.143, 0.066)
}

private fun MutableList<TheatrePart>.fox(t: Double, garden: Boolean) {
    val walk = t.ease(2.6, 5.3) * (1 - t.ease(20.95, 22.78))
    val sniff = t.ease(5.5, 6.43) * (1 - t.ease(6.96, 7.94))
    val reach = t.ease(7.5, 8.7) * (1 - t.ease(8.86, 10.1))
    val lift = t.ease(8.65, 11.6) * (1 - t.ease(17.88, 19.5))
    val bow = t.ease(19.05, 19.87) * (1 - t.ease(20.32, 21.05))
    val hop = t.ease(11.25, 11.62) * (1 - t.ease(11.62, 12.02))
    val step = sin(walk * PI * 6)
    val x = -0.28 - 0.28 * sniff + 0.22 * reach + 0.1 * lift + 0.04 * step
    val feet = DECK + if (hop > 0.01) 0.13 * hop else 0.0
    val y = feet + 0.042 * abs(step)
    val z = -0.19 + walk * 0.88
    val dip = 0.18 * bow + 0.12 * sniff + 0.065 * reach
    val chest = y + 0.49 - dip * 0.66 + 0.013 * sin(3.21 * t)
    val soot = Material.BLACK_TERRACOTTA
    val cream = Material.SMOOTH_SANDSTONE
    val fur = Material.ORANGE_CONCRETE
    val wag = 0.13 * sin(t * 3.36) + 0.26 * bow - 0.12 * lift
    for (i in 0..4) {
        val a = 0.075 + i * 0.215 + wag - 0.18 * sniff
        val radius = 0.18 + i * 0.188
        val h = when (i) {
            0, 4 -> 0.22
            2 -> 0.4
            else -> 0.32
        }
        box("tail.$i", if (i > 2) cream else Material.ORANGE_WOOL, x - radius * cos(a * 0.62),
            y + 0.3 + radius * sin(a * 0.62), z - 0.18 - i * 0.025, 0.274, h, 0.28, -a)
    }
    for (s in sides) {
        val up = if (step * s > 0.02) step * s * 0.077 else 0.0
        box("foot.$s", soot, x + s * 0.153, feet + 0.105 + up, z + 0.121 + s * step * 0.061, 0.202, 0.21, 0.303)
    }
    box("body", fur, x, chest - 0.04, z, 0.522, 0.56, 0.413)
    // The white bib folds up as the puppet crouches, clear of the raised boot.
    val bibTop = chest + 0.1415
    val bibBottom = maxOf(chest - 0.2415, feet + 0.222 + abs(step) * 0.077)
    box("bib", cream, x, (bibTop + bibBottom) / 2, z + 0.211, 0.318, bibTop - bibBottom, 0.064)
    box("scarf", Material.CYAN_WOOL, x, chest + 0.137, z + 0.013, 0.643, 0.147, 0.546)
    box("scarf.end", Material.LIGHT_BLUE_WOOL, x - 0.183, chest + 0.012, z + 0.29, 0.135, 0.302, 0.064, -0.53 + 0.15 * sin(3 * t))
    box("scarf.pin", Material.GOLD_BLOCK, x - 0.048, chest + 0.134, z + 0.31, 0.101, 0.101, 0.065, PI / 4)
    val wave = t.ease(3.75, 4.68) * (1 - t.ease(5.12, 5.72))
    for (s in sides) {
        val r = if (s < 0) -0.29 - wave * (1.84 + 0.4 * sin(12 * t)) - 0.36 * sniff - bow * 0.58
            else 0.22 + 0.27 * sniff + 0.39 * reach + 0.68 * t.ease(8.63, 9.84) + lift * (1.4 + 0.13 * sin(t * 3.4))
        val shoulder = x + s * 0.273
        box("arm.$s", fur, shoulder + 0.142 * sin(r), chest - 0.142 * cos(r), z + 0.052, 0.161, 0.334, 0.203, r)
        val handX = shoulder + 0.333 * sin(r)
        val handY = chest - 0.333 * cos(r)
        box("paw.$s", soot, handX, handY, z + 0.1, 0.151, 0.149, 0.19, r)
        if (s > 0) {
            val show = t.ease(7.2, 8.3) * (1 - t.ease(21.3, 22.2))
            if (show > 0) {
                val take = t.ease(8.2, 8.85)
                relic(garden, 0.49 + (handX + 0.104 - 0.49) * take,
                    DECK + (handY - DECK - 0.037) * take, z + 0.2, 0.23 + show * 0.68)
            }
        }
    }

    val tilt = 0.075 * sin(t * 2.67) + 0.233 * sniff - 0.16 * reach + 0.2 * bow
    val hx = x - 0.132 * sniff + 0.071 * reach - 0.061 * bow
    val hy = chest + 0.502 - dip * 0.75
    val hz = z + 0.092 + 0.15 * bow + 0.081 * sniff
    val cosTilt = cos(tilt)
    val sinTilt = sin(tilt)
    fun head(id: String, mat: Material, dx: Double, dy: Double, dz: Double, w: Double, h: Double, d: Double, r: Double = 0.0) {
        box("fox.$id", mat, hx + dx * cosTilt - dy * sinTilt, hy + dx * sinTilt + dy * cosTilt,
            hz + dz, w, h, d, tilt + r)
    }
    head("head", fur, 0.0, 0.0, 0.0, 0.839, 0.558, 0.59)
    head("crown", Material.ORANGE_WOOL, 0.0, 0.246, 0.025, 0.729, 0.132, 0.492)
    head("muzzle", cream, 0.0, -0.16, 0.335, 0.386, 0.201, 0.205)
    head("nose", Material.BLACK_CONCRETE, 0.0, -0.119, 0.457, 0.129, 0.093, 0.078)
    head("smile", Material.RED_TERRACOTTA, 0.0, -0.206, 0.447, 0.086, 0.037, 0.032)
    val blink = (t + 0.11) % 3.67 < 0.134 || bow > 0.63
    for (s in sides) {
        head("ear.$s", fur, s * 0.291, 0.354, 0.023, 0.227, 0.271, 0.232, -s * 0.145)
        head("ear.tip.$s", soot, s * 0.317, 0.522, 0.022, 0.137, 0.122, 0.18, -s * 0.145)
        head("ear.inner.$s", Material.PINK_WOOL, s * 0.29, 0.358, 0.145, 0.113, 0.153, 0.038, -s * 0.145)
        head("cheek.$s", cream, s * 0.318, -0.177, 0.175, 0.255, 0.175, 0.318)
        head("tuft.$s", cream, s * 0.452, -0.155, 0.098, 0.098, 0.098, 0.276)
        head("eye.$s", Material.BLACK_CONCRETE, s * 0.205, 0.014, 0.306, 0.102, if (blink) 0.023 else 0.137, 0.032)
        head("glint.$s", Material.WHITE_CONCRETE, s * 0.205 - 0.019, 0.05, if (blink) 0.28 else 0.327, 0.037, 0.044, 0.012)
        head("brow.$s", Material.YELLOW_TERRACOTTA, s * 0.206, 0.137, 0.3, 0.121, 0.031, 0.022)
    }
}
