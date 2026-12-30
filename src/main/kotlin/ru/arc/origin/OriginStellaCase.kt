package ru.arc.origin

import org.bukkit.Material
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

internal const val STELLA_HANDLE = 3
internal const val STELLA_BADGE = 4
internal const val STELLA_CONTACT = 4
private const val SEAT_TICKS = 12
private const val STRIKE_TICKS = 12
private const val PRESENT_TICKS = 12
private const val TRACK_PIXELS = 40
private const val PIXEL = .027
private const val PRESS_X = .48
private const val TRACK_X = .392
private const val BED_Z = .004
private const val ANVIL_TOP = .110
private const val DISC_HEIGHT = .064
private const val DIE_REST = .526
private const val DIE_HEIGHT = .330
private const val TRAVEL = DIE_REST - DIE_HEIGHT / 2 - ANVIL_TOP - DISC_HEIGHT
private const val DIE_SHELF = .223
private const val DIE_Z = -.25

internal enum class StellaDie(val icon: Material) {
    MINER(Material.IRON_PICKAXE), FARMER(Material.WHEAT), WOODCUTTER(Material.IRON_AXE),
    FISHER(Material.COD), TAILOR(Material.SHEARS), SCRIBE(Material.FEATHER),
}

internal class StellaDeck(private val random: Random = Random.Default) {
    private val dies = OriginJobDeck(StellaDie.entries, random)

    fun draw(): OriginStellaCase {
        val requested = dies.draw()
        val others = (StellaDie.entries - requested).shuffled(random).take(2)
        return OriginStellaCase(requested, (others + requested).shuffled(random))
    }
}

internal enum class MintStep { CHOOSE, SEAT, AIM, STRIKE, PRESENT, TAKE, SENT }

private fun rack(i: Int) = JobPoint(-1.166 + i * .435, DIE_SHELF + DIE_HEIGHT / 2, DIE_Z)
private fun track(pixel: Double) = TRACK_X + (pixel - TRACK_PIXELS / 2) * PIXEL

/** The pointer, the relief of the gold segment and the hit test share a single pixel scale. */
internal class OriginStellaCase(val requested: StellaDie, val dies: List<StellaDie>) : GuildWork {
    override val id: UUID = UUID.randomUUID()
    var step = MintStep.CHOOSE
        private set
    var strikes = 0
        private set
    override var elapsed = 0
        private set
    private var sweep = 0
    val pointer get() = TRACK_PIXELS - abs(sweep - TRACK_PIXELS)
    val zone: IntRange get() {
        val first = (if (strikes == 0) 9 else 22) + (requested.ordinal % 3 - 1) * 2
        return first..first + 11
    }
    val ready get() = step == MintStep.AIM && pointer in zone
    override val done get() = step == MintStep.SENT
    override val animating get() = step != MintStep.CHOOSE && step != MintStep.TAKE
    override val progress get() = when (step) {
        MintStep.CHOOSE -> 0f
        MintStep.SENT -> 1f
        else -> (1 + strikes) / 4f
    }
    override val prompt get() = when (step) {
        MintStep.CHOOSE -> "mint-order"
        MintStep.SEAT -> "mint-seat"
        MintStep.AIM -> if (ready) "mint-ready" else "mint-aim"
        MintStep.STRIKE -> "mint-strike"
        MintStep.PRESENT -> "mint-present"
        MintStep.TAKE -> "mint-take"
        MintStep.SENT -> "mint-sent"
    }
    override val wrong get() = if (step == MintStep.AIM) "mint-miss" else "mint-wrong"

    private fun change(next: MintStep) {
        step = next
        elapsed = 0
    }

    override fun tap(slot: Int): Boolean {
        when (step) {
            MintStep.CHOOSE -> if (dies.getOrNull(slot) == requested) change(MintStep.SEAT) else return false
            MintStep.AIM -> if (slot == STELLA_HANDLE && ready) change(MintStep.STRIKE) else return false
            MintStep.TAKE -> if (slot == STELLA_BADGE) change(MintStep.SENT) else return false
            else -> return false
        }
        return true
    }

