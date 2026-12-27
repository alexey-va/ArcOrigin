package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal fun deskGesture(id: Int, variant: Int, idle: ScribePose, tick: Int): ArtisanFrame {
    require(variant in 0..1)
    return ScribeGesture(idle, tick).run {
        when (id) {
            393 -> if (variant == 0) readRoute() else tieParcel()
            402 -> if (variant == 0) checkCrystal() else trimQuill()
            399 -> if (variant == 0) inspectEmerald() else turnGlass()
            else -> error("No desk gesture for NPC $id")
        }
    }
}

/** Hold a rigid object about its actual grip. Side, up and forward use the same axes as ScribeGesture. */
private class DeskProp(
    val actor: ScribeGesture, val grip: JobPoint, val scale: Double, val yaw: Double = .0, val pitch: Double = .0,
) {
    private val cy = cos(yaw)
    private val sy = sin(yaw)
    private val cp = cos(pitch)
    private val sp = sin(pitch)

    fun at(side: Double, up: Double, forward: Double): JobPoint {
        val z = up * sp + forward * cp
        val v = actor.point(side * cy - z * sy, up * cp - forward * sp, z * cy + side * sy) - actor.idle.feet
        return grip.offset(v.x * scale, v.y * scale, v.z * scale)
    }

    fun part(key: String, mat: Material, side: Double, up: Double, forward: Double, w: Double, h: Double, d: Double) {
        if (scale > .0 && h > .0) actor.block(key, mat, at(side, up, forward), w * scale, h * scale, d * scale, yaw, pitch)
    }
}

/** Unroll a dispatch map, follow the route across the sheet and roll it up from the left. */
private fun ScribeGesture.readRoute(): ArtisanFrame {
    val reach = hold(0, 14, 50, 64)
    val spread = hold(14, 24, 40, 50)
    val scan = ease(23, 38)
    val width = .209 + .444 * spread
    val center = (.065 - .130 * scan) * spread
    fun hand(rest: JobPoint, side: Int) = mix(rest,
        point(center + side * width / 2, 1.075 + .164 * spread, .403 + .102 * spread), reach)
    val r = hand(rightRest, 1)
    val l = hand(leftRest, -1)
    val map = DeskProp(this, r, hold(6, 14, 50, 58), pitch = .21 + .19 * spread)
    map.part("route", Material.SMOOTH_SANDSTONE, -width / 2, .0, .0, width, .347, .021)
    map.part("origin", Material.SPRUCE_PLANKS, .0, .0, .0, .064, .441, .065)
    map.part("destination", Material.SPRUCE_PLANKS, -width, .0, .0, .064, .441, .065)
    map.part("road", Material.CYAN_TERRACOTTA, -width * .49, .027, .015, width * .61, .032, .010)
    map.part("pin", Material.RED_CONCRETE, -width * .771, .027, .025, .078, .077, .012)
    return finish(r, l, mix(idle.look, mix(r, l, .20 + .56 * scan), hold(4, 17, 47, 60)), -.026 * reach + .041 * spread)
}

/** The left palm props up a box while the right winds a ribbon down its face in two pulls and tucks it under. */
private fun ScribeGesture.tieParcel(): ArtisanFrame {
    val lift = hold(0, 14, 50, 64)
    val length = .125 * ease(20, 29) + .095 * ease(33, 41)
    val tuck = ease(41, 45)
    val l = mix(leftRest, point(-.190, 1.028 + .016 * tuck, .424), lift)
    val box = DeskProp(this, l, hold(4, 14, 50, 60))
    box.part("parcel", Material.STRIPPED_BIRCH_WOOD, .106, .200, .0, .434, .220, .250)
    box.part("address", Material.WHITE_WOOL, -.004, .213, .129, .128, .087, .010)
    box.part("ribbon", Material.RED_WOOL, .221, .310 - length / 2, .131, .094, length, .014)
    val end = box.at(.389, .310 - length - .049 * tuck, .171 - .155 * ease(45, 50))
    val r = mix(rightRest, end, hold(5, 20, 50, 63))
    val spool = DeskProp(this, r, hold(7, 17, 48, 57))
    spool.part("bobbin", Material.DARK_OAK_PLANKS, -.079, .0, .0, .293, .043, .043)
    spool.part("roll", Material.RED_WOOL, -.168, .0, .0, .108, .087, .087)
    return finish(r, l, mix(idle.look, box.at(.221, .308 - length, .133), hold(6, 18, 48, 60)),
        .010 * lift, .025 * tuck * lift, -6.0 * lift)
}

/** Lift the stone into the light, shade the eyes with the free hand and turn one facet past the light. */
private fun ScribeGesture.checkCrystal(): ArtisanFrame {
    val lift = hold(0, 17, 47, 64)
    val shade = hold(7, 25, 39, 57)
    val scan = 2 * ease(23, 39) - 1
    val r = mix(rightRest, point(.381 + .084 * scan, 1.255 + .145 * shade, .446 + .039 * shade), lift)
    val l = mix(leftRest, point(-.195 + .030 * scan - .076 * sin(PI * shade), 1.772, .456), shade)
    val gem = DeskProp(this, r, hold(5, 14, 50, 59), .73 * scan, .23 * scan)
    gem.part("socket", Material.GOLD_BLOCK, .0, .090, .0, .136, .075, .134)
    gem.part("crystal", Material.AMETHYST_BLOCK, .0, .211, .0, .162, .188, .159)
    gem.part("point", Material.BUDDING_AMETHYST, .0, .333, .0, .097, .080, .098)
    gem.part("glint", Material.PEARLESCENT_FROGLIGHT, .048 * scan, .216 + .042 * scan,
        .082, .041, .082, .012)
    return finish(r, l, mix(idle.look, gem.at(.0, .238, .0), hold(4, 18, 46, 60)), -.057 * shade, .0, 6 * scan * lift)
}

