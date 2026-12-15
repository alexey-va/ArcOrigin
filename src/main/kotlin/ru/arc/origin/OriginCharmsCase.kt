package ru.arc.origin

import org.bukkit.Material
import ru.arc.config.Config
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal const val CHARMS_WORLD = "rc_origin_spawn"
internal typealias CharmPoint = OriginWorkshopVec3

internal fun CharmPoint.offset(dx: Double = 0.0, dy: Double = 0.0, dz: Double = 0.0) =
    CharmPoint(x + dx, y + dy, z + dz)

internal fun CharmPoint.near(other: CharmPoint, distance: Double) = (this - other).let { it.dot(it) <= distance * distance }

internal class OriginCharmsLayout(source: Config) {
    private fun point(value: String): CharmPoint {
        val xyz = value.split(',').map { it.trim().toDouble() }
        require(xyz.size == 3 && xyz.all(Double::isFinite)) { "Invalid charm position: $value" }
        return CharmPoint(xyz[0], xyz[1], xyz[2])
    }

    private val min = point(source.string("hall.min"))
    private val max = point(source.string("hall.max"))
    val bottle = point(source.string("hall.bottle"))
    val floor = source.stringList("hall.floor").map(::point)
    val reach = source.real("hall.reach", 3.25).coerceIn(2.0, 4.5)
    val stepRadius = source.real("hall.step-radius", .88).coerceIn(.5, 1.1)
    val heatRadius = source.real("hall.heat-radius", 1.55).coerceIn(1.0, 2.0)
    val labelHeight = source.real("hall.label-height", .47).coerceIn(.40, .75)
    val frame = source.int("timing.frame-ticks", 2).coerceIn(1, 4)
    val cycle = source.int("timing.float-ticks", 54).coerceIn(36, 100)
    val melt = source.int("timing.melt-ticks", 42).coerceIn(20, 100)
    val flight = source.int("timing.flight-ticks", 16).coerceIn(10, 30)
    val result = source.int("timing.result-ticks", 23).coerceIn(12, 40)
    val clickGap = source.int("timing.click-gap-ticks", 4).coerceIn(2, 8)
    val text: Map<String, String> = source.map("text")

    init {
        require(min.y >= 70 && max.y < 74 && min.y < max.y && contains(bottle)) { "Check the charm hall and bottle" }
        require(floor.size == 4 && floor.all { contains(it) && it.y in 70.9..71.2 } &&
            floor.all { a -> floor.count { b -> a.near(b, 2 * stepRadius) } == 1 }) { "Expected four separate floor marks at Y71" }
    }

    fun contains(at: CharmPoint) = at.x in min.x..max.x && at.y in min.y..max.y && at.z in min.z..max.z
}

internal enum class CharmProblem { BOOKS, DOUBLES, TRACE, FROST }

/** Each set of four visits every incident, including across random reshuffles. */
internal class CharmDeck(private val random: Random = Random.Default) {
    private val bag = mutableListOf<CharmProblem>()
    private var last: CharmProblem? = null

    fun draw(): CharmProblem {
        if (bag.isEmpty()) {
            bag.addAll(CharmProblem.entries.shuffled(random))
            if (bag.last() == last) bag.add(0, bag.removeLast())
        }
        return bag.removeLast().also { last = it }
    }
}

/** Item centres are shared by both the packet transform and the click test. */
internal data class CharmPart(
    val key: String,
    val at: CharmPoint,
    val material: Material,
    val width: Double,
    val height: Double = width,
    val depth: Double = 0.0,
    val angle: Double = 0.0,
    val glow: Int? = null,
    val target: Int? = null,
) {
    fun hit(eye: CharmPoint, ray: CharmPoint, reach: Double): Double? {
        if (target == null) return null
        val r = width * .54 + .10
        return originWorkshopRayAabbHit(eye, ray, OriginWorkshopAabb(
            at.x - r, at.y - r, at.z - r, at.x + r, at.y + r, at.z + r,
        ), reach)
    }
}

internal fun OriginCharmsLayout.bottlePart() =
    CharmPart("bottle", bottle, Material.DRAGON_BREATH, .73, glow = 0xffcb71, target = 0)

