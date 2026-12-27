package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Brief, self-contained interludes. None of these props belongs to the waiter or the kitchen. */
internal fun diningGesture(id: Int, variant: Int, idle: ScribePose, tick: Int): ArtisanFrame =
    ScribeGesture(idle, tick).run {
        when (id) {
            Artisan.REMI.id -> if (variant == 0) uncork() else mopBrow()
            Artisan.MATEO.id -> if (variant == 0) shake() else balanceSaucer()
            Artisan.JASPER.id -> if (variant == 0) seasonSoup() else smellHerbs()
            else -> ArtisanFrame(idle, emptyList())
        }
    }

private fun ScribeGesture.from(at: JobPoint, side: Double, up: Double, forward: Double) =
    at - (idle.feet - point(side, up, forward))

/** Brace the glass, tug twice, then let both hands recoil as the stopper comes free. */
private fun ScribeGesture.uncork(): ArtisanFrame {
    val size = hold(3, 11, 52, 61)
    val draw = hold(2, 17, 47, 62)
    val tug = hold(17, 21, 21, 24) + hold(24, 27, 27, 30)
    val pop = hold(28, 34, 39, 47)
    val left = mix(leftRest, point(-.076 - .115 * pop, 1.076 - .035 * pop - .021 * tug, .394), draw)
    val body = from(left, .0, .0, .106 * size)
    val cork = from(body, .257 * pop, .273 * size + .168 * pop, .022 * pop)
    val pull = hold(5, 17, 47, 58)
    val arc = sin(PI * pull)
    val right = from(mix(rightRest, from(cork, .109, .013, .0), pull), .133 * arc, .0, .136 * arc)
    if (size > .0) {
        fun glass(key: String, mat: Material, y: Double, w: Double, h: Double) =
            block(key, mat, body.offset(dy = y * size), w * size, h * size, w * size)
        glass("bottle", Material.GREEN_CONCRETE, .0, .166, .239)
        glass("label", Material.SMOOTH_SANDSTONE, -.042, .171, .067)
        glass("neck", Material.GREEN_TERRACOTTA, .179, .082, .123)
        glass("collar", Material.GOLD_BLOCK, .238, .106, .024)
        block("cork", Material.STRIPPED_OAK_WOOD, cork, .077 * size, .078 * size, .077 * size, pitch = -.56 * pop)
    }
    return finish(right, left, mix(idle.look, point(.19 * pop, 1.35 + .144 * pop, .86), draw),
        lean = -.043 * draw - .042 * pop, crouch = .037 * tug)
}

/** When the head is level its front is 0.2385 from the neck. The inner fold touches just above the brow. */
private fun ScribeGesture.mopBrow(): ArtisanFrame {
    val lift = hold(3, 22, 44, 61)
    val pass = ease(22, 31) - ease(33, 43)
    val arc = sin(PI * lift)
    val right = from(mix(rightRest, point(.242 - .166 * pass, 1.812, .366), lift), .108 * arc, .0, .306 * arc)
    val left = mix(leftRest, point(-.308, .965, .218), hold(4, 17, 44, 59))
    val size = hold(3, 12, 52, 61)
    if (size > .0) {
        val cloth = from(right, .0, .0, -.1115 * size)
        block("linen", Material.WHITE_WOOL, cloth, .252 * size, .133 * size, .032 * size)
        block("fold", Material.WHITE_WOOL, from(cloth, .104 * size, -.067 * size, .030 * size),
            .063 * size, .238 * size, .041 * size)
        block("selvedge", Material.RED_WOOL, from(cloth, .104 * size, -.151 * size, .030 * size),
            .066 * size, .027 * size, .044 * size)
    }
    return finish(right, left, mix(idle.look, point(.0, 1.65, 1.2), hold(3, 17, 46, 61)))
}

/** Tilt in the actor's chest plane. Both clamps rotate with the same rigid shaker. */
private fun ScribeGesture.shake(): ArtisanFrame {
    val draw = hold(2, 16, 48, 62)
    val size = hold(3, 11, 53, 61)
    val work = hold(16, 21, 43, 48)
    val beat = sin((t - 17) * PI / 5) * work
    val angle = .18 + .86 * draw + .196 * beat
    val center = point(.018 + .082 * beat, 1.249 + .078 * beat, .456 + .026 * work)
    fun axis(at: JobPoint, distance: Double) = from(at, sin(angle) * distance, cos(angle) * distance, .0)
    val arc = sin(PI * draw)
    val left = from(mix(leftRest, axis(center, -.222), draw), .0, -.074 * arc, .109 * arc)
    val jar = axis(left, .222 * size)
    val clamp = hold(6, 16, 48, 58)
    val reach = sin(PI * clamp)
    val right = from(mix(rightRest, axis(jar, .222 * size), clamp), .056 * reach, .0, .074 * reach)
    if (size > .0) {
        fun metal(key: String, mat: Material, y: Double, w: Double, h: Double) =
            block(key, mat, axis(jar, y * size), w * size, h * size, w * size, yaw = -PI / 2, pitch = angle)
        metal("shaker", Material.IRON_BLOCK, -.042, .188, .469)
        metal("copper", Material.WAXED_CUT_COPPER, -.016, .192, .077)
        metal("lid", Material.SMOOTH_QUARTZ, .213, .213, .077)
        metal("cap", Material.DARK_PRISMARINE, .284, .132, .073)
    }
    return finish(right, left, mix(idle.look, point(.083, 1.363, .942), draw),
        lean = -.051 * draw, crouch = .021 * (work - beat), turn = 5 * beat)
}

