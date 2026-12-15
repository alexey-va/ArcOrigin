package ru.arc.origin

import org.bukkit.Material
import org.bukkit.enchantments.Enchantment
import ru.arc.config.Config
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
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
    from: JobPoint,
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

    // Face the reader at the start of the order. The targets stay put while they aim or walk closer.
    private val heading = atan2(from.x - layout.table.x, from.z - layout.table.z)
    private fun point(side: Double, up: Double, front: Double = 0.0) = layout.table.offset(
        side * cos(heading) + front * sin(heading), up, -side * sin(heading) + front * cos(heading),
    )

    private val bookRow = books.indices.map { point((it - 1) * 1.04, 1.98) }
    private val lapis = point(.79, 1.18)
    private val blank = point(0.0, 1.18)
    private val result = point(0.0, 1.48)
    private var source = bookRow[requested]

    private fun move(from: JobPoint, to: JobPoint, t: Double, arc: Double = 0.0) =
        (from - (from - to) * (t * t * (3 - 2 * t))).offset(dy = arc * sin(PI * t))

    private fun selectedBook() = move(source, point(-.79, 1.18), (elapsed / 8.0).coerceAtMost(1.0))

    private fun change(next: CharmStage) {
        stage = next
        elapsed = 0
    }

    fun tap(target: Int): Boolean {
        when (stage) {
            CharmStage.BOOK -> if (target == requested) change(CharmStage.LAPIS) else return false
            CharmStage.LAPIS -> {
                if (target != CHARM_LAPIS) return false
                source = selectedBook()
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
        CharmStage.BOOK -> bookRow[1]
        CharmStage.LAPIS -> lapis
        else -> result
    }

    fun parts(): List<JobPart> = buildList {
        add(JobPart("table", layout.table.offset(dy = .5), Material.ENCHANTING_TABLE, 1.0, depth = 1.0))
        val t = (elapsed.toDouble() / layout.transfer).coerceAtMost(1.0)
        val ready = stage == CharmStage.HANDOVER || stage == CharmStage.DELIVERED
        val lift = when {
            ready -> 1.0
            stage == CharmStage.ENCHANTING -> t
            else -> 0.0
        }
        val piece = move(blank, result, lift)
        val item = JobPart("item", piece, order.material, .90 + .18 * lift,
            item = if (ready) order.finishedStack else null,
            glow = if (stage == CharmStage.HANDOVER) 0xf1c0ff else null,
            target = if (stage == CharmStage.HANDOVER) CHARM_ITEM else null)
        if (stage != CharmStage.DELIVERED) add(item)
        when (stage) {
            CharmStage.BOOK -> books.forEachIndexed { index, spell ->
                add(JobPart("book$index", bookRow[index], Material.ENCHANTED_BOOK, .93,
                    item = spell.bookStack, target = index, label = layout.line("label", order = spell)))
            }
            CharmStage.LAPIS -> {
                add(JobPart("book${requested}", selectedBook(), Material.ENCHANTED_BOOK, .93, item = order.bookStack))
                add(JobPart("lapis", lapis, Material.LAPIS_LAZULI, .90, glow = 0x85cbff, target = CHARM_LAPIS))
            }
            CharmStage.ENCHANTING -> {
                add(JobPart("lapis", move(lapis, piece, t, .25), Material.LAPIS_LAZULI, .90 * (1 - t), angle = t * PI))
                add(JobPart("book${requested}", move(source, piece, t, .25),
                    Material.ENCHANTED_BOOK, .93 * (1 - t), angle = -.4 * t, item = order.bookStack))
            }
            CharmStage.HANDOVER -> Unit
            CharmStage.DELIVERED -> if (elapsed < 12) {
                val leave = elapsed / 12.0
                add(item.copy(at = move(piece, point(0.0, 1.0, -.62), leave, .22), width = item.width * (1 - leave), height = item.height * (1 - leave)))
            }
        }
    }
}