/** Three cuts across the whetstone. The front corner of the nib clears it on every return stroke. */
private fun ScribeGesture.trimQuill(): ArtisanFrame {
    val l = mix(leftRest, point(-.130, 1.017, .473), hold(0, 14, 50, 64))
    val stone = DeskProp(this, l, hold(4, 13, 51, 60))
    stone.part("stone", Material.POLISHED_ANDESITE, .121, .122, .0, .346, .066, .179)
    val reset = ease(22, 26) + ease(32, 36) + ease(42, 47)
    val stroke = ease(16, 22) + ease(26, 32) + ease(36, 42) - reset
    val tilt = .873 + .155 * stroke
    val tip = point(-.027 + .152 * stroke, 1.172 + .019 * sin(tilt) + .055 * abs(sin(PI * reset)), .473)
    val target = DeskProp(this, tip, 1.0, -PI / 2, tilt).at(.0, .202, .0)
    val r = mix(rightRest, target, hold(3, 16, 47, 61))
    val pen = DeskProp(this, r, hold(6, 15, 48, 57), -PI / 2, tilt)
    pen.part("nib", Material.IRON_BLOCK, .0, -.153, .0, .043, .098, .038)
    pen.part("shaft", Material.GOLD_BLOCK, .0, .022, .0, .037, .252, .036)
    pen.part("plume", Material.WHITE_WOOL, .0, .219, .0, .046, .211, .126)
    pen.part("feather-tip", Material.OXIDIZED_COPPER, .0, .356, .024, .044, .078, .077)
    return finish(r, l, mix(idle.look, tip, hold(6, 16, 47, 60)), -.037 * hold(0, 14, 50, 64) + .019 * stroke)
}

/** Kaspar sights along a brass loupe, moves the emerald into focus and pulls it away for comparison. */
private fun ScribeGesture.inspectEmerald(): ArtisanFrame {
    val lift = hold(0, 15, 49, 64)
    val focus = hold(17, 28, 38, 48)
    val check = hold(25, 33, 35, 44)
    val r = mix(rightRest, point(.265 - .141 * focus, 1.090 + .215 * focus, .454 + .012 * focus), lift)
    val l = mix(leftRest, point(-.221 + .135 * check, 1.175 + .164 * focus, .417 + .126 * focus), lift)
    val lens = DeskProp(this, r, hold(6, 15, 46, 57), .39 * (1 - focus))
    lens.part("loupe-handle", Material.DARK_OAK_PLANKS, .0, .027, .0, .060, .224, .058)
    lens.part("loupe-rim", Material.GOLD_BLOCK, .0, .230, .0, .232, .229, .044)
    lens.part("lens", Material.LIGHT_BLUE_CONCRETE, .0, .230, .0, .183, .181, .049)
    lens.part("reflection", Material.QUARTZ_BLOCK, .052, .273, .026, .026, .062, .009)
    val gem = DeskProp(this, l, hold(3, 12, 49, 58), .28 + .73 * check)
    gem.part("emerald", Material.EMERALD_BLOCK, .049, .152, .0, .127, .130, .127)
    return finish(r, l, mix(idle.look, gem.at(.049, .152, .0), hold(5, 17, 47, 59)), -.032 * lift - .025 * focus)
}

/** Turn the glass end over end. The sand stays with the old bottom until inversion, then changes bulbs. */
private fun ScribeGesture.turnGlass(): ArtisanFrame {
    val lift = hold(0, 15, 49, 64)
    val angle = PI * ease(16, 32)
    val flow = ease(32, 48)
    val side = .175 + .092 * sin(angle)
    val y = 1.153 + .034 * sin(angle)
    val r = mix(rightRest, point(side, y + .182 * cos(angle), .483 + .038 * cos(angle)), lift)
    val l = mix(leftRest, point(-side, y - .182 * cos(angle), .483 - .038 * cos(angle)), lift)
    val reveal = hold(7, 15, 49, 57)
    val glass = DeskProp(this, mix(r, l, .5 * reveal), reveal, -PI / 2, angle)
    glass.part("crown", Material.DARK_OAK_PLANKS, .0, .182, .0, .249, .046, .252)
    glass.part("foot", Material.DARK_OAK_PLANKS, .0, -.182, .0, .249, .046, .252)
    glass.part("throat", Material.LIGHT_BLUE_STAINED_GLASS, .0, .0, .0, .102, .318, .107)
    val upper = .025 + .102 * flow
    val lower = .127 - .102 * flow
    glass.part("top-sand", Material.YELLOW_CONCRETE, .0, .159 - upper / 2, .0, .158, upper, .165)
    glass.part("base-sand", Material.YELLOW_CONCRETE, .0, -.159 + lower / 2, .0, .158, lower, .165)
    val sand = glass.at(.0, -.113 + .226 * flow, .0)
    return finish(r, l, mix(idle.look, sand, hold(4, 16, 48, 60)), -.029 * lift + .012 * flow * lift)
}