internal fun charmBook(index: Int, anchor: CharmPoint, phase: Double): CharmPart {
    val wave = phase + 2.0 * PI * index / 3.0
    return CharmPart("book$index",
        anchor.offset(.15 * cos(wave), 1.56 + .48 * sin(wave), .13 * sin(wave * 2.0)),
        Material.ENCHANTED_BOOK, .78, angle = .18 * cos(wave), glow = 0xe7a6ff, target = index)
}

internal enum class CharmStage { BOOKS, DOUBLES, TRACE, EMBER, THAW, CATCH, FLIGHT, SEAL, SEALED }

/** One incident, from its first physical clue to one accepted seal. No timers award work. */
internal class OriginCharmsCase(
    private val layout: OriginCharmsLayout,
    problem: CharmProblem,
    private val spots: List<CharmPoint> = layout.floor.shuffled(),
) {
    val id: UUID = UUID.randomUUID()
    var stage = when (problem) {
        CharmProblem.BOOKS -> CharmStage.BOOKS
        CharmProblem.DOUBLES -> CharmStage.DOUBLES
        CharmProblem.TRACE -> CharmStage.TRACE
        CharmProblem.FROST -> CharmStage.EMBER
    }
        private set
    private var age = 0
    private var changedAt = 0
    private val remaining = mutableSetOf(0, 1, 2)
    private var mark = 0
    private var heat = 0
    private var released = spots.first()
    private var captured = released
    private val wave get() = 2.0 * PI * (age % layout.cycle) / layout.cycle
    val elapsed get() = age - changedAt
    val count get() = when (stage) {
        CharmStage.BOOKS, CharmStage.DOUBLES -> 3 - remaining.size
        CharmStage.TRACE -> mark
        CharmStage.THAW -> heat * 100 / layout.melt
        else -> 0
    }
    val progress get() = when (stage) {
        CharmStage.BOOKS -> count / 5f
        CharmStage.DOUBLES -> count / 4f
        CharmStage.TRACE -> mark / 6f
        CharmStage.EMBER -> 0f
        CharmStage.THAW -> .25f + count * .0035f
        CharmStage.CATCH -> .66f
        CharmStage.FLIGHT, CharmStage.SEAL -> .83f
        CharmStage.SEALED -> 1f
    }

    private fun change(next: CharmStage) {
        stage = next
        changedAt = age
    }

    /** False includes the protected original in a field of doubles. */
    fun tap(slot: Int): Boolean {
        when (stage) {
            CharmStage.BOOKS, CharmStage.DOUBLES -> {
                if (stage == CharmStage.DOUBLES && slot == 0 || !remaining.remove(slot)) return false
                if (remaining.isEmpty() || stage == CharmStage.DOUBLES && remaining.size == 1) {
                    released = spots[if (stage == CharmStage.DOUBLES) 0 else slot]
                    change(CharmStage.CATCH)
                }
            }
            CharmStage.EMBER -> if (slot == 0) change(CharmStage.THAW) else return false
            CharmStage.CATCH -> {
                if (slot != 0) return false
                captured = shard()
                change(CharmStage.FLIGHT)
            }
            CharmStage.SEAL -> if (slot == 0) change(CharmStage.SEALED) else return false
            else -> return false
        }
        return true
    }

    fun advance(feet: CharmPoint, sneaking: Boolean) {
        age += layout.frame
        when (stage) {
            CharmStage.TRACE -> if (feet.near(spots[mark], layout.stepRadius)) {
                if (++mark == spots.size) {
                    // Reveal ahead, not at the player's eye inside the final footprint.
                    released = spots.last() - (spots.last() - spots[mark - 2]) * .38
                    change(CharmStage.CATCH)
                }
            }
            CharmStage.THAW -> if (sneaking && feet.near(spots[1], layout.heatRadius)) {
                heat += layout.frame
                if (heat >= layout.melt) {
                    released = spots[1] - (spots[1] - spots[0]) * .28
                    change(CharmStage.CATCH)
                }
            }
            CharmStage.FLIGHT -> if (elapsed >= layout.flight) change(CharmStage.SEAL)
            else -> Unit
        }
    }

    /** Guide the player to a useful target even when it is outside their field of view. */
    fun focus(parts: List<CharmPart>, from: CharmPoint): CharmPoint? = when (stage) {
        CharmStage.TRACE -> spots[mark]
        CharmStage.THAW -> spots[1]
        else -> parts.filter { it.target != null && !(stage == CharmStage.DOUBLES && it.target == 0) }
            .minByOrNull { (it.at - from).let { d -> d.dot(d) } }?.at
    }

    fun parts(): List<CharmPart> = buildList {
        when (stage) {
            CharmStage.BOOKS -> remaining.forEach { add(charmBook(it, spots[it], wave)) }
            CharmStage.DOUBLES -> remaining.forEach { index ->
                val angle = wave + index * 2.0 * PI / 3.0
                val crystal = spots[index].offset(.22 * cos(angle), 1.25 + .10 * sin(angle), .22 * sin(angle))
                add(CharmPart("twin$index", crystal, Material.AMETHYST_SHARD, .71,
                    angle = .16 * sin(angle), glow = 0xc5afff, target = index))
                if (index == 0) add(CharmPart("star", crystal.offset(dy = .59),
                    Material.NETHER_STAR, .37, angle = angle, glow = 0xffdb83))
            }
            CharmStage.TRACE -> footprints(this)
            CharmStage.EMBER, CharmStage.THAW -> {
                val melt = heat.toDouble() / layout.melt
                val height = 1.14 - .94 * melt
                val ice = spots[1]
                add(CharmPart("ice", ice.offset(dy = height * .5), Material.ICE,
                    .94 - .36 * melt, height, .94 - .36 * melt, glow = 0x8edfef))
                if (stage == CharmStage.EMBER) {
                    add(CharmPart("ember", spots[0].offset(dy = 1.24 + .11 * sin(wave)),
                        Material.BLAZE_POWDER, .69, glow = 0xffac55, target = 0))
                } else {
                    add(CharmPart("fire", ice.offset(.43 * cos(wave), height + .18, .43 * sin(wave)),
                        Material.BLAZE_POWDER, .36, angle = wave))
                }
            }
            CharmStage.CATCH -> add(CharmPart("shard", shard(), Material.AMETHYST_SHARD, .79,
                angle = .30 * cos(wave), glow = 0xffcd6b, target = 0))
            CharmStage.FLIGHT -> {
                val t = elapsed.toDouble() / layout.flight
                val at = captured - (captured - layout.bottle) * (t * t * (3 - 2 * t))
                add(layout.bottlePart().copy(target = null, glow = null))
                add(CharmPart("shard", at.offset(dy = .58 * sin(t * PI)),
                    Material.AMETHYST_SHARD, .79 - .66 * t, angle = t * PI * 2))
            }
            CharmStage.SEAL -> add(layout.bottlePart())
            CharmStage.SEALED -> add(CharmPart("sealed", layout.bottle,
                Material.EXPERIENCE_BOTTLE, .73, glow = 0x93f1c8))
        }
    }

    private fun shard() = released.offset(.26 * cos(wave), 1.38 + .20 * sin(2 * wave), .26 * sin(wave))

    private fun footprints(parts: MutableList<CharmPart>) {
        val end = spots[mark]
        val start = if (mark == 0) layout.bottle else spots[mark - 1]
        val dx = end.x - start.x
        val dz = end.z - start.z
        val length = sqrt(dx * dx + dz * dz).coerceAtLeast(.1)
        // Alternating soles cross the 1/16-block carpet. Only the leading pair lights up.
        for (i in 0..5) {
            val behind = (5 - i) * minOf(length / 6, .35)
            val side = if (i % 2 == 0) .13 else -.13
            val at = end.offset((-dx * behind + dz * side) / length, .085, (-dz * behind - dx * side) / length)
            parts += CharmPart("step$mark.$i", at, if (i < 4) Material.CYAN_CONCRETE else Material.SEA_LANTERN,
                .17, .042, .30, atan2(dx, dz), glow = if (i < 4) null else 0x7affdc)
        }
    }
}
