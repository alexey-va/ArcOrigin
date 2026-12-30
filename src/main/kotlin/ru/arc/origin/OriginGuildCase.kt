package ru.arc.origin

import org.bukkit.Material
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

internal const val GUILD_FRAME = 2
internal const val GUILD_SEAL = 8
private const val LOAD_TICKS = 8
private const val TIE_TICKS = 10
internal val SAMPLE_X = List(6) { (it - 2.5) * .527 }
internal const val SAMPLE_Z = -.325
internal const val PAD_Y = .328
internal const val BOX_Z = .204
private const val SEAL_X = -.275
private const val MAT_Y = .024

// Generated 16px sprites are centred at row 8. Ignore transparent rows below the sprite.
private fun Material.foot(size: Double) = size / 16 * when (this) {
    Material.WHEAT, Material.BLUE_DYE -> 8
    Material.EGG, Material.IRON_INGOT, Material.PAPER, Material.EMERALD, Material.GOLD_INGOT, Material.POTATO -> 6
    else -> 7
}

internal enum class GuildOrder(vararg goods: Material) {
    GARDENER(Material.APPLE, Material.HONEY_BOTTLE, Material.CARROT),
    BAKER(Material.WHEAT, Material.EGG, Material.HONEY_BOTTLE),
    SMITH(Material.IRON_INGOT, Material.COAL, Material.LEATHER),
    SCRIBE(Material.FEATHER, Material.PAPER, Material.BLUE_DYE),
    TAILOR(Material.LEATHER, Material.STRING, Material.BLUE_DYE),
    JEWELLER(Material.EMERALD, Material.GOLD_INGOT, Material.IRON_INGOT),
    COOK(Material.CARROT, Material.POTATO, Material.EGG),
    ARTIST(Material.BLUE_DYE, Material.BRUSH, Material.PAPER);

    val goods = goods.toList()
}

internal enum class GuildRibbon(val slot: Int, val x: Double, val cloth: Material, val bands: Int) {
    RED(6, -1.18, Material.RED_CONCRETE, 1),
    BLUE(7, 1.18, Material.BLUE_CONCRETE, 2),
}

internal class GuildDeck(private val random: Random = Random.Default) {
    private val orders = OriginJobDeck(GuildOrder.entries, random)
    private val goods = GuildOrder.entries.flatMap { it.goods }.distinct()

    fun draw(): OriginGuildCase {
        val order = orders.draw()
        val others = (goods - order.goods.toSet()).shuffled(random).take(3)
        return OriginGuildCase(order, (order.goods + others).shuffled(random), GuildRibbon.entries.random(random))
    }
}

internal enum class PackingStep { GOODS, LOADING, RIBBON, WRAPPING, SEAL, SENT }