    override fun advance() {
        elapsed++
        when (step) {
            MintStep.SEAT -> if (elapsed >= SEAT_TICKS) change(MintStep.AIM)
            MintStep.AIM -> sweep = (sweep + 1) % (2 * TRACK_PIXELS)
            MintStep.STRIKE -> {
                if (elapsed == STELLA_CONTACT) strikes++
                if (elapsed >= STRIKE_TICKS) change(if (strikes == 2) MintStep.PRESENT else MintStep.AIM)
            }
            MintStep.PRESENT -> if (elapsed >= PRESENT_TICKS) change(MintStep.TAKE)
            else -> Unit
        }
    }

    override fun parts(): List<JobPart> = buildList {
        val t = when {
            step != MintStep.STRIKE -> .0
            elapsed <= STELLA_CONTACT -> elapsed.toDouble() / STELLA_CONTACT
            else -> (STRIKE_TICKS - elapsed).toDouble() / (STRIKE_TICKS - STELLA_CONTACT)
        }
        val stroke = t * t * (3 - 2 * t)
        val dieY = DIE_REST - stroke * TRAVEL
        val top = dieY + DIE_HEIGHT / 2
        add(JobPart("shaft", JobPoint(PRESS_X, (top + .828) / 2, BED_Z), Material.IRON_BLOCK, .142, .828 - top, .14))
        add(JobPart("shoe", JobPoint(PRESS_X, top + .038, BED_Z), Material.CUT_COPPER, .408, .076, .284))
        for ((i, die) in dies.withIndex()) {
            val chosen = requested == die
            val start = rack(i)
            val seat = when {
                !chosen || step == MintStep.CHOOSE -> .0
                step == MintStep.SEAT -> elapsed.toDouble() / SEAT_TICKS
                else -> 1.0
            }
            // Pull clear of the rack before travelling sideways, then slide into the ram.
            val ease = ((seat - .18) / .64).coerceIn(.0, 1.0)
            val slide = ease * ease * (3 - 2 * ease)
            val finish = JobPoint(PRESS_X, dieY, BED_Z)
            val at = (start - (start - finish) * slide).offset(dy = .071 * sin(PI * seat), dz = .433 * sin(PI * seat))
            val target = i.takeIf { step == MintStep.CHOOSE }
            add(JobPart("die$i", at, Material.CUT_COPPER, .354, DIE_HEIGHT, .145,
                glow = OriginJobFocus.NEXT.takeIf { chosen && target != null }, target = target))
            add(JobPart("enamel$i", at.offset(dz = .078), Material.DARK_PRISMARINE, .308, .285, .012))
            add(JobPart("crest$i", at.offset(dz = .098), die.icon, .282, fixed = true))
        }

        // Lever pivot and seat are fixed. The grip falls with the die and only becomes white inside the band.
        val handle = STELLA_HANDLE.takeIf { step == MintStep.AIM }
        val glow = if (ready) OriginJobFocus.NOW else 0xe7a454
        val angle = -.49 + 1.12 * stroke
        fun arm(length: Double) = JobPoint(1.151, .576 - length * sin(angle), -.109 + length * cos(angle))
        add(JobPart("lever", arm(.242), Material.STRIPPED_DARK_OAK_WOOD, .081, .081, .484, pitch = angle,
            target = handle, glow = glow.takeIf { handle != null }))
        add(JobPart("grip", arm(.475), Material.RED_TERRACOTTA, .197, .198, .224, pitch = angle,
            target = handle, glow = glow.takeIf { handle != null }))
        val middle = (zone.first + zone.last) / 2.0
        add(JobPart("gold", JobPoint(track(middle), .953, .194), Material.GOLD_BLOCK,
            (zone.last - zone.first + 1) * PIXEL, .115, .027))
        val cursor = track(pointer.toDouble())
        // The dark shoe stays readable on gold. The fine ivory centre marks the exact scoring pixel.
        val height = if (ready) .219 else .172
        add(JobPart("slider", JobPoint(cursor, .953, .224), Material.BLACK_CONCRETE,
            if (ready) .102 else .078, height, .028))
        add(JobPart("pointer", JobPoint(cursor, .953, .244), Material.WHITE_CONCRETE,
            if (ready) .046 else .032, height - .032, .012))
        if (!done || elapsed < 14) addAll(badge())
    }