/** Keep the foot of the saucer planted on the palm. The painted spot shows its spin and the final catch. */
private fun ScribeGesture.balanceSaucer(): ArtisanFrame {
    val lift = hold(2, 17, 49, 62)
    val size = hold(3, 12, 52, 61)
    val balance = hold(21, 30, 39, 46)
    val spin = 4 * PI * ease(20, 46)
    val right = mix(rightRest, point(.122 + .134 * balance, .993 + .084 * balance, .436), lift)
    val touch = hold(8, 19, 20, 31) + hold(35, 46, 48, 58)
    val left = mix(leftRest, from(right, -.261 - .070 * balance, .127, -.129 * hold(20, 27, 39, 46)), touch)
    if (size > .0) {
        fun height(h: Double) = right.offset(dy = .090 + h * size)
        block("foot", Material.SMOOTH_QUARTZ, height(.012), .142 * size, .024 * size, .142 * size, yaw = spin)
        block("saucer", Material.QUARTZ_BLOCK, height(.041), .333 * size, .034 * size, .333 * size, yaw = spin)
        block("glaze", Material.LIGHT_BLUE_CONCRETE, height(.062), .286 * size, .009 * size, .286 * size, yaw = spin)
        block("paint", Material.GOLD_BLOCK, from(height(.070), -.107 * cos(spin) * size, .0, -.107 * sin(spin) * size),
            .045 * size, .009 * size, .045 * size, yaw = spin)
    }
    return finish(right, left, mix(idle.look, point(.129 + .067 * balance, 1.243, .796), lift),
        lean = -.055 * balance, turn = 6 * balance)
}

/** Two separate tips of the salt cellar. Each pinch falls from the cap onto a different side of the soup. */
private fun ScribeGesture.seasonSoup(): ArtisanFrame {
    val size = hold(3, 11, 53, 61)
    val draw = hold(2, 17, 47, 62)
    val tilt = hold(15, 21, 27, 31) + hold(31, 35, 41, 47)
    val angle = .22 + 1.994 * tilt
    val left = mix(leftRest, point(-.139, 1.060, .466), draw)
    val right = mix(rightRest, point(.221 - .169 * tilt - .061 * ease(27, 33), 1.407 + .087 * tilt, .445), draw)
    val jar = from(right, .0, .0, .074 * size)
    fun axis(h: Double) = from(jar, -sin(angle) * h * size, cos(angle) * h * size, .0)
    if (size > .0) {
        block("bowl", Material.DARK_OAK_PLANKS, left.offset(dy = .090 + .052 * size), .289 * size, .104 * size, .289 * size)
        val soup = left.offset(dy = .090 + .111 * size)
        block("soup", Material.ORANGE_TERRACOTTA, soup, .246 * size, .014 * size, .246 * size)
        block("cellar", Material.WHITE_CONCRETE, jar, .134 * size, .240 * size, .134 * size, yaw = PI / 2, pitch = angle)
        block("perforated", Material.DARK_PRISMARINE, axis(.142), .145 * size, .044 * size, .145 * size,
            yaw = PI / 2, pitch = angle)
        if (t in 21..27 || t in 35..41) {
            val fall = (if (t < 30) t - 21 else t - 35) / 6.0
            val start = axis(.164)
            val grain = start.offset(dy = (soup.y + .007 + .016 - start.y) * fall * fall)
            block("salt", Material.SNOW_BLOCK, grain, .032, .032, .032)
        }
    }
    return finish(right, left, mix(idle.look, point(-.094, 1.295, .83), draw), lean = -.043 * draw)
}

/** Part the leaves with the free hand, draw the sprig close and take two short breaths. */
private fun ScribeGesture.smellHerbs(): ArtisanFrame {
    val draw = hold(2, 15, 49, 62)
    val size = hold(3, 11, 53, 61)
    val open = hold(11, 21, 43, 53)
    val smell = hold(18, 27, 39, 48)
    val breath = hold(26, 29, 29, 33) + hold(34, 37, 37, 41)
    val right = mix(rightRest, point(.114, 1.084 + .180 * smell, .471 - .057 * smell), draw)
    val sprig = from(right, -.085 * size, .0, .012 * size)
    val left = mix(leftRest, from(sprig, -.119, .056 * open, .0), hold(5, 16, 46, 57))
    if (size > .0) {
        block("stalks", Material.GREEN_TERRACOTTA, sprig, .066 * size, .293 * size, .061 * size)
        block("twine", Material.YELLOW_TERRACOTTA, sprig.offset(dy = -.047 * size), .082 * size, .036 * size, .078 * size)
        val base = sprig.offset(dy = .115 * size)
        for (i in -1..1) {
            val tilt = i * (.222 + .569 * open + .072 * breath)
            val half = (if (i == 0) .096 else .087) * size
            val at = from(base, -sin(tilt) * half, cos(tilt) * half, .0)
            block("mint-$i", if (i == 0) Material.LIME_CONCRETE else Material.GREEN_WOOL, at,
                .077 * size, half * 2, .055 * size, yaw = PI / 2, pitch = tilt)
        }
    }
    val look = point(.029, 1.277 + .257 * smell - .118 * breath, .958)
    return finish(right, left, mix(idle.look, look, draw), lean = .045 * smell + .031 * breath)
}
