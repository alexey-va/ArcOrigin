package ru.arc.origin

import org.bukkit.Material
import org.bukkit.enchantments.Enchantment
import ru.arc.config.Config
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal const val CHARMS_WORLD = "rc_origin_spawn"

internal class OriginCharmsLayout(source: Config) {
    private fun point(value: String): JobPoint {
        val xyz = value.split(',').map { it.trim().toDouble() }
        require(xyz.size == 3 && xyz.all(Double::isFinite)) { "Invalid charm position: $value" }
        return JobPoint(xyz[0], xyz[1], xyz[2])
    }

    private val min = point(source.string("hall.min"))
    private val max = point(source.string("hall.max"))
    val table = point(source.string("hall.table"))
    val bench = OriginCharmsBench(table)
    val reach = source.real("hall.reach", 3.75).coerceIn(2.0, 4.5)
    val frame = source.int("timing.frame-ticks", 2).coerceIn(1, 4)
    val transfer = source.int("timing.transfer-ticks", 20).coerceIn(12, 40)
    val result = source.int("timing.result-ticks", 24).coerceIn(16, 40)
    val clickGap = source.int("timing.click-gap-ticks", 4).coerceIn(2, 8)
    val text: Map<String, String> = source.map("text")

    init {
        require(min.y >= 70 && max.y < 74 && min.y < max.y && contains(table) && table.y in 70.9..71.2) {
            "Check the enchanting table and hall on Y71"
        }
    }

    fun contains(at: JobPoint) = at.x in min.x..max.x && at.y in min.y..max.y && at.z in min.z..max.z
}

/** Resolve enchantments only when building client-side stacks on the Paper thread. */
internal enum class CharmOrder(val material: Material, val enchantment: () -> Enchantment) {
    FISHER(Material.FISHING_ROD, { Enchantment.LURE }),
    MINER(Material.IRON_PICKAXE, { Enchantment.FORTUNE }),
    SHEPHERD(Material.SHEARS, { Enchantment.UNBREAKING }),
    DIVER(Material.TURTLE_HELMET, { Enchantment.AQUA_AFFINITY }),
    COURIER(Material.LEATHER_BOOTS, { Enchantment.FEATHER_FALLING }),
    FARMER(Material.IRON_HOE, { Enchantment.EFFICIENCY }),
    ;

    val key = name.lowercase()
    val bookStack = { enchantedStack(Material.ENCHANTED_BOOK, enchantment()) }
    val finishedStack = { enchantedStack(material, enchantment()) }
}

internal enum class CharmStage { BOOK, LAPIS, ENCHANTING, HANDOVER, DELIVERED }
internal const val CHARM_LAPIS = 3
internal const val CHARM_ITEM = 4

