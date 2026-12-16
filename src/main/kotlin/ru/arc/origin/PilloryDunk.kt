package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The rider and the hinged chair share a clock, but the chair drops away first. */
internal object PilloryDunk {
    const val DURATION = 56
    const val SPLASH = 13
    private const val WATER = 1.15
    private const val SEAT = 1.94
    private const val AXLE_Y = SEAT - .07
    private const val AXLE_Z = -.38
    private const val POST = 1.42
    private const val TARGET_Y = 2.04
    private const val TARGET_Z = .40

    fun target(feet: Location): Location = feet.local(POST, TARGET_Y, TARGET_Z)

    fun seat(feet: Location, tick: Int): Location {
        // Seven ticks of free fall bring the hips to the water. Keep the eyes above the rim.
        val fall = ((tick - 6) / 10.0).coerceIn(.0, 1.0)
        val dip = fall * fall - ease(tick, 32, 49)
        val lift = .06 * (ease(tick, 44, 49) - ease(tick, 49, 55))
        val slide = .38 * (ease(tick, 3, 14) - ease(tick, 43, 55))
        return feet.local(.0, SEAT - (SEAT - .34) * dip + lift, slide)
    }

    fun frame(feet: Location, tick: Int): List<JobPart> = PilloryModel(feet).apply {
        tub()
        mechanism(tick)
        chair(tick)
        if (tick >= SPLASH) spray(tick - SPLASH)
    }.parts

    private fun PilloryModel.tub() {
        // Each pair of opposite staves shares a strip of water. Its ends are hidden in the wood.
        for (i in 0..7) {
            val angle = i * PI / 4
            val x = sin(angle)
            val z = cos(angle)
            // Stagger the horizontal seams where two bevels meet.
            val seam = (i % 2) * .003
            box("stave$i", board, 1.04 * x, .582 + seam, .15 + 1.04 * z, .913, 1.164, .122, angle)
            box("rim$i", Material.STRIPPED_OAK_WOOD, 1.04 * x, 1.19 + seam, .15 + 1.04 * z,
                .921, .078, .14, angle)
            for (j in 0..1) {
                box("hoop$i-$j", band, 1.114 * x, .21 + .747 * j + seam, .15 + 1.114 * z,
                    .951, .119, .062, angle)
            }
            if (z > .6) box("rivet$i", steel, 1.157 * x, .957 + seam, .15 + 1.157 * z, .079, .079, .035, angle)
            if (i < 4) box("water$i", Material.BLUE_ICE, .0, WATER - .04 - .002 * i, .15,
                .838, .08, 2.012, angle)
        }
        box("glint", Material.PACKED_ICE, -.465, WATER + .002, .757, .352, .014, .065)
        box("glint-tip", Material.PACKED_ICE, -.231, WATER + .002, .815, .116, .014, .051)
    }

    private fun PilloryModel.mechanism(tick: Int) {
        box("plinth", Material.STONE_BRICKS, POST, .092, AXLE_Z, .576, .184, 1.32)
        box("mast", timber, POST, 1.438, AXLE_Z, .301, 2.544, .319)
        box("boot", band, POST, .282, AXLE_Z, .362, .206, .388)
        box("cap", board, POST, 2.736, AXLE_Z, .419, .116, .442)
        for (side in listOf(-1, 1)) {
            box("spur$side", board, POST, .472, AXLE_Z + .321 * side,
                .148, .849, .152, tilt = -.678 * side)
        }
        box("axle", band, .51, AXLE_Y, AXLE_Z, 2.258, .183, .184)
        // The native target has a red/white face. Compress its piston, then release the latch.
        val kick = .115 * (ease(tick, 0, 2) - ease(tick, 2, 7))
        box("piston", steel, POST, TARGET_Y, .012 - kick / 2, .228, .21, .536 - kick)
        box("bullseye", Material.TARGET, POST, TARGET_Y, TARGET_Z - .06 - kick, 1.0, 1.0, .12,
            glow = if (tick in 1 until DURATION) null else 0xFFCF70)
    }

    private fun PilloryModel.chair(tick: Int) {
        // The back stays on the crossbar, so it never sweeps through the passenger's head.
        box("back", Material.SPRUCE_PLANKS, .0, 2.327, AXLE_Z, 1.218, .778, .127)
        box("crest", timber, .0, 2.753, AXLE_Z, 1.302, .131, .185)
        val angle = 1.34 * (ease(tick, 1, 9) - ease(tick, 44, 55)) +
            .072 * (ease(tick, 6, 9) - ease(tick, 9, 13))
        val c = cos(angle)
        val s = sin(angle)
        fun hinge(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            box(key, mat, x, AXLE_Y + c * y - s * z, AXLE_Z + s * y + c * z, w, h, d, tilt = angle)
        }
        hinge("seat", board, .0, .0, .324, 1.197, .14, .565)
        for (side in listOf(-1, 1)) {
            val x = side * .584
            hinge("arm-post$side", board, x, .212, .512, .085, .318, .096)
            hinge("arm$side", band, x, .395, .275, .113, .096, .602)
            hinge("button$side", Material.GOLD_BLOCK, x, .395, .588, .079, .071, .036)
        }
    }

    private fun PilloryModel.spray(age: Int) {
        if (age >= 14) return
        for (i in 0..11) {
            val a = (i + .5) * PI / 6
            val short = abs(cos(a)) > .87
            val life = if (short) 7 else 11 + i % 4
            if (age >= life) continue
            val t = (age + .5) / life
            // Low foam across the front, two taller fans clear of the face on either side.
            val peak = if (short) .108 else .69 + .147 * (i % 4)
            val radius = .32 + .61 * t
            val size = (if (short) .157 else .204) * (1 - .79 * t)
            val water = if (short) Material.SNOW_BLOCK else if (i % 2 == 0) Material.PACKED_ICE else Material.LIGHT_BLUE_CONCRETE
            box("spray$i", water, radius * sin(a), WATER + 4 * peak * t * (1 - t), .38 + radius * cos(a),
                size, if (short) size * .63 else size * (2.12 - 1.19 * t), size, a, .65 * t)
        }
    }

    private fun ease(tick: Int, start: Int, end: Int): Double {
        val t = ((tick - start).toDouble() / (end - start)).coerceIn(.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    private fun Location.local(x: Double, y: Double, z: Double): Location {
        val a = -Math.toRadians(yaw.toDouble())
        return clone().add(cos(a) * x + sin(a) * z, y, cos(a) * z - sin(a) * x)
    }
}
