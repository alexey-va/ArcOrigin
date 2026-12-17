package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Feet, throwing arm and the hinged basket use the same axle and release pose. */
internal object FairCatapultModel {
    const val RELEASE = 14
    private const val SHORT_FLIGHT = 32
    private const val SKY_FLIGHT = 120
    private const val LANDING = 34
    private const val SKY_LIFT = 50.0

    private fun longRange(at: Location, landing: Location) =
        kotlin.math.hypot(landing.x - at.x, landing.z - at.z) >= 50.0

    fun impact(at: Location, landing: Location) =
        RELEASE + if (longRange(at, landing)) SKY_FLIGHT else SHORT_FLIGHT

    fun end(at: Location, landing: Location) = impact(at, landing) + LANDING

    fun checkPath(at: Location, landing: Location) {
        val delta = landing.toVector().subtract(at.toVector())
        val range = kotlin.math.hypot(delta.x, delta.z)
        require(at.world == landing.world && (range in 10.0..17.0 || range in 50.0..100.0) &&
            at.direction.dot(delta.normalize()) > .99) { "Aim the catapult at a reachable haystack" }
        if (longRange(at, landing)) {
            require(maxOf(at.y, landing.y) + SKY_LIFT + 6 < requireNotNull(at.world).maxHeight)
        }
    }

    private const val AXLE_Y = 1.62
    private const val AXLE_Z = .56
    private const val REACH = 2.11
    private const val PAD = .23
    // Leave room for both outstretched shoes inside the front wall of the cup.
    private const val PAD_Z = -.18
    private const val LEVER_X = 1.43
    private const val LEVER_Y = .71
    private const val HANDLE = .73
    private const val CROWN = 2.08
    private const val RIDING_OFFSET = .60

