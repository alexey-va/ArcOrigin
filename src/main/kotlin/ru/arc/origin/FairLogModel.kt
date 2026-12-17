package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun ease(tick: Int, start: Int, end: Int): Double {
    val x = ((tick - start).toDouble() / (end - start)).coerceIn(.0, 1.0)
    return x * x * (3 - 2 * x)
}

/** The rider, the prop in their hand and the impact all use the same local clock. */
internal class FairLogRider(val side: Int, val joined: Int) {
    var swing = -100
        private set
    var aimed = false
        private set
    var slips = 0
        private set
    var fell: Int? = null
        private set
    private var struck = -100
    private var before = .0
    private var tomato = -100

    fun ready(t: Int) = fell == null && t - swing >= RECOVERY

    fun strike(t: Int, onTarget: Boolean) {
        if (!ready(t)) return
        aimed = onTarget
        swing = t
    }

    // The last pose at full reach gets one tick of client interpolation before the slap.
    fun connects(t: Int) = aimed && t - swing == CONTACT

    fun hit(t: Int, byTomato: Boolean) {
        if (fell != null) return
        if (byTomato) {
            if (t - tomato < 16) return
            tomato = t
        }
        before = lean(t)
        struck = t
        // A crowd can upset either rider's balance, but only their opponent can finish the bout.
        slips = if (byTomato) minOf(7, slips + 1) else slips + 2
        if (slips >= 8) fell = t
    }

    private fun lean(t: Int) = before + (.048 * minOf(slips, 7) - before) * ease(t - struck, 0, 5)

    // Marker position. Native player feet ride .6 below it and the folded thigh rests on top.
    fun feet(t: Int): JobPoint {
        val age = t - struck
        val kick = ease(age, 0, 3) - ease(age, 3, 10)
        val fall = fell?.let { t - it } ?: -1
        val drop = maxOf(.0, (fall - 2).toDouble() / (SPLASH - 2))
        val slide = ease(fall, 0, 9)
        return JobPoint(
            side * (FairLogModel.SEAT_X + .14 * kick + .77 * slide),
            FairLogModel.TOP + .098 * kick - minOf(1.20, (FairLogModel.TOP - FairLogModel.WATER) * drop * drop),
            lean(t) + .088 * kick + .86 * slide,
        )
    }

    companion object {
        const val CONTACT = 5
        const val RECOVERY = 17
        const val SPLASH = 9
    }
}

internal object FairLogModel {
    const val TOP = 1.31
    const val CRATE_Z = 1.71
    const val CRATE_Y = .64
    const val SEAT_X = 1.415
    const val GRIP = 2.92
    const val PICK_X = 1.82
    const val PICK_HALF = 1.48
    const val WATER = .51

    fun arena(at: Location): List<JobPart> = PilloryModel(at).apply {
        // A low coopered trough leaves a band of blue visible below the spar at eye level.
        box("water", Material.BLUE_ICE, .0, WATER - .058, .0, 5.55, .116, 3.23)
        for (s in listOf(-1, 1)) {
            val z = 1.64 * s
            val x = 2.82 * s
            box("wall$s", board, .0, .275, z, 5.82, .55, .16)
            box("lip$s", Material.STRIPPED_OAK_WOOD, .0, .587, z, 5.87, .074, .197)
            box("strap$s", band, .0, .128, z, 5.858, .098, .18)
            box("end$s", board, x, .283, .0, .16, .546, 3.16)
            box("end-rim$s", Material.STRIPPED_OAK_WOOD, x, .584, .0, .198, .083, 3.164)
            for (p in listOf(-1, 1)) {
                box("brace$s$p", band, p * 2.59, .285, z, .131, .536, .208)
                box("bolt$s$p", Material.GOLD_BLOCK, p * 2.59, .438, z + s * .108, .077, .081, .033)
            }
            box("glint$s", Material.PACKED_ICE, s * 1.78, WATER + .003, s * 1.07, .674, .014, .079)
            box("fleck$s", Material.SNOW_BLOCK, s * 2.16, WATER + .002, s * .968, .186, .013, .054)
            box("shoe$s", band, x, .103, .0, .731, .206, 1.219)
            box("post$s", timber, x, .525, .0, .561, .778, .965)
            box("journal$s", band, x, .906, .0, .323, .833, .849)
            box("pin$s", Material.GOLD_BLOCK, x, .865, .0, .15, .137, 1.025)
        }
        // Turn real log end-grain towards the cut faces. Stagger the three lengths at the ends.
        box("bark", Material.SPRUCE_WOOD, .0, .92, .0, .78, 6.61, .427, PI / 2, PI / 2)
        box("shoulder", Material.SPRUCE_WOOD, .0, .92, .0, .652, 6.626, .646, PI / 2, PI / 2)
        box("log-crown", Material.SPRUCE_WOOD, .0, .92, .0, .426, 6.615, .78, PI / 2, PI / 2)
        box("heart", Material.STRIPPED_OAK_LOG, .0, .92, .0, .526, 6.652, .526, PI / 2, PI / 2)
        box("shelf", timber, .0, CRATE_Y - .068, CRATE_Z, 1.35, .136, 1.018)
    }.parts

    fun pile(at: Location, playing: Boolean): List<JobPart> {
        val base = at.clone().add(at.direction.setY(.0).normalize().multiply(CRATE_Z)).add(.0, CRATE_Y, .0)
        return originPilloryPile(PilloryThrow.TOMATO, base).map {
            it.copy(glow = if (playing && it.key.startsWith("top-")) OriginJobFocus.NEXT else null)
        }
    }

