package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val GESTURE_TICKS = 64

/** All grips are actor-relative, in blocks. A positive side points towards the actor's right hand. */
internal class ScribeGesture(val idle: ScribePose, val t: Int) {
    private val theta = Math.toRadians(idle.yaw)
    private val right = -cos(theta)
    private val forward = -sin(theta)
    val rightRest = scribeRestHand(idle, true)
    val leftRest = scribeRestHand(idle, false)
    private val props = ArrayList<JobPart>(5)

    fun point(side: Double, up: Double, forward: Double) = idle.feet.offset(
        right * side + this.forward * forward, up, this.forward * side - right * forward,
    )

    fun ease(a: Int, b: Int): Double {
        val x = ((t - a).toDouble() / (b - a)).coerceIn(.0, 1.0)
        return x * x * (3 - 2 * x)
    }

    fun hold(a: Int, b: Int, c: Int, d: Int) = ease(a, b) - ease(c, d)

    fun mix(from: JobPoint, to: JobPoint, progress: Double) = from - (from - to) * progress

    fun block(key: String, material: Material, at: JobPoint, w: Double, h: Double, d: Double,
              yaw: Double = .0, pitch: Double = .0) {
        props.add(JobPart("gesture-$key", at, material, w, h, d, yaw - theta, pitch = pitch))
    }

    fun finish(right: JobPoint = rightRest, left: JobPoint = leftRest, look: JobPoint = idle.look,
               lean: Double = .0, crouch: Double = .0, turn: Double = .0) =
        if (t <= 0 || t >= GESTURE_TICKS) ArtisanFrame(idle, emptyList())
        else ArtisanFrame(idle.copy(right = right, left = left, look = look, lean = lean,
            crouch = crouch, yaw = idle.yaw + turn), props)
}

internal fun scribeGesture(id: Int, variant: Int, idle: ScribePose, tick: Int): ArtisanFrame {
    require(variant in 0..2)
    if (variant < 2) {
        when (id) {
            393, 399, 402 -> return deskGesture(id, variant, idle, tick)
            405, 411, 439 -> return diningGesture(id, variant, idle, tick)
        }
    }
    return ScribeGesture(idle, tick).run {
        when (id) {
            369 -> saddler(variant)
            393 -> straightenStack()
            399 -> dustBeard()
            402 -> conjure()
            405 -> tapKeg()
            411 -> tossDough()
            439 -> foldNapkin()
            else -> error("No counter gesture for NPC $id")
        }
    }
}

private fun ScribeGesture.saddler(variant: Int): ArtisanFrame {
    val up = hold(4, 18, 46, 60)
    val pull = hold(20, 32, 38, 48)
    val rub = sin((t - 17) * PI / 7) * hold(16, 22, 42, 48)
    val center = point(.0, 1.183, .411)
    val r: JobPoint
    val l: JobPoint
    when (variant) {
        0 -> { // Stretch a loose length of bridle leather between both fists.
            val width = .30 + .373 * pull
            r = mix(rightRest, point(width / 2, 1.18, .411), up)
            l = mix(leftRest, point(-width / 2, 1.18, .411), up)
            if (t in 8..56) {
                val span = .712 * (1 - up) + width * up
                block("rein", Material.BROWN_TERRACOTTA, mix(r, l, .5), span, .070, .045)
                for ((i, at) in listOf(r, l).withIndex()) block("clasp-$i", Material.GOLD_BLOCK, at.offset(dy = .104), .085, .047, .057)
            }
        }
        1 -> { // Brush out both sides of a saddle pad, shaking the last dust off the brush.
            l = mix(leftRest, point(-.205, 1.14, .378), up)
            r = mix(rightRest, point(.069 + .116 * rub, 1.285 - .03 * pull, .427), up)
            if (t in 10..54) {
                val pad = mix(l, point(-.016, 1.14, .413), up)
                block("pad", Material.RED_WOOL, pad, .39, .061, .275)
                block("seam", Material.WHITE_WOOL, pad.offset(dy = -.037), .395, .026, .285)
                block("brush", Material.SPRUCE_PLANKS, r.offset(dy = -.065), .159, .049, .128)
                block("bristles", Material.HAY_BLOCK, r.offset(dy = -.103), .146, .046, .110)
            }
        }
        else -> { // Turn a stirrup into the light, then pull the leather tongue through the eye.
            val height = 1.273 + .143 * pull
            r = mix(rightRest, point(.06, height, .429), up)
            l = mix(leftRest, point(-.188, height - .163, .429), up)
            if (t in 9..55) {
                val mid = mix(l, r, .5)
                for (s in intArrayOf(-1, 1)) {
                    val delta = point(s * .109, .0, .0) - idle.feet
                    block("iron-$s", Material.IRON_BLOCK, mid.offset(delta.x, -.079, delta.z), .027, .205, .036)
                }
                block("foot", Material.POLISHED_ANDESITE, mid.offset(dy = -.184), .247, .030, .087)
                block("eye", Material.IRON_BLOCK, mid.offset(dy = .023), .24, .032, .036)
                block("tongue", Material.BROWN_TERRACOTTA, mid.offset(dy = .079 + .08 * pull), .09, .23, .046)
            }
        }
    }
    return finish(r, l, mix(idle.look, center, hold(0, 13, 51, 64)), .056 * up)
}