    private fun badge() = buildList {
        val lift = when (step) {
            MintStep.PRESENT -> elapsed.toDouble() / PRESENT_TICKS
            MintStep.TAKE, MintStep.SENT -> 1.0
            else -> .0
        }
        val out = if (done) (elapsed / 14.0).coerceAtMost(1.0) else .0
        val angle = 1.27 * lift
        val scale = 1 - .9 * out * out
        val center = JobPoint(PRESS_X - 1.1 * lift - .52 * out,
            ANVIL_TOP + DISC_HEIGHT / 2 + .111 * lift + .10 * sin(lift * PI) + .28 * out,
            BED_Z + .315 * lift + .128 * out)
        fun at(y: Double, z: Double) =
            center.offset(dy = scale * (y * cos(angle) - z * sin(angle)), dz = scale * (y * sin(angle) + z * cos(angle)))
        val target = STELLA_BADGE.takeIf { step == MintStep.TAKE }
        val lit = OriginJobFocus.NEXT.takeIf { target != null }
        val rim = if (strikes >= 1) Material.GOLD_BLOCK else Material.CUT_COPPER
        add(JobPart("badge", center, rim, .438 * scale, DISC_HEIGHT * scale, .238 * scale,
            pitch = angle, glow = lit, target = target))
        for (side in listOf(-1, 1)) add(JobPart("tab$side", at(.0, .165 * side), rim,
            .296 * scale, DISC_HEIGHT * scale, .092 * scale, pitch = angle, glow = lit, focusTarget = target))
        if (strikes == 2) {
            add(JobPart("face", at(.039, .0), Material.DARK_PRISMARINE,
                .279 * scale, .014 * scale, .279 * scale, pitch = angle))
            add(JobPart("imprint", at(.057, .0), requested.icon,
                .253 * scale, fixed = true, pitch = angle - PI / 2, itemDepth = scale))
        }
    }
}

/** Fixed components are shared by all viewers. The travelling die and the gauge are private during play. */
internal fun stellaPress(): List<JobPart> = buildList {
    fun block(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
        add(JobPart(key, JobPoint(x, y, z), mat, w, h, d))
    }
    val walnut = Material.DARK_OAK_PLANKS
    val bronze = Material.CUT_COPPER
    val brass = Material.GOLD_BLOCK
    val enamel = Material.DARK_PRISMARINE
    block("rack", walnut, -.731, DIE_SHELF / 2, DIE_Z, 1.332, DIE_SHELF, .388)
    block("lip", brass, -.731, .181, -.051, 1.288, .037, .017)
    block("rack-back", walnut, -.731, .426, -.418, 1.335, .406, .069)
    block("rack-roof", Material.SPRUCE_PLANKS, -.731, .66, -.289, 1.371, .062, .397)
    for (i in 0..3) block("divider$i", bronze, -1.383 + i * .435, .426, -.267, .043, .406, .233)
    block("tray", enamel, -.62, .021, .305, .827, .042, .422)
    block("shield", Material.STRIPPED_DARK_OAK_WOOD, PRESS_X, .414, -.336, .856, .828, .105)
    block("platen", walnut, PRESS_X, .036, BED_Z, .838, .072, .705)
    block("anvil", Material.IRON_BLOCK, PRESS_X, .091, BED_Z, .642, .038, .532)
    for (side in listOf(-1, 1)) {
        val x = PRESS_X + .433 * side
        block("pillar$side", bronze, x, .414, -.178, .13, .828, .173)
        block("base$side", enamel, x, .063, -.178, .189, .126, .234)
        block("stud$side", brass, x, .766, -.075, .085, .087, .035)
    }
    block("axle", Material.IRON_BLOCK, 1.054, .576, -.109, .274, .124, .126)
    block("crown", enamel, PRESS_X, .945, -.077, 1.434, .234, .5)
    block("flange", bronze, PRESS_X, 1.1, -.077, 1.477, .076, .520)
    block("track", walnut, TRACK_X, .953, .177, 1.178, .162, .017)
    for (side in listOf(-1, 1)) block("peg$side", brass, TRACK_X + .565 * side, .953, .192, .031, .157, .025)
}