    /** A forked tail pivots in the palm. Wind outwards, whip across the cheek, then pull back. */
    fun fish(
        at: Location, side: Int, rider: FairLogRider? = null, tick: Int = 0, rival: FairLogRider? = null,
    ): List<JobPart> = PilloryModel(at).apply {
        val feet = rider?.feet(tick) ?: JobPoint(.0, .0, .0)
        val lift = if (rider == null) .0 else ease(tick - rider.joined, 0, 10)
        val age = if (rider == null) -1 else tick - rider.swing
        // On the way down tuck the tail inside the rim and swing the fish clear of the rider's face.
        val falling = rider?.fell?.let { ease(tick - it, 1, 8) } ?: .0
        val wind = (ease(age, 0, 2) - ease(age, 2, 4)) * (1 - falling)
        val slap = (ease(age, 2, 4) - ease(age, 6, 14)) * (1 - falling)
        val grip = side * GRIP
        val hand = feet.offset(-side * .267, .341 + .068 * wind, -side * (.359 - .179 * falling))
        // Lift the tail past the timber and the rider's elbow instead of pulling it through them.
        val arc = 4 * lift * (1 - lift)
        val palm = JobPoint(grip + (hand.x - grip) * lift,
            TOP + .288 + (hand.y - TOP - .288) * lift + .24 * arc, hand.z * lift - side * .35 * arc)
        val base = -side * PI / 2
        val target = rival?.feet(tick)?.offset(-rival.side * .19, .835, -side * .31)
        val delta = if (target != null && rider?.aimed == true) target - hand else null
        val turn = base + lift * ((-.45 - .86 * wind + .71 * falling) * (1 - slap) +
            (if (delta == null) -.34 else atan2(delta.x, delta.z) - base) * slap)
        val tilt = lift * ((-.706 - .405 * wind - .214 * falling) * (1 - slap) +
            (if (delta == null) -.11 else -atan2(delta.y, hypot(delta.x, delta.z))) * slap)
        val c = cos(turn)
        val s = sin(turn)
        val cp = cos(tilt)
        val sp = sin(tilt)
        fun piece(key: String, mat: Material, u: Double, v: Double, z: Double,
                  w: Double, h: Double, d: Double, bend: Double = .0) {
            val forward = sp * v + cp * z
            box("fish$side-$key", mat, palm.x + c * u + s * forward,
                palm.y + cp * v - sp * z, palm.z + c * forward - s * u, w, h, d, turn, tilt + bend,
                glow = if (rider == null && key == "body") OriginJobFocus.NEXT else null)
        }
        val scales = if (side < 0) Material.PRISMARINE else Material.ORANGE_TERRACOTTA
        val fins = if (side < 0) Material.DARK_PRISMARINE else Material.RED_TERRACOTTA
        // A long, tapered fish. Keep the fork in the fist and a square eye on each cheek.
        // Extending the spine instead of scaling the whole prop keeps the face and grip legible.
        piece("grip", scales, .0, .0, .213, .184, .185, .522)
        piece("shoulder", scales, .0, .0, .612, .255, .309, .552)
        piece("body", scales, .0, .0, 1.465, .366, .475, 1.318)
        piece("back", fins, .0, .236, 1.391, .273, .101, 1.145)
        piece("belly", Material.BONE_BLOCK, .0, -.219, 1.541, .324, .151, 1.255)
        piece("dorsal", fins, .0, .346, 1.286, .096, .19, .472, -.26)
        piece("haunch", fins, .0, .168, .701, .087, .154, .242, -.38)
        piece("nose", scales, .0, .018, 2.294, .319, .408, .438)
        piece("lip", Material.BONE_BLOCK, .0, -.136, 2.348, .307, .096, .305)
        for (p in listOf(-1, 1)) {
            piece("tail$p", fins, .0, p * .117, -.099, .102 + p * .006, .183, .415, p * .534)
            piece("eye$p", Material.WHITE_CONCRETE, p * .179, .075, 2.31, .059, .177, .181)
            piece("pupil$p", Material.BLACK_CONCRETE, p * .212, .071, 2.336, .021, .097, .099)
            piece("gill$p", fins, p * .184, .0, 2.038, .044, .318, .078, -.16)
            piece("fin$p", fins, p * .2, -.045, 1.641, .066, .142, .432, -.298)
        }
    }.parts

    fun splash(at: Location, rider: FairLogRider, tick: Int): List<JobPart> {
        val impact = (rider.fell ?: return emptyList()) + FairLogRider.SPLASH
        val age = tick - impact
        if (age !in 0..13) return emptyList()
        val origin = rider.feet(impact)
        return PilloryModel(at).apply {
            for (i in 0..11) {
                val a = (i + .5) * PI / 6
                val foam = i % 3 == 0
                val t = (age + .5) / (if (foam) 7 else 11 + i % 4)
                if (t >= 1) continue
                val radius = .28 + .603 * t
                val size = (if (foam) .224 else .174) * (1 - .81 * t)
                val crest = if (foam) .127 else .58 + (i % 4) * .172
                val mat = if (foam) Material.SNOW_BLOCK else if (i % 2 == 0) Material.PACKED_ICE else Material.LIGHT_BLUE_CONCRETE
                box("splash${rider.side}-$i", mat, origin.x + radius * sin(a),
                    WATER + 4 * crest * t * (1 - t), origin.z + .61 * radius * cos(a),
                    size, if (foam) .52 * size else size * (2.1 - t), size, a, .65 * t)
            }
        }.parts
    }
}