    private fun ease(tick: Int, from: Int, to: Int): Double {
        val t = ((tick - from).toDouble() / (to - from)).coerceIn(.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    private fun lever(tick: Int) = -.62 + 1.61 * (ease(tick, 0, 5) - ease(tick, 26, 39)) -
        .12 * (ease(tick, 5, 7) - ease(tick, 7, 11))

    private fun arm(tick: Int): Double {
        // The pawl draws the arm down before the fast stroke. The empty basket bounces off its stop.
        val stroke = ((tick - 4) / 10.0).coerceIn(.0, 1.0)
        return -.42 - .05 * ease(tick, 0, 4) + 1.35 * stroke * stroke +
            .17 * (ease(tick, RELEASE, 16) - ease(tick, 16, 20)) +
            .044 * (ease(tick, 20, 23) - ease(tick, 23, 26)) - 1.30 * ease(tick, 25, 45)
    }

    private fun tip(tick: Int) = .49 * (ease(tick, 7, 16) - ease(tick, 24, 43))

    private fun Location.forward(y: Double, z: Double, heading: Float): Location {
        val angle = Math.toRadians(heading.toDouble())
        return clone().add(-sin(angle) * z, y, cos(angle) * z).apply { yaw = heading }
    }

    fun bucket(at: Location): Location = at.forward(AXLE_Y + REACH * sin(arm(0)) + .37,
        AXLE_Z - REACH * cos(arm(0)), at.yaw)

    fun handle(at: Location, fraction: Double = 1.0): Location {
        val yaw = Math.toRadians(at.yaw.toDouble())
        return at.forward(LEVER_Y + fraction * HANDLE * cos(lever(0)), fraction * HANDLE * sin(lever(0)), at.yaw)
            .add(LEVER_X * cos(yaw), .0, LEVER_X * sin(yaw))
    }

    fun seat(at: Location, landing: Location, tick: Int): Location {
        val launch = minOf(tick, RELEASE)
        val a = arm(launch)
        val p = tip(launch)
        val y = AXLE_Y + REACH * sin(a) + PAD * cos(p) - PAD_Z * sin(p)
        val z = AXLE_Z - REACH * cos(a) + PAD * sin(p) + PAD_Z * cos(p)
        val start = at.forward(y, z, at.yaw)
        if (tick <= RELEASE) return start
        val impact = impact(at, landing)
        if (tick < impact) {
            val t = (tick - RELEASE).toDouble() / (impact - RELEASE)
            // Gain height before crossing the inn's eaves, then descend vertically into the straw.
            val long = longRange(at, landing)
            val travel = if (long) t * t * (3 - 2 * t) else t
            val lift = if (long) SKY_LIFT else 3.6
            return start.add((landing.x - start.x) * travel,
                (landing.y + CROWN - start.y) * t + 4 * lift * t * (1 - t), (landing.z - start.z) * travel)
        }
        val age = tick - impact
        // The client places the passenger's feet .60 below the marker. Only the on-foot exit is at floor level.
        val height = if (age >= LANDING) .0 else CROWN - (CROWN - RIDING_OFFSET) * ease(age, 0, 5)
        return landing.forward(height, -1.70 * ease(age, 26, LANDING), at.yaw)
    }

    fun frame(at: Location, landing: Location, tick: Int, loaded: Boolean = false): List<JobPart> =
        chassis(at) + if (tick >= end(at, landing)) moving(at, landing, 0, false) else moving(at, landing, tick, loaded)

    fun chassis(at: Location) = PilloryModel(at).apply {
        for (end in listOf(-1, 1)) {
            box("tie$end", timber, .0, .455, end * 1.66, 1.702, .206, .224)
            box("axle$end", band, .0, .47, end * 1.26, 2.493, .139, .146)
        }
        for (side in listOf(-1, 1)) {
            val x = .827 * side
            box("rail$side", timber, x, .463, .0, .259, .249, 3.534)
            for (end in listOf(-1, 1)) {
                // Four overlapping bars form a regular octagon. Offset the faces by a few millimetres.
                val z = end * 1.26
                val wheel = 1.10 * side
                for (i in 0..3) {
                    box("tyre$side-$end-$i", band, wheel, .47, z, .237 + i * .004, .389, .94, tilt = i * PI / 4)
                    box("wheel$side-$end-$i", board, wheel, .47, z, .255 + i * .004, .313, .756, tilt = i * PI / 4)
                }
                box("hub$side-$end", Material.GOLD_BLOCK, side * 1.267, .47, z, .077, .159, .159, tilt = PI / 4)
                box("brace$side-$end", board, x, 1.048, AXLE_Z + .467 * end,
                    .211, 1.515, .202, tilt = -.704 * end)
                box("shoe$side-$end", band, x, .585, AXLE_Z + .872 * end, .282, .168, .301)
            }
            box("bearing$side", timber, x, AXLE_Y, AXLE_Z, .327, .405, .432)
            box("journal$side", steel, side * 1.031, AXLE_Y, AXLE_Z, .095, .277, .277, tilt = PI / 4)
            box("pin$side", Material.GOLD_BLOCK, side * 1.091, AXLE_Y, AXLE_Z, .073, .119, .119)
        }
        box("spindle", band, .0, AXLE_Y, AXLE_Z, 2.138, .231, .224)
        box("latch", timber, 1.212, .522, .0, .56, .198, .419)
        box("ratchet", band, LEVER_X, .646, .0, .32, .349, .351)
        box("ratchet-pin", Material.GOLD_BLOCK, 1.611, LEVER_Y, .0, .071, .122, .122, tilt = PI / 4)
    }.parts

    fun moving(at: Location, landing: Location, tick: Int, loaded: Boolean): List<JobPart> {
        val machine = PilloryModel(at).apply {
            val glow = OriginJobFocus.NEXT.takeIf { tick == 0 }
            val angle = lever(tick)
            box("lever", steel, LEVER_X, LEVER_Y + HANDLE * cos(angle) / 2, HANDLE * sin(angle) / 2,
                .114, HANDLE, .113, tilt = angle)
            box("grip", Material.RED_WOOL, LEVER_X, LEVER_Y + HANDLE * cos(angle), HANDLE * sin(angle),
                .532, .206, .213, tilt = angle, glow = glow.takeIf { loaded })
            for (side in listOf(-1, 1)) {
                box("knob$side", Material.GOLD_BLOCK, LEVER_X + .293 * side, LEVER_Y + HANDLE * cos(angle),
                    HANDLE * sin(angle), .059, .227, .231, tilt = angle)
            }

            val a = arm(tick)
            fun beam(key: String, mat: Material, length: Double, w: Double, h: Double, d: Double) {
                box(key, mat, .0, AXLE_Y + length * sin(a), AXLE_Z - length * cos(a), w, h, d, tilt = a)
            }
            beam("shaft", board, .616, .281, .268, 3.044)
            beam("sleeve", band, .0, .389, .359, .491)
            beam("collar", band, 1.726, .336, .331, .164)
            beam("weight", Material.STONE_BRICKS, -.844, .813, .559, .569)
            beam("belt", band, -.844, .19, .611, .602)
            beam("hinge", band, REACH, 1.198, .155, .156)

            val p = tip(tick)
            fun pan(key: String, mat: Material, y: Double, z: Double, w: Double, h: Double, d: Double,
                    outline: Int? = null) {
                box(key, mat, .0, AXLE_Y + REACH * sin(a) + y * cos(p) - z * sin(p),
                    AXLE_Z - REACH * cos(a) + z * cos(p) + y * sin(p), w, h, d, tilt = p, glow = outline)
            }
            pan("skid", band, .073, .0, 1.384, .089, 1.221)
            pan("bucket", Material.COMPOSTER, .37, .0, 1.341, .552, 1.189, glow.takeUnless { loaded })
            pan("pad", Material.RED_WOOL, PAD - .052, PAD_Z, 1.039, .104, .518)
            pan("backrest", board, .671, -.537, .982, .287, .153)
            pan("crest", Material.GOLD_BLOCK, .661, -.624, .184, .185, .046)
        }
        val hay = PilloryModel(landing.clone().apply { yaw = at.yaw }).apply { haystack(tick - impact(at, landing)) }
        return machine.parts.apply { addAll(hay.parts) }
    }

    private fun PilloryModel.haystack(age: Int) {
        val squash = .21 * (ease(age, 0, 3) - ease(age, 3, 8)) - .052 * (ease(age, 8, 11) - ease(age, 11, 16))
        box("bale", Material.HAY_BLOCK, .0, .468, .0, 1.421, .936, 1.583)
        for (side in listOf(-1, 1)) {
            box("bundle$side", Material.HAY_BLOCK, .873 * side, .529, .021 * side,
                .717, 1.052, 1.497, .135 * side)
            box("sheaf$side", Material.HAY_BLOCK, .068 * side, .385, .936 * side,
                1.755, .758, .596, -.072 * side)
            box("slope$side", Material.HAY_BLOCK, .618 * side, 1.106 - .31 * squash, -.033 * side,
                .877, .796, 1.234, side * PI / 2, .352)
        }
        box("crown", Material.HAY_BLOCK, .0, (CROWN + .90 - squash) / 2, .0,
            1.231 + squash, CROWN - .90 - squash, 1.269, .034)
        if (age < 0 || age >= LANDING) return
        for (i in 0..8) {
            val t = (age + .5) / (11 + i % 4)
            if (t >= 1.0) continue
            val a = i * 2 * PI / 9
            val r = .27 + 1.074 * t
            box("straw$i", Material.HAY_BLOCK, r * sin(a), CROWN + (2.18 + .52 * (i % 3)) * t - 4.1 * t * t,
                r * cos(a), .056, .064, .384 * (1 - t), a, i + 5.2 * t)
        }
        if (age < 4) return
        // The two trouser legs kick out of phase. Boots, cuffs and toes hinge at each hip.
        val rise = ease(age, 4, 9) - ease(age, 24, 30)
        if (rise <= .0) return
        for (side in listOf(-1, 1)) {
            val kick = .41 * sin((age - 7) * .64) * (1 - ease(age, 15, 28))
            val a = .24 + kick * side
            val turn = side * 1.26
            fun leg(key: String, mat: Material, y: Double, z: Double, w: Double, h: Double, d: Double) {
                val forward = y * sin(a) + z * cos(a)
                box("$key$side", mat, side * .204 + sin(turn) * forward,
                    CROWN - 1.252 + 1.103 * rise + y * cos(a) - z * sin(a), forward * cos(turn), w, h, d, turn, a)
            }
            leg("trouser", Material.BLUE_WOOL, .367, .0, .273, .767, .27)
            leg("sock", Material.RED_WOOL, .641, .0, .297, .131, .296)
            leg("boot", timber, .818, .0, .32, .278, .319)
            leg("toe", timber, .869, .232, .299, .17, .254)
            leg("sole", band, .992, .10, .343, .086, .574)
        }
    }
}
