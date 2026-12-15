package ru.arc.origin

import org.bukkit.Material
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal const val GUILD_FRAME = 2
internal const val GUILD_SEAL = 4
private const val LOAD_TICKS = 6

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
        // A narrow shelf on the rear edge leaves a gap at the centre for Chris.
        for (side in listOf(-1, 1)) {
            add(JobPart("post$side", table.offset(.37 * side, .241, -.33), Material.DARK_OAK_PLANKS, .068, .482, .092))
            add(JobPart("shelf$side", table.offset(.66 * side, .51, -.33), Material.SPRUCE_PLANKS, 1.15, .056, .28))
        }
        if (sent >= 22) return@buildList
        val away = ((sent - 12) / 10.0).coerceIn(0.0, 1.0)
        val scale = 1 - .88 * away * away
        val box = table.offset(1.40 * away * away, .34 * away, .11 + .16 * away)
        fun block(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            add(JobPart(key, box.offset(x * scale, y * scale, z * scale), mat, w * scale, h * scale, d * scale))
        }
        block("bottom", Material.DARK_OAK_PLANKS, 0.0, .027, 0.0, .94, .054, .54)
        block("back", Material.SPRUCE_PLANKS, 0.0, .177, -.246, .94, .246, .048)
        val front = .12 + .126 * (sent / 6.0).coerceAtMost(1.0)
        block("front", Material.OAK_PLANKS, 0.0, .054 + front / 2, .246, .94, front, .048)
        for (side in listOf(-1, 1)) {
            block("rim$side", Material.SPRUCE_PLANKS, .446 * side, .177, 0.0, .048, .246, .444)
        }
        if (sent < 4) samples.forEachIndexed { slot, material ->
            val start = table.offset((slot - 1.5) * .58 + if (slot < 2) -.08 else .08, .805, -.33)
            val index = packed.indexOf(slot)
            if (index < 0) {
                if (packed.size < 2) add(JobPart("sample$slot", start, material, .53, target = slot.takeUnless { moving }))
            } else {
                val t = if (index == packed.lastIndex && moving) elapsed.toDouble() / LOAD_TICKS else 1.0
                val end = box.offset((index - .5) * .395, .234 - .014 * sent, 0.0)
                val point = start - (start - end) * t
                add(JobPart("sample$slot", point.offset(dy = .24 * sin(t * PI)), material, .53 - .20 * t - .03 * sent))
            }
        }
        if (!ready && !sealed) return@buildList
        if (sealed) {
            // The lid drops first, then the red stamp meets it and leaves a seal.
            val lift = .16 * (1 - sent / 6.0).coerceAtLeast(0.0)
            block("lid", Material.STRIPPED_BIRCH_WOOD, 0.0, .334 + lift, 0.0, .97, .068, .57)
            block("ribbon", Material.RED_TERRACOTTA, 0.0, .373 + lift, 0.0, .115, .01, .57)
            block("band", Material.RED_TERRACOTTA, 0.0, (.378 + lift) / 2, .291, .115, .378 + lift, .012)
            if (sent >= 8) block("wax", Material.RED_CONCRETE, 0.0, .397, 0.0, .212, .038, .17)
        }
        if (sent <= 12) {
            val rise = if (sent <= 8) .30 * (1 - sent / 8.0) else (sent - 8) * .085
            val base = box.offset(dy = .455 + rise)
            add(JobPart("stamp", base, Material.RED_CONCRETE, .36, .078, .25,
                glow = if (ready) 0xffc15c else null, target = GUILD_SEAL.takeIf { ready }))
            add(JobPart("brass", base.offset(dy = .06), Material.GOLD_BLOCK, .32, .042, .21))
            add(JobPart("grip", base.offset(dy = .156), Material.DARK_OAK_PLANKS, .135, .15, .135))
            add(JobPart("knob", base.offset(dy = .265), Material.RED_TERRACOTTA, .225, .068, .18))
        }
    }
}
