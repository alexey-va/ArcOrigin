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
    val iris = IrisSettings(source, table)
    val kaspar = KasparSettings(source, table)
    val bench = OriginCharmsBench(table)
    val scribe = OriginScribeDesk(table)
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

internal enum class CharmStage { BOOK, LAPIS, ENCHANTING, INK, PAGE, WRITING, BINDING, HANDOVER, DELIVERED }
internal const val CHARM_LAPIS = 3
internal const val CHARM_ITEM = 4
internal const val CHARM_INK = 5
internal const val CHARM_PAGE = 6
internal const val CHARM_BATCH = 3
internal const val WRITE_TICKS = 16
internal const val BIND_TICKS = 10

/** Only the player's handover completes an order. The clock moves props and applies the visual enchantment. */
internal class OriginCharmsCase(
    private val layout: OriginCharmsLayout,
    val order: CharmOrder,
    random: Random = Random.Default,
    val scribing: Boolean = false,
) {
    val id: UUID = UUID.randomUUID()
    val books = (CharmOrder.entries.filter { it != order }.shuffled(random).take(2) + order).shuffled(random)
    val requested = books.indexOf(order)
    var written = 0
        private set
    var writing = -1
        private set
    var stage = if (scribing) CharmStage.INK else CharmStage.BOOK
        private set
    var elapsed = 0
        private set
    val animating get() = when (stage) {
        CharmStage.LAPIS -> elapsed < 8
        CharmStage.ENCHANTING, CharmStage.WRITING, CharmStage.BINDING -> true
        CharmStage.DELIVERED -> !scribing && elapsed < 12
        else -> false
    }
    val progress get() = when (stage) {
        CharmStage.INK, CharmStage.BOOK -> 0f
        CharmStage.PAGE -> .15f + written.countOneBits() * .25f
        CharmStage.WRITING -> .15f + (written.countOneBits() + elapsed.toFloat() / WRITE_TICKS) * .25f
        CharmStage.BINDING -> .65f + .10f * elapsed / BIND_TICKS
        CharmStage.LAPIS -> .33f
        CharmStage.ENCHANTING -> .5f + .25f * elapsed / layout.transfer
        CharmStage.HANDOVER -> .75f
        CharmStage.DELIVERED -> 1f
    }

    private val bench = layout.bench
    private var reading = .0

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
            CharmStage.INK -> if (target == CHARM_INK) change(CharmStage.PAGE) else return false
            CharmStage.PAGE -> {
                val index = target - CHARM_PAGE
                if (index !in 0..1 || written and (1 shl index) != 0) return false
                writing = index
                change(CharmStage.WRITING)
            }
            CharmStage.HANDOVER -> if (target == CHARM_ITEM) change(CharmStage.DELIVERED) else return false
            else -> return false
        }
        return true
    }

    fun advance() {
        elapsed += layout.frame
        when (stage) {
            CharmStage.WRITING -> if (elapsed >= WRITE_TICKS) {
                written = written or (1 shl writing)
                writing = -1
                change(if (written == 3) CharmStage.BINDING else CharmStage.PAGE)
            }
            CharmStage.BINDING -> if (elapsed >= BIND_TICKS) change(CharmStage.HANDOVER)
            CharmStage.ENCHANTING -> if (elapsed >= layout.transfer) change(CharmStage.HANDOVER)
            else -> Unit
        }
    }

    fun facesReader(eye: JobPoint) = if (scribing) layout.scribe.facesReader(eye) else bench.facesReader(eye)
    private val nextPage get() = if (written == 1) 1 else 0
    fun focus() = when (stage) {
        CharmStage.BOOK -> bench.bays[1]
        CharmStage.LAPIS -> bench.lapis
        CharmStage.INK -> layout.scribe.ink
        CharmStage.PAGE -> layout.scribe.page(nextPage)
        CharmStage.WRITING -> layout.scribe.page(writing)
        CharmStage.BINDING -> layout.scribe.book
        else -> if (scribing) layout.scribe.work else bench.work
    }

    /** Either blank page is valid. Guide one, then let the chosen leaf keep the player's attention. */
    fun glint(aimed: Int?): JobPoint? = when (stage) {
        CharmStage.BOOK -> bench.bays[requested].offset(dy = -.12, dz = .15).takeUnless { aimed == requested }
        CharmStage.LAPIS -> bench.lapis.offset(dy = .10).takeUnless { aimed == CHARM_LAPIS }
        CharmStage.INK -> layout.scribe.ink.takeUnless { aimed == CHARM_INK }
        CharmStage.PAGE -> focus().takeIf { aimed == null }
        CharmStage.HANDOVER -> focus().offset(dz = .08).takeUnless { aimed == CHARM_ITEM }
        else -> null
    }

    fun parts(): List<JobPart> = buildList {
        if (scribing) {
            val motion = when (stage) {
                CharmStage.WRITING -> elapsed.toDouble() / WRITE_TICKS
                CharmStage.BINDING -> elapsed.toDouble() / BIND_TICKS
                else -> .0
            }
            addAll(if (stage == CharmStage.DELIVERED) layout.scribe.idle
                else layout.scribe.parts(order, stage, written, writing, motion))
            return@buildList
        }
        val t = (elapsed.toDouble() / layout.transfer).coerceAtMost(1.0)
        val press = if (stage == CharmStage.ENCHANTING) sin(PI * (t * 1.60).coerceAtMost(1.0)) else .0
        val charge = when(stage) {
            CharmStage.ENCHANTING -> ((t - .25) / .70).coerceIn(.0,1.0)
            CharmStage.HANDOVER -> 1.0
            else -> .0
        }
        val open = when(stage) {
            CharmStage.BOOK -> .0
            CharmStage.LAPIS -> (elapsed / 8.0).coerceAtMost(1.0)
            CharmStage.ENCHANTING -> (reading + elapsed / 8.0).coerceAtMost(1.0)
            CharmStage.HANDOVER -> 1.0
            CharmStage.DELIVERED -> 1.0 - (elapsed / 10.0).coerceAtMost(1.0)
            else -> error("Scribe step on the enchanting bench")
        }
        addAll(bench.volumes(books.takeUnless { stage == CharmStage.DELIVERED }, layout,
            if (stage == CharmStage.BOOK) -1 else requested, open, requested))
        addAll(bench.mechanism(press,charge,stage == CharmStage.LAPIS))
        if (stage == CharmStage.DELIVERED) return@buildList
        val ready = stage == CharmStage.HANDOVER
        add(JobPart("item", bench.work, order.material, .873, fixed=true,
            pitch=OriginCharmsBench.MAT_PITCH, item=if(ready) order.finishedStack else null,
            glow=if(ready) OriginJobFocus.NEXT else null, target=if(ready) CHARM_ITEM else null))
    }
}