/** Only the player's handover completes an order. The clock moves props and applies the visual enchantment. */
internal class OriginCharmsCase(
    private val layout: OriginCharmsLayout,
    val order: CharmOrder,
    random: Random = Random.Default,
) {
    val id: UUID = UUID.randomUUID()
    val books = (CharmOrder.entries.filter { it != order }.shuffled(random).take(2) + order).shuffled(random)
    val requested = books.indexOf(order)
    var stage = CharmStage.BOOK
        private set
    var elapsed = 0
        private set
    val animating get() = when (stage) {
        CharmStage.LAPIS -> elapsed < 8
        CharmStage.ENCHANTING -> true
        CharmStage.DELIVERED -> elapsed < 12
        else -> false
    }
    val progress get() = when (stage) {
        CharmStage.BOOK -> 0f
        CharmStage.LAPIS -> .33f
        CharmStage.ENCHANTING -> .5f + .25f * elapsed / layout.transfer
        CharmStage.HANDOVER -> .75f
        CharmStage.DELIVERED -> 1f
    }

    private val bench = layout.bench
    private val source = bench.bays[requested]
    private var reading = .0

    private fun move(from: JobPoint, to: JobPoint, t: Double, arc: Double = .0) =
        (from - (from - to) * (t * t * (3 - 2 * t))).offset(dy = arc * sin(PI * t))

    private fun change(next: CharmStage) {
        stage = next
        elapsed = 0
    }

    fun tap(target: Int): Boolean {
        when (stage) {
            CharmStage.BOOK -> if (target == requested) change(CharmStage.LAPIS) else return false
            CharmStage.LAPIS -> {
                if (target != CHARM_LAPIS) return false
                // The next animation must continue from the same pose even on an early second click.
                reading = (elapsed / 8.0).coerceAtMost(1.0)
                change(CharmStage.ENCHANTING)
            }
            CharmStage.HANDOVER -> if (target == CHARM_ITEM) change(CharmStage.DELIVERED) else return false
            else -> return false
        }
        return true
    }

    fun advance() {
        elapsed += layout.frame
        if (stage == CharmStage.ENCHANTING && elapsed >= layout.transfer) change(CharmStage.HANDOVER)
    }

    fun focus() = when (stage) {
        CharmStage.BOOK -> bench.bays[1]
        CharmStage.LAPIS -> bench.lapis
        else -> bench.work
    }

    fun parts(): List<JobPart> = buildList {
        val t = (elapsed.toDouble() / layout.transfer).coerceAtMost(1.0)
        val press = if (stage == CharmStage.ENCHANTING) sin(PI * (t * 1.6).coerceAtMost(1.0)) else .0
        addAll(bench.ram(press))
        if (stage == CharmStage.BOOK || stage == CharmStage.LAPIS) {
            add(bench.crystal(active = stage == CharmStage.LAPIS))
        } else if (stage == CharmStage.ENCHANTING && t < .3) {
            add(bench.crystal(1 - press))
        }

        // Each book has its own slot. Only the chosen volume leaves the rack.
        books.forEachIndexed { index, spell ->
            if (stage == CharmStage.BOOK || index != requested) {
                val selectable = stage == CharmStage.BOOK
                add(JobPart("book$index", bench.bays[index], Material.ENCHANTED_BOOK, OriginCharmsBench.BOOK_SIZE,
                    target = if (selectable) index else null, item = spell.bookStack, fixed = true,
                    label = if (selectable) layout.line("label", order = spell) else null))
            } else if (stage == CharmStage.LAPIS || stage == CharmStage.ENCHANTING) {
                val open = ((if (stage == CharmStage.LAPIS) .0 else reading) + elapsed / 8.0).coerceAtMost(1.0)
                val transfer = if (stage == CharmStage.ENCHANTING) ((t - .42) / .58).coerceIn(.0, 1.0) else .0
                // Pull the spine clear of the dividers before sliding across the counter.
                val slide = move(source, bench.left, open)
                val at = slide.copy(z = bench.left.z - (bench.left.z - source.z) * (1 - open) * (1 - open))
                add(JobPart("book$index", move(at, bench.work, transfer, .16), Material.ENCHANTED_BOOK,
                    (OriginCharmsBench.BOOK_SIZE - .11 * open) * (1 - transfer), item = spell.bookStack,
                    pitch = OriginCharmsBench.MAT_PITCH * open, fixed = true))
            }
        }
        if (stage == CharmStage.DELIVERED && elapsed >= 12) return@buildList
        val leaving = if (stage == CharmStage.DELIVERED) elapsed / 12.0 else .0
        val ready = stage == CharmStage.HANDOVER || stage == CharmStage.DELIVERED
        add(JobPart("item", move(bench.work, bench.output, leaving, .21), order.material, .736 * (1 - leaving),
            fixed = true, pitch = OriginCharmsBench.MAT_PITCH, item = if (ready) order.finishedStack else null,
            glow = if (stage == CharmStage.HANDOVER) 0xf1c0ff else null,
            target = if (stage == CharmStage.HANDOVER) CHARM_ITEM else null))
    }
}