/** Only a press of the stamp seals a parcel. A timer may move a good or a ribbon, never submit an order. */
internal class OriginGuildCase(
    val order: GuildOrder, val samples: List<Material>, val ribbon: GuildRibbon,
) : GuildWork {
    override val id: UUID = UUID.randomUUID()
    private val packed = mutableListOf<Int>()
    var step = PackingStep.GOODS
        private set
    override var elapsed = 0
        private set
    override val done get() = step == PackingStep.SENT
    override val animating get() = step == PackingStep.LOADING || step == PackingStep.WRAPPING || done
    val needed get() = order.goods.filterNot { samples.indexOf(it) in packed }
    override val progress get() = when (step) {
        PackingStep.SENT -> 1f
        PackingStep.SEAL, PackingStep.WRAPPING -> .8f
        else -> packed.size / 5f
    }
    override val prompt get() = when (step) {
        PackingStep.GOODS -> "order"
        PackingStep.LOADING -> "packing"
        PackingStep.RIBBON -> "ribbon"
        PackingStep.WRAPPING -> "wrapping"
        PackingStep.SEAL -> "seal"
        PackingStep.SENT -> "sent"
    }
    override val wrong get() = if (step == PackingStep.RIBBON) "wrong-ribbon" else "wrong"

    override fun tap(slot: Int): Boolean {
        step = when (step) {
            PackingStep.GOODS -> {
                if (samples.getOrNull(slot) !in order.goods || slot in packed) return false
                packed += slot
                PackingStep.LOADING
            }
            PackingStep.RIBBON -> if (slot == ribbon.slot) PackingStep.WRAPPING else return false
            PackingStep.SEAL -> if (slot == GUILD_SEAL) PackingStep.SENT else return false
            else -> return false
        }
        elapsed = 0
        return true
    }

    override fun advance() {
        elapsed += GUILD_FRAME
        if (step == PackingStep.LOADING && elapsed >= LOAD_TICKS) {
            step = if (packed.size == order.goods.size) PackingStep.RIBBON else PackingStep.GOODS
        }
        if (step == PackingStep.WRAPPING && elapsed >= TIE_TICKS) step = PackingStep.SEAL
    }

    override fun parts(): List<JobPart> = buildList {
        val sent = if (done) elapsed else 0
        if (sent >= 22) return@buildList
        val away = ((sent - 12) / 10.0).coerceIn(0.0, 1.0)
        val scale = 1 - .88 * away * away
        val box = JobPoint(1.40 * away * away, MAT_Y + (.08 + .26 * away) * away, BOX_Z + .16 * away)
        fun block(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            add(JobPart(key, box.offset(x * scale, y * scale, z * scale), mat, w * scale, h * scale, d * scale))
        }
        block("bottom", Material.DARK_OAK_PLANKS, 0.0, .027, 0.0, .94, .054, .54)
        val closed = (sent / 6.0).coerceAtMost(1.0)
        val front = .075 + .171 * closed
        block("front", Material.OAK_PLANKS, 0.0, .054 + front / 2, .246, .94, front, .048)
        val rim = .126 + .12 * closed
        block("back", Material.SPRUCE_PLANKS, 0.0, .054 + rim / 2, -.246, .94, rim, .048)
        for (side in listOf(-1, 1)) {
            block("rim$side", Material.SPRUCE_PLANKS, .446 * side, .054 + rim / 2, 0.0, .048, rim, .444)
        }
        if (sent < 4) samples.forEachIndexed { slot, material ->
            val start = JobPoint(SAMPLE_X[slot], PAD_Y + material.foot(.44), SAMPLE_Z)
            val index = packed.indexOf(slot)
            if (index < 0) {
                val exposed = step == PackingStep.GOODS
                if (step == PackingStep.LOADING || exposed) add(JobPart("sample$slot", start, material, .44,
                    glow = OriginJobFocus.NEXT.takeIf { exposed && material in order.goods },
                    target = slot.takeIf { exposed }, fixed = true))
            } else {
                val t = if (index == packed.lastIndex && step == PackingStep.LOADING) elapsed.toDouble() / LOAD_TICKS else 1.0
                val size = .44 - .18 * t - .03 * sent
                val end = box.offset((index - 1) * .274, .054 + material.foot(size))
                // Lift forward clear of the other samples before crossing to the box.
                val arc = sin(t * PI)
                val point = start - (start - end) * ((t - .22) / .56).coerceIn(0.0, 1.0)
                add(JobPart("sample$slot", point.offset(dy = .23 * arc, dz = .26 * arc), material, size, fixed = true))
            }
        }
        if (!done) {
            // The same relief pattern is sewn onto the ticket and the spool. Colour is optional.
            addAll(spools(step == PackingStep.RIBBON))
            val swatch = box.offset(.226, .12, .284)
            add(JobPart("swatch", swatch, ribbon.cloth, .284, .213, .026))
            addAll(stripes("swatch", ribbon, swatch.offset(dz = .018), .22))
            if (step == PackingStep.WRAPPING) {
                val t = elapsed.toDouble() / TIE_TICKS
                val end = box.offset(SEAL_X, .074, .282)
                val start = JobPoint(ribbon.x, .17, .397)
                val point = start - (start - end) * t
                add(JobPart("band", point.offset(dy = .23 * sin(PI * t)), ribbon.cloth, .115, .148, .012))
            }
        }
        if (step != PackingStep.SEAL && !done) return@buildList
        if (done) {
            // The lid drops first, then the red stamp meets it and leaves a seal.
            val lift = .072 * (1 - closed)
            block("lid", Material.STRIPPED_BIRCH_WOOD, 0.0, .334 + lift, 0.0, .97, .068, .54)
            block("ribbon", ribbon.cloth, SEAL_X, .373 + lift, 0.0, .115, .01, .54)
            block("band", ribbon.cloth, SEAL_X, (.378 + lift) / 2, .276, .115, .378 + lift, .012)
            if (sent >= 8) block("wax", Material.RED_CONCRETE, SEAL_X, .397, 0.0, .212, .038, .17)
        } else block("band", ribbon.cloth, SEAL_X, .074, .276, .115, .148, .012)
        if (sent <= 16) {
            // Carry the stamp by its handle, press at tick 8 and return to the same seat.
            val phase = 1 - abs(sent - 8) / 8.0
            val slide = ((phase - .25) * 2).coerceIn(0.0, 1.0)
            val rest = .039
            val base = JobPoint(-.757 + (SEAL_X + .757) * slide,
                rest + (MAT_Y + .455 - rest) * phase + .30 * sin(phase * PI), BOX_Z)
            val target = GUILD_SEAL.takeUnless { done }
            val glow = OriginJobFocus.NEXT.takeUnless { done }
            add(JobPart("stamp", base, Material.RED_CONCRETE, .36, .078, .25, glow = glow, target = target))
            add(JobPart("brass", base.offset(dy = .06), Material.GOLD_BLOCK, .32, .042, .21))
            add(JobPart("grip", base.offset(dy = .156), Material.DARK_OAK_PLANKS, .135, .15, .135))
            add(JobPart("knob", base.offset(dy = .265), Material.RED_TERRACOTTA, .225, .068, .18,
                glow = glow, focusTarget = target))
        }
    }

    private fun spools(active: Boolean) = buildList {
        for (roll in GuildRibbon.entries) {
            val center = JobPoint(roll.x, .17, .182)
            val id = roll.slot
            val target = id.takeIf { active }
            add(JobPart("roll$id", center, roll.cloth, .336, .264, .334,
                glow = OriginJobFocus.NEXT.takeIf { active }, target = target))
            for (side in listOf(-1, 1)) add(JobPart("disc$id-$side", center.offset(dy = side * .151),
                Material.STRIPPED_BIRCH_WOOD, .386, .038, .383))
            addAll(stripes("roll$id", roll, center.offset(dz = .172), .304))
        }
    }

    private fun stripes(key: String, spool: GuildRibbon, center: JobPoint, width: Double) =
        List(spool.bands) { i ->
            JobPart("$key-stripe$i", center.offset(dy = (i - (spool.bands - 1) * .5) * .087),
                Material.SMOOTH_SANDSTONE, width, .038, .010)
        }
}
