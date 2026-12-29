package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.inventory.ItemStack
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@JvmOverloads
internal fun smithSequence(
    feet: JobPoint, bench: JobPoint, variant: Int, role: Artisan? = null,
    resolve: (String) -> (() -> ItemStack)? = ::originNpcItem,
): ArtisanSequence = when (variant) {
    0 -> OriginSmithSequence(feet, bench)
    1, 2 -> ForgeWork(feet, bench, blade = variant == 1, hammer = SmithHammerItem.forSmith(role, resolve))
    else -> throw IllegalArgumentException("Unknown smith variant $variant")
}

private fun easeForge(t: Int, from: Int, until: Int): Double {
    val n = ((t - from).toDouble() / (until - from)).coerceIn(.0, 1.0)
    return n * n * (3 - 2 * n)
}

private fun JobPoint.moveTo(to: JobPoint, amount: Double, lift: Double = .0): JobPoint {
    if (amount <= .0) return this
    if (amount >= 1.0) return to
    val diff = (to - this) * amount
    return offset(diff.x, diff.y + lift * sin(PI * amount), diff.z)
}

private data class ForgeAxis(val at: JobPoint, val yaw: Double, val pitch: Double = .0) {
    fun point(x: Double, y: Double, z: Double): JobPoint {
        val depth = z * cos(pitch) + y * sin(pitch)
        return at.offset(x * cos(yaw) + depth * sin(yaw), y * cos(pitch) - z * sin(pitch),
            depth * cos(yaw) - x * sin(yaw))
    }

    fun box(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) =
        JobPart(key, point(x, y, z), mat, w, h, d, yaw, pitch = pitch)
}

internal data class ForgeBlow(val start: Int, val peak: Int, val tick: Int, val strength: Double) {
    private val height = .70 + .30 * strength
    fun lift(t: Int) = height * when {
        t <= peak -> easeForge(t, start, peak)
        t < tick -> cos(.5 * PI * (t - peak) / (tick - peak))
        else -> .0
    }

    fun drive(t: Int) = if (t <= peak || t >= tick) .0 else sin(PI * (t - peak) / (tick - peak))

    // The wrist follows an arc. Turn the head at a steadier rate so it does not whip
    // through the last quarter turn when the elbow extends.
    fun angle(t: Int): Double {
        val n = if (t <= peak) (t - start).toDouble() / (peak - start) else (tick - t).toDouble() / (tick - peak)
        return 2.05 * height * n.coerceIn(.0, 1.0) + .125 * drive(t)
    }

    fun pressure(t: Int) = easeForge(t, tick, tick + 2)
}

