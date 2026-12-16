package ru.arc.origin

import org.bukkit.Material
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

internal const val GUILD_FRAME = 2
internal const val GUILD_SEAL = 4
private const val LOAD_TICKS = 6
private val sampleX = listOf(-1.23, -.78, .78, 1.23)
private const val PAD_HEIGHT = .046
private const val SEAL_X = -.275

// The 16px generated item model is centred at row 8. Ignore transparent rows below the sprite.
private fun Material.foot(size: Double) = size / 16 * when (this) {
    Material.WHEAT, Material.BLUE_DYE -> 8
    Material.EGG, Material.IRON_INGOT, Material.PAPER, Material.EMERALD, Material.GOLD_INGOT, Material.POTATO -> 6
    else -> 7
}

internal enum class GuildOrder(first: Material, second: Material) {
    GARDENER(Material.APPLE, Material.HONEY_BOTTLE),
    BAKER(Material.WHEAT, Material.EGG),
    SMITH(Material.IRON_INGOT, Material.COAL),
    SCRIBE(Material.FEATHER, Material.PAPER),
    TAILOR(Material.LEATHER, Material.STRING),
    JEWELLER(Material.EMERALD, Material.GOLD_INGOT),
    COOK(Material.CARROT, Material.POTATO),
    ARTIST(Material.BLUE_DYE, Material.BRUSH);

    val goods = listOf(first, second)
}

internal class GuildDeck(private val random: Random = Random.Default) {
    private val orders = OriginJobDeck(GuildOrder.entries, random)

    fun draw(): OriginGuildCase {
        val order = orders.draw()
        val others = GuildOrder.entries.filter { it != order }.flatMap { it.goods }.shuffled(random)
        return OriginGuildCase(order, (order.goods + others.take(2)).shuffled(random))
    }
}

/** Only an actual press of the stamp seals a parcel. Timers only move the chosen samples. */
internal class OriginGuildCase(val order: GuildOrder, val samples: List<Material>) {
    val id: UUID = UUID.randomUUID()
    private val packed = mutableListOf<Int>()
    var elapsed = 0
        private set
    var sealed = false
        private set
    val moving get() = !sealed && packed.isNotEmpty() && elapsed < LOAD_TICKS
    val ready get() = !sealed && !moving && packed.size == 2
    val needed get() = order.goods.filterNot { samples.indexOf(it) in packed }
    val progress get() = if (sealed) 1f else packed.size / 3f

    fun tap(slot: Int): Boolean {
        if (sealed || moving) return false
        if (slot == GUILD_SEAL && ready) sealed = true
        else if (samples.getOrNull(slot) in order.goods && slot !in packed) packed += slot
        else return false
        elapsed = 0
        return true
    }

    fun advance() { elapsed += GUILD_FRAME }

    fun parts(table: JobPoint): List<JobPart> = buildList {
        val sent = if (sealed) elapsed else 0
        // Extend the native tabletop on either side. The two feet stand on the carpet at Y 72 + 1/16.
        val leg = table.y - .125 - 72.0625
        for (side in listOf(-1, 1)) {
            add(JobPart("post$side", table.offset(1.20 * side, -.125 - leg / 2), Material.DARK_OAK_PLANKS, .24, leg, .40))
            add(JobPart("shelf$side", table.offset(1.004 * side, -.0625), Material.SPRUCE_PLANKS, .894, .125, .56))
        }
        sampleX.forEachIndexed { slot, x ->
            add(JobPart("pad$slot", table.offset(x, PAD_HEIGHT / 2), Material.DARK_PRISMARINE, .408, PAD_HEIGHT, .38))
        }
        if (sent >= 22) return@buildList
        val away = ((sent - 12) / 10.0).coerceIn(0.0, 1.0)
        val scale = 1 - .88 * away * away
        val box = table.offset(1.40 * away * away, (.08 + .26 * away) * away, .11 + .16 * away)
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
            val start = table.offset(sampleX[slot], PAD_HEIGHT + material.foot(.40))
            val index = packed.indexOf(slot)
            if (index < 0) {
                if (packed.size < 2) add(JobPart("sample$slot", start, material, .40,
                    glow = OriginJobFocus.NEXT.takeIf { !moving && material in order.goods },
                    target = slot.takeUnless { moving }, fixed = true))
            } else {
                val t = if (index == packed.lastIndex && moving) elapsed.toDouble() / LOAD_TICKS else 1.0
                val size = .40 - .10 * t - .03 * sent
                val end = box.offset((index - .5) * .395, .054 + material.foot(size))
                // Lift forward clear of the other samples before crossing to the box.
                val arc = sin(t * PI)
                val point = start - (start - end) * ((t - .30) / .40).coerceIn(0.0, 1.0)
                add(JobPart("sample$slot", point.offset(dy = .24 * arc, dz = .20 * arc), material, size, fixed = true))
            }
        }
        if (!ready && !sealed) return@buildList
        if (sealed) {
            // The lid drops first, then the red stamp meets it and leaves a seal.
            val lift = .072 * (1 - closed)
            block("lid", Material.STRIPPED_BIRCH_WOOD, 0.0, .334 + lift, 0.0, .97, .068, .54)
            block("ribbon", Material.RED_TERRACOTTA, SEAL_X, .373 + lift, 0.0, .115, .01, .54)
            block("band", Material.RED_TERRACOTTA, SEAL_X, (.378 + lift) / 2, .276, .115, .378 + lift, .012)
            if (sent >= 8) block("wax", Material.RED_CONCRETE, SEAL_X, .397, 0.0, .212, .038, .17)
        }
        if (sent <= 16) {
            // Pick the stamp up from the left pad, press vertically at tick 8, then put it back.
            val phase = 1 - abs(sent - 8) / 8.0
            val slide = ((phase - .25) * 2).coerceIn(0.0, 1.0)
            val rest = PAD_HEIGHT + .039
            val base = table.offset(sampleX[1] + (SEAL_X - sampleX[1]) * slide,
                rest + (.455 - rest) * phase + .30 * sin(phase * PI), .11 * slide)
            add(JobPart("stamp", base, Material.RED_CONCRETE, .36, .078, .25,
                glow = OriginJobFocus.NEXT.takeIf { ready }, target = GUILD_SEAL.takeIf { ready }))
            add(JobPart("brass", base.offset(dy = .06), Material.GOLD_BLOCK, .32, .042, .21))
            add(JobPart("grip", base.offset(dy = .156), Material.DARK_OAK_PLANKS, .135, .15, .135))
            add(JobPart("knob", base.offset(dy = .265), Material.RED_TERRACOTTA, .225, .068, .18,
                glow = OriginJobFocus.NEXT.takeIf { ready }, focusTarget = GUILD_SEAL.takeIf { ready }))
        }
    }
}