private fun ScribeGesture.straightenStack(): ArtisanFrame {
    val up = hold(2, 18, 46, 62)
    val tap = hold(18, 23, 24, 28) + hold(30, 35, 36, 40)
    val h = 1.205 - .083 * tap
    val r = mix(rightRest, point(.223, h, .433), up)
    val l = mix(leftRest, point(-.223, h, .433), up)
    val center = mix(r, l, .5)
    if (t in 10..54) {
        block("folio", Material.BROWN_WOOL, center, .37, .255, .078)
        for (i in 0..2) {
            val skew = (2 - i) * .023 * (1 - ease(21, 36))
            block("paper-$i", Material.SMOOTH_SANDSTONE, center.offset(dy = .035 + skew), .339, .237, .03,
                yaw = skew * 4 + .05 * i)
        }
    }
    return finish(r, l, mix(idle.look, center, up), .04 * up + .056 * tap)
}

private fun ScribeGesture.dustBeard(): ArtisanFrame {
    val up = hold(4, 18, 43, 61)
    val pull = hold(17, 26, 28, 35) + hold(35, 43, 44, 51)
    val r = mix(rightRest, point(.107, 1.411 - .213 * pull, .254), up)
    val l = mix(leftRest, point(-.237, .974, .217), up)
    return finish(r, l, mix(idle.look, point(-.59, 1.82 - .14 * pull, 1.2), up), -.037 * up, turn = -9 * up)
}

private fun ScribeGesture.conjure(): ArtisanFrame {
    val up = hold(2, 17, 46, 62)
    val rise = hold(18, 29, 38, 47)
    val r = mix(rightRest, point(.211 - .21 * rise, 1.07, .417), up)
    val l = mix(leftRest, point(-.21, 1.245 + .17 * rise, .424), up)
    val star = r.offset(dy = .147 + .293 * rise)
    val size = .134 * hold(9, 18, 45, 54)
    if (size > .0) {
        block("spark", Material.SEA_LANTERN, star, size, size, size, t * .16, t * .09)
        for (s in intArrayOf(-1, 1)) {
            val at = star.offset(s * .13 * sin(t * .22) * rise, s * .071 * rise, s * .13 * cos(t * .22) * rise)
            block("orbit-$s", Material.AMETHYST_BLOCK, at, size * .37, size * .37, size * .37, t * .21)
        }
    }
    return finish(r, l, mix(idle.look, star, up), -.033 * rise)
}

private fun ScribeGesture.tapKeg(): ArtisanFrame {
    val up = hold(3, 16, 46, 61)
    val knock = hold(17, 22, 23, 27) + hold(28, 33, 34, 39)
    val l = mix(leftRest, point(-.219, 1.163, .45), up)
    val r = mix(rightRest, point(.064, 1.514 - .151 * knock, .438), up)
    val keg = mix(l, point(-.050, 1.163, .45), up)
    if (t in 9..55) {
        block("cask", Material.SPRUCE_PLANKS, keg, .273, .274, .281)
        for (s in intArrayOf(-1, 1)) block("ring-$s", Material.IRON_BLOCK, keg.offset(dy = s * .089), .29, .039, .293)
    }
    return finish(r, l, mix(idle.look, keg, up), .041 * up, turn = -7 * hold(36, 42, 45, 55))
}

private fun ScribeGesture.tossDough(): ArtisanFrame {
    val up = hold(2, 17, 47, 62)
    val toss = hold(18, 23, 25, 30) + hold(32, 37, 39, 44)
    val h = 1.064 + .222 * toss
    val r = mix(rightRest, point(.124, h, .449), up)
    val l = mix(leftRest, point(-.124, h, .449), up)
    fun flight(start: Int) = ((t - start) / 12.0).coerceIn(.0, 1.0).let { 4 * it * (1 - it) }
    val air = flight(22) + flight(36)
    val dough = mix(r, l, .5).offset(dy = .128 + .401 * air)
    if (t in 9..55) block("dough", Material.END_STONE, dough, .334, .078, .24, yaw = air * 1.71, pitch = air * .26)
    return finish(r, l, mix(idle.look, dough, up), .054 * up - .121 * air)
}

private fun ScribeGesture.foldNapkin(): ArtisanFrame {
    val up = hold(3, 17, 46, 61)
    val fold = ease(20, 31) + ease(33, 43)
    val span = .56 - .160 * fold
    val crease = sin(PI * fold)
    val r = mix(rightRest, point(span / 2, 1.26 + .044 * crease, .45), up)
    val l = mix(leftRest, point(-span / 2, 1.26 - .044 * crease, .45), up)
    val center = mix(r, l, .5)
    if (t in 8..56) {
        val width = kotlin.math.hypot(r.x - l.x, r.z - l.z) + .038
        val front = point(.0, .0, .078) - idle.feet
        fun edge(y: Double) = center.offset(front.x, y, front.z)
        block("napkin", Material.WHITE_WOOL, edge(-.105), width, .308, .023 + fold * .018)
        block("edge", Material.RED_WOOL, edge(-.203), width + .004, .030, .030 + fold * .018)
    }
    return finish(r, l, mix(idle.look, center, up), .051 * up)
}
