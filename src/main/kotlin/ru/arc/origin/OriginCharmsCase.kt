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
    val grinder = OriginGrindstone(table)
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

internal enum class CharmStage { BOOK, LAPIS, ENCHANTING, GRIND, HANDOVER, DELIVERED }
internal const val CHARM_LAPIS = 3
internal const val CHARM_ITEM = 4
internal const val CHARM_GRIND = 5

/** Only the player's handover completes an order. The clock moves props and applies the visual enchantment. */
internal class OriginCharmsCase(
    private val layout: OriginCharmsLayout,
    val order: CharmOrder,
    random: Random = Random.Default,
    val grinding: Boolean = false,
) {
    val id: UUID = UUID.randomUUID()
    val books = (CharmOrder.entries.filter { it != order }.shuffled(random).take(2) + order).shuffled(random)
    val requested = books.indexOf(order)
    var hits = 0
        private set
    private var cycleTick = 0
    private val phase get() = cycleTick / 2.0
    private var recoil = 0
    private var touched = false
    val green get() = stage == CharmStage.GRIND && hits < 2 && layout.grinder.green(phase)
    val canStrike get() = green && !touched
    var stage = if (grinding) CharmStage.GRIND else CharmStage.BOOK
        private set
    var elapsed = 0
        private set
    val animating get() = when (stage) {
        CharmStage.LAPIS -> elapsed < 8
        CharmStage.ENCHANTING, CharmStage.GRIND -> true
        CharmStage.DELIVERED -> !grinding && elapsed < 12
        else -> false
    }
    val progress get() = when (stage) {
        CharmStage.GRIND -> hits * .33f
        CharmStage.BOOK -> 0f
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
            CharmStage.GRIND -> {
                if (target != CHARM_GRIND || !canStrike) return false
                touched = true
                hits++
                recoil = 10
            }
            CharmStage.HANDOVER -> if (target == CHARM_ITEM) change(CharmStage.DELIVERED) else return false
            else -> return false
        }
        return true
    }

    fun advance() {
        elapsed += layout.frame
        if (stage == CharmStage.GRIND) {
            recoil = (recoil - layout.frame).coerceAtLeast(0)
            if (hits < 2) {
                cycleTick = (cycleTick + layout.frame) % (2 * OriginGrindstone.CYCLE)
                // Never count two clicks on one pass, even if they clear the normal click delay.
                if (!green) touched = false
            } else if (recoil == 0) change(CharmStage.HANDOVER)
        }
        if (stage == CharmStage.ENCHANTING && elapsed >= layout.transfer) change(CharmStage.HANDOVER)
    }

    fun facesReader(eye: JobPoint) = if (grinding) layout.grinder.facesReader(eye) else bench.facesReader(eye)
    // Use the exposed hub as the working distance for both controls, never the back of the stone.
    fun atGrinder(eye: JobPoint) = facesReader(eye) && eye.near(focus(), layout.reach)

    fun focus() = when (stage) {
        CharmStage.BOOK -> bench.bays[1]
        CharmStage.LAPIS -> bench.lapis
        CharmStage.GRIND -> layout.grinder.wheel
        else -> if (grinding) layout.grinder.work else bench.work
    }

    /** The distance reference is the centre of the rack, but the glint belongs to the actual answer. */
    fun glint(aimed: Int?, eye: JobPoint): JobPoint? = when (stage) {
        CharmStage.BOOK -> bench.bays[requested].offset(dy = -.12, dz = .15).takeUnless { aimed == requested }
        CharmStage.LAPIS -> bench.lapis.offset(dy = .10).takeUnless { aimed == CHARM_LAPIS }
        CharmStage.GRIND -> layout.grinder.wheel.takeIf { canStrike && atGrinder(eye) }
        CharmStage.HANDOVER -> focus().offset(dz = .08).takeUnless { aimed == CHARM_ITEM }
        CharmStage.ENCHANTING, CharmStage.DELIVERED -> null
    }

    fun parts(): List<JobPart> = buildList {
        if (grinding) {
            addAll(if (stage == CharmStage.DELIVERED) layout.grinder.idle else layout.grinder.parts(phase, hits, recoil, order, canStrike))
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
            CharmStage.BOOK, CharmStage.GRIND -> .0
            CharmStage.LAPIS -> (elapsed / 8.0).coerceAtMost(1.0)
            CharmStage.ENCHANTING -> (reading + elapsed / 8.0).coerceAtMost(1.0)
            CharmStage.HANDOVER -> 1.0
            CharmStage.DELIVERED -> 1.0 - (elapsed / 10.0).coerceAtMost(1.0)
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