/** The tool follows the work, including the two ticks while the metal yields under its face. */
private class ForgeWork(
    private val feet: JobPoint, private val bench: JobPoint, private val blade: Boolean,
    private val hammer: SmithHammerItem?,
) : ArtisanSequence {
    override val duration = 200
    private val yaw = atan2(bench.x - feet.x, bench.z - feet.z)
    private val side = JobPoint(cos(yaw), .0, -sin(yaw))
    private val distance = hypot(bench.x - feet.x, bench.z - feet.z)
    private val step = (distance - 1.095).coerceIn(.0, .72)
    private val clearance = (1.09 - distance).coerceIn(.0, .10)
    private val anvil = ForgeAxis(bench, yaw)
    private val blows = if (blade) listOf(
        ForgeBlow(34, 44, 52, .94), ForgeBlow(54, 62, 68, .68), ForgeBlow(70, 76, 82, .57),
    ) else listOf(
        ForgeBlow(34, 46, 54, .82), ForgeBlow(56, 64, 70, .62),
        ForgeBlow(72, 92, 100, 1.0), ForgeBlow(102, 108, 114, .56), ForgeBlow(116, 122, 128, .46),
    )

    override val cues = buildList {
        for (blow in blows) {
            add(ArtisanCue(blow.tick, pose(blow.tick, emptyList()).pose.look, (1.69 - .84 * blow.strength).toFloat()) {
                if (blow.strength > .75) Sound.BLOCK_ANVIL_LAND else Sound.BLOCK_ANVIL_USE
            })
        }
        if (blade) for (tick in listOf(114, 132)) {
            add(ArtisanCue(tick, pose(tick, emptyList()).pose.look, if (tick == 114) 1.24f else 1.46f) {
                Sound.BLOCK_GRINDSTONE_USE
            })
        }
    }

    override fun frame(tick: Int) = pose(tick.coerceIn(0, duration), cues)

    private fun pose(t: Int, sounds: List<ArtisanCue>): ArtisanFrame {
        fun ease(a: Int, b: Int) = easeForge(t, a, b)
        fun hold(a: Int, b: Int, c: Int, d: Int) = ease(a, b) - ease(c, d)
        val file = blade && t >= 100
        val polish = if (blade) hold(100, 114, 144, 158) else .0
        val check = if (blade) hold(146, 156, 166, 180) else hold(134, 148, 166, 182)
        val far = if (blade) .0 else hold(74, 94, 132, 148)
        val feed = if (blade) (.073 - .42 * clearance) * hold(92, 112, 144, 156)
            else .167 * far - (.076 + .44 * clearance) * hold(20, 34, 74, 94)
        val swing = blows.sumOf { it.lift(t) } +
            if (blade) .18 * hold(84, 90, 90, 98) else .24 * hold(130, 136, 140, 148)
        val drive = blows.sumOf { it.drive(t) }
        val load = swing - .17 * drive
        val work = hold(12, 38, if (blade) 144 else 130, 158)
        val approach = hold(0, 16, 182, 200)
        val belt = ForgeAxis(ForgeAxis(feet, yaw).point(.0, .0, step * approach), yaw)
        val body = ScribePose(belt.at, -Math.toDegrees(yaw) + load * 20 - check * 12 + polish * 5, bench,
            lean = .193 * work - .277 * load + .022 * polish + .058 * check,
            crouch = (.096 * work - .073 * load - .03 * polish - .05 * far).coerceAtLeast(.0),
            stride = (step * 2.45).coerceAtMost(1.38) * sin(PI * approach))

        // The left hand feeds the second branch under the hammer. Only the completed shoe tips upright.
        val draw = hold(14, 26, 180, 192)
        val seat = hold(26, 40, 166, 182)
        val inspect = if (blade) -.41 * check + .57 * hold(158, 166, 168, 180) else -1.32 * check
        val grip = anvil.point(.256 + .08 * check + .06 * polish + .025 * far,
            .110 + .26 * check, -.494 - feed - .03 * check)
        val left = scribeRestHand(body, false).moveTo(belt.point(.39, .87 + .335 * draw, .02 + .42 * draw),
            hold(6, 14, 192, 198)).moveTo(grip, seat, .087)
        val turn = if (blade) .56 * hold(146, 158, 164, 176) else -.34 * check + .60 * hold(150, 164, 166, 178)
        val tongs = ForgeAxis(left, yaw - PI / 2 + 1.29 * (1 - seat) + turn, inspect)
        val span = .075 + .365 * draw
        val stock = tongs.copy(at = tongs.point(span, -.110, .084))
        val parts = ArrayList<JobPart>(16)
        if (draw > .0) {
            parts.add(tongs.box("grip", Material.DARK_OAK_PLANKS, .0, .0, .0, .154, .078, .094))
            parts.add(tongs.box("tongs", Material.POLISHED_BLACKSTONE, span * .5, .0, .0, span, .049, .060))
            parts.add(tongs.box("clamp", Material.CUT_COPPER, span, -.036, .037, .094, .103, .106))
        }
        val target = if (blade) parts.drawBlade(t, stock, draw) else parts.bendShoe(t, stock, draw)

        // The hammer goes back into its loop before the smith draws the long-handled whetstone.
        val exposed = when {
            file -> hold(100, 112, 154, 164)
            blade -> hold(20, 32, 92, 100)
            else -> hold(20, 32, 148, 160)
        }
        val ready = when {
            file -> hold(104, 114, 144, 156)
            blade -> hold(32, 44, 86, 98)
            else -> hold(32, 46, 134, 150)
        }
        // Lift wide of the cheek, then close the arc at the moving contact on the iron.
        val reach = (if (file) .415 else .385 - .078 * far) + clearance
        val aim = yaw + asin((((target - bench).dot(side) + reach) / .525).coerceIn(-.08, .80))
        val height = if (file) .100 + .092 * hold(126, 129, 129, 132) else .155
        val hand = smithHammerGrip(ForgeAxis(target, aim).point(.0, height, -.525), belt.at, yaw, swing, drive)
        val right = scribeRestHand(body, true).moveTo(belt.point(-.393, .90 + .29 * exposed, .02 + .47 * exposed),
            hold(12, 20, 164, 176)).moveTo(hand, ready, .120)
        if (exposed > .0) {
            val angle = blows.sumOf { it.angle(t) } +
                if (blade) .33 * hold(84, 90, 90, 98) else .44 * hold(130, 136, 140, 148)
            val tool = SmithHammer(right, aim - .54 * (aim - yaw) * swing - (1.20 + aim - yaw) * (1 - ready),
                -angle * ready - .29 * sin(PI * ready), if (file) .0 else (.90 - .40 * swing) * ready)
            parts.tool(tool, exposed, file)
        }
        for (cue in sounds) {
            val age = t - cue.tick
            if (age !in 1..6) continue
            val n = age / 7.0
            val spark = ForgeAxis(cue.at, yaw)
            for (s in -1..1 step 2) {
                val size = .041 * (1 - n)
                parts.add(spark.box("spark-$s", if (s < 0) Material.OCHRE_FROGLIGHT else Material.ORANGE_CONCRETE,
                    s * .29 * n, (if (file) .42 else 1.08) * n * (1 - n), (.32 + s * .093) * n, size, size * 2, size))
            }
        }
        val look = bench.moveTo(tongs.point(.32, .0, .15), hold(4, 18, 30, 40) + hold(166, 182, 184, 196))
            .moveTo(target, hold(22, 38, 166, 182))
        return ArtisanFrame(body.copy(look = look, right = right, left = left,
            smith = if (!file && ready > .0) SmithStance(yaw, load, ready) else null), parts)
    }

    private fun MutableList<JobPart>.drawBlade(t: Int, stock: ForgeAxis, draw: Double): JobPoint {
        val length = .271 + .081 * blows.sumOf { it.pressure(t) }
        val height = .112 * .271 / length
        val first = easeForge(t, 114, 126)
        val second = easeForge(t, 132, 144)
        val bevel = .053 * (2 * easeForge(t, 126, 132) - 1)
        val stroke = .132 + .264 * (first - second)
        if (draw > .0) {
            // The same billet gets longer and thinner. The stone exposes one bright edge on each pass.
            val size = length * draw
            add(stock.box("blade", Material.POLISHED_ANDESITE, .0, height / 2, size * .39, .14, height, size * .78))
            add(stock.box("taper", Material.IRON_BLOCK, .0, height / 2, size * .85, .095, height, size * .14))
            add(stock.box("point", Material.IRON_BLOCK, .0, height / 2, size * .96, .049, height, size * .08))
            if (first > .0) add(stock.box("near-edge", Material.IRON_BLOCK, -.077, height * .37,
                .195 * first * draw, .031, height * .74, .39 * first * draw))
            if (second > .0) add(stock.box("far-edge", Material.IRON_BLOCK, .077, height * .37,
                .195 * (2 - second) * draw, .031, height * .74, .39 * second * draw))
        }
        val strike = .156 + .072 * easeForge(t, 54, 64) + .079 * easeForge(t, 70, 78)
        val hone = easeForge(t, 92, 108)
        return stock.point(bevel * hone, height, strike + (stroke - strike) * hone)
            .moveTo(stock.point(.0, height, length * .96), easeForge(t, 148, 166))
    }

    private fun MutableList<JobPart>.bendShoe(t: Int, stock: ForgeAxis, draw: Double): JobPoint {
        if (draw > .0) {
            add(stock.box("crown", Material.IRON_BLOCK, .0, .039, .0, .218 * draw, .078, .11))
        }
        fun branch(side: Int, bent: Double): JobPoint {
            // The shoulder stays fixed. Each leg swivels about its own shoulder, not the centre of the U.
            val root = stock.point(side * .128 * draw, .0, .072)
            val leg = ForgeAxis(root, stock.yaw + side * .91 * (1 - bent), stock.pitch)
            val height = .100 - .035 * bent
            if (draw > .0) {
                val shoulder = minOf(.078, height)
                add(stock.box("shoulder-$side", Material.IRON_BLOCK, side * .107 * draw, shoulder / 2, .049,
                    .120 * draw, shoulder, .116))
                add(leg.box("branch-$side", Material.IRON_BLOCK, .0, height / 2, .118 * draw,
                    .0072 / height, height, .236 * draw))
                add(leg.box("heel-$side", Material.POLISHED_ANDESITE, .0, .032, .229 * draw, .113, .064, .052 * draw))
            }
            return leg.point(.0, height, .149)
        }
        val near = branch(-1, .56 * blows[0].pressure(t) + .44 * blows[1].pressure(t))
        val far = branch(1, .50 * blows[2].pressure(t) + .27 * blows[3].pressure(t) + .23 * blows[4].pressure(t))
        return near.moveTo(far, easeForge(t, 74, 94)).moveTo(near, easeForge(t, 146, 162))
    }

    private fun MutableList<JobPart>.tool(axis: SmithHammer, draw: Double, file: Boolean) {
        if (!file && hammer != null) {
            add(hammer.part(axis, draw))
            return
        }
        val end = -.085 + .73 * draw
        fun part(key: String, mat: Material, y: Double, z: Double, w: Double, h: Double, d: Double) {
            val depth = minOf(d, end - z + d / 2)
            if (depth > .001) add(axis.box(key, mat, y, z + (depth - d) / 2, w, h, depth))
        }
        part("handle", Material.SPRUCE_PLANKS, .0, .223, .072, .074, .508)
        part("ferrule", Material.COPPER_BLOCK, .0, .420, .089, .087, .069)
        if (file) {
            part("stone", Material.SMOOTH_STONE, -.040, .525, .115, .12, .209)
            part("ridge", Material.POLISHED_BLACKSTONE, .022, .525, .081, .027, .175)
        } else {
            part("head-metal", Material.POLISHED_DEEPSLATE, .0, .525, .16, .237, .184)
            part("face", Material.IRON_BLOCK, -.136, .525, .165, .038, .175)
        }
    }
}
