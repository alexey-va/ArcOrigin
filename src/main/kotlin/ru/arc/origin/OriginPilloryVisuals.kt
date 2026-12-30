package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.npc.npcRouteYaw
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience

// Native display range is expressed in multiples of 64 blocks. Interaction keeps its own reach.
internal const val PILLORY_VIEW_RANGE = 48f / 64f
// Only the common gate sets the logical range. Allow for moving parts and high notices.
internal const val PLAZA_PART_RANGE = PILLORY_VIEW_RANGE + 8f / 64f
internal const val PLAZA_DISTANCE = PILLORY_VIEW_RANGE * 64.0
internal const val FLIGHT_SOURCE = "pillory-flights"

// Keep the actual shot even when the matching stain layer is already full.
internal class PilloryHit(val thrower: Player, val item: PilloryThrow, val stains: List<PilloryThrow>, val sourceYaw: Float)

// Keep every pose inside throwing range. Static props need no interpolation change on approach.
internal fun PaperPacketDisplays.plazaGroup(
    center: Location, radius: Double, animated: Boolean = true, predicate: (Player) -> Boolean = { true },
) =
    createDetailGroup(PaperVisualAudience(if (animated) 16.0 else PLAZA_DISTANCE, PLAZA_DISTANCE, PLAZA_DISTANCE), center, radius,
        predicate = predicate)

/** One sightline for the entire fixture, including its captions and temporary attachments. */
internal class PilloryDisplayFixture(
    renderer: PaperPacketDisplays, center: Location, radius: Double, frameTicks: Int,
    blockBase: JobPoint? = null, predicate: (Player) -> Boolean = { true },
) : AutoCloseable {
    val audience = renderer.plazaGroup(center, radius, animated = frameTicks > 0, predicate = predicate)
    // The client samples world light at the display base. Keep it above the floor, independent of the audience centre.
    val bounds = blockBase?.let { JobBlockBounds(it, radius) }
    val scene = OriginJobScene(renderer, requireNotNull(center.world), frameTicks, displayRange = PLAZA_PART_RANGE,
        blockBounds = bounds) { audience }

    override fun close() {
        scene.close()
        audience.close()
    }
}

/** Each fixture reuses a single scene. Each throw owns only its transient packet displays. */
internal class OriginPilloryVisuals(
    private val renderer: PaperPacketDisplays,
    private val flightRenderer: PaperPacketDisplays,
    private val retortLine: (Boolean, String?) -> String,
    private val monologue: List<List<String>> = emptyList(),
    private val hitLine: (PilloryThrow, String?) -> String,
) : AutoCloseable {
    private class Flight(
        val kind: PilloryKind?,
        val motion: OriginPilloryMotion,
        val impact: Location,
        val scene: OriginJobScene,
        val onContact: (() -> Unit)?,
        val relicTarget: PilloryRelicScene?,
        val thrower: Player?,
        var age: Int = 0,
        var led: Boolean = false,
    )

    private class Frame(val fixture: PilloryDisplayFixture, val stains: OriginPilloryStains, val impact: PilloryImpact)
    private val frames = mutableMapOf<PilloryKind, Frame>()
    private val flights = mutableListOf<Flight>()
    private var launches = 0L
    private var contacts = 0L

    fun flightStatus(): String {
        val airborne = flights.count { it.age < it.motion.hitTick }
        return "airborne=$airborne bursts=${flights.size - airborne} " +
            "launched=$launches landed=$contacts stepTicks=1 " +
            "plazaFixtures=${frames.size + piles.size + listOfNotNull(relic, standing?.takeUnless { it.muted }).size}"
    }

    private val piles = mutableMapOf<PilloryThrow, List<PilloryDisplayFixture>>()
    var relic: PilloryRelicScene? = null
        private set
    private var standing: PilloryRelicScene? = null
    val stocksSkeletonVisible get() = standing?.muted == false

    fun relic(feet: Location, name: String, winter: Boolean = false) {
        check(relic == null)
        val fixture = PilloryDisplayFixture(renderer, feet.clone().add(.0, 1.0, .0), 2.0, 1, blockBase = feet.jobPoint())
        val impact = PilloryImpact(renderer, feet, null, retortLine, fixture.audience, hitLine = hitLine)
        val prop = PilloryRelicScene(renderer, feet.clone(), impact, monologue, fixture, winter)
        relic = prop
        prop.open(name)
        prop.muted = frames.isNotEmpty()
    }

    fun stocksSkeleton(feet: Location, winter: Boolean, reply: (String?) -> String) {
        check(standing == null)
        val fixture = PilloryDisplayFixture(renderer, feet.clone().add(.0, 1.4, .0), 2.0, 1, blockBase = feet.jobPoint())
        val impact = PilloryImpact(renderer, feet, null, { _, previous -> reply(previous) }, fixture.audience,
            upright = true, hitLine = hitLine)
        val prop = PilloryRelicScene(renderer, feet.clone(), impact, emptyList(), fixture, winter, upright = true)
        standing = prop
        prop.muted = frames.isNotEmpty()
    }

    fun supplies(tomatoes: Location, manure: Location) {
        // The piles can be on opposite sides of a wall. Do not test a point between them.
        for (item in PilloryThrow.entries) {
            val at = if (item == PilloryThrow.TOMATO) tomatoes else manure
            piles.getOrPut(item) {
                val floor = at.clone()
                val center = floor.clone().add(.0, .39, .0)
                val parts = originPilloryPile(item, floor)
                // Glow is display metadata. Send exactly one of two static versions per viewer.
                val pair = mutableListOf<PilloryDisplayFixture>()
                try {
                    for (outlined in listOf(true, false)) {
                        val fixture = PilloryDisplayFixture(renderer, center, 1.0, 0) { viewer ->
                            val here = viewer.location
                            here.world == floor.world && (here.distanceSquared(floor) < 5.0 * 5.0) == outlined
                        }
                        pair.add(fixture)
                        fixture.scene.show(if (outlined) parts else parts.map { it.copy(glow = null, worldLight = true) })
                    }
                    pair
                } catch (failure: Exception) {
                    pair.forEach(PilloryDisplayFixture::close)
                    throw failure
                }
            }
        }
    }

    fun clearSupplies() {
        piles.values.forEach { it.forEach(PilloryDisplayFixture::close) }
        piles.clear()
    }

    fun show(kind: PilloryKind, feet: Location, player: Player, stains: List<PilloryThrow> = emptyList()): PacketDisplayAudienceGroup {
        hide(kind, restoreProps = false)
        val moving = kind == PilloryKind.DUNK || kind == PilloryKind.SPIN
        val height = (kind.impactAnchor(feet).y - feet.y + kind.noticeLift) / 2
        val fixture = PilloryDisplayFixture(renderer, feet.clone().add(.0, height, .0), height + 1.0, if (moving) 1 else 0)
        val marks = OriginPilloryStains(renderer, kind, feet.clone(), player, fixture.audience)
        frames[kind] = Frame(fixture, marks, PilloryImpact(renderer, feet, kind, retortLine, fixture.audience, hitLine = hitLine))
        try {
            standing?.let { prop ->
                prop.muted = true
                discardFlights { it.relicTarget === prop }
            }
            fixture.scene.show(originPilloryFrame(kind, feet))
            stains.forEach { marks.add(it) }
            relic?.muted = true
            return fixture.audience
        } catch (failure: Exception) {
            hide(kind)
            throw failure
        }
    }

    fun animate(kind: PilloryKind, feet: Location, tick: Int) {
        val frame = frames[kind] ?: return
        frame.fixture.scene.render(originPilloryFrame(kind, feet, tick))
        // Lead the moving rider once, including throws already airborne when a cycle starts.
        for (flight in flights) {
            if (flight.kind != kind || flight.onContact != null || flight.led || flight.age >= flight.motion.hitTick) continue
            val contact = tick - 1 + flight.motion.hitTick - flight.age
            val travel = kind.chairPosition(feet, contact).subtract(kind.chairPosition(feet, tick - 1))
            flight.impact.add(travel)
            flight.led = true
        }
        if (kind == PilloryKind.DUNK && tick == PilloryDunk.SPLASH) frame.impact.splash()
    }

    fun hide(kind: PilloryKind, restoreProps: Boolean = true) {
        frames.remove(kind)?.let {
            it.impact.close()
            it.stains.close()
            it.fixture.close()
        }
        // A transfer or shutdown also removes the last fixture. Do not mount a hundred
        // temporary displays between the old and new seats or while the world is closing.
        if (restoreProps && frames.isEmpty()) {
            relic?.muted = false
            standing?.muted = false
        }
        discardFlights { it.kind == kind }
    }

    private fun discardFlights(matches: (Flight) -> Boolean) {
        flights.removeIf { flight ->
            if (!matches(flight)) false else {
                flight.scene.close()
                true
            }
        }
    }

    fun clearFlights() {
        flights.forEach { it.scene.close() }
        flights.clear()
    }

    fun throwAt(kind: PilloryKind, item: PilloryThrow, from: Location, impact: Location, thrower: Player) {
        launch(kind, item, from, impact, null, thrower = thrower)
    }

    fun canRetort(kind: PilloryKind) = frames[kind]?.impact?.canRetort == true
    fun retort(kind: PilloryKind, at: Location) = frames[kind]?.impact?.retort(at) == true

    fun throwAtRelic(item: PilloryThrow, from: Location, impact: Location, inStocks: Boolean = false) {
        val target = (if (inStocks) standing?.takeUnless { it.muted } else relic) ?: return
        launch(null, item, from, impact, null, target)
    }

    fun miss(item: PilloryThrow, from: Location, impact: Location) {
        launch(null, item, from, impact, null)
    }

    fun throwAtPlayer(item: PilloryThrow, from: Location, impact: Location, onHit: () -> Unit) {
        launch(null, item, from, impact, onHit)
    }

    fun boardPending() = flights.any { it.kind == PilloryKind.DUNK && it.onContact != null && it.age < it.motion.hitTick }

    fun throwAtBoard(from: Location, impact: Location, onHit: () -> Unit) {
        launch(PilloryKind.DUNK, PilloryThrow.TOMATO, from, impact, onHit)
    }

    private fun launch(
        kind: PilloryKind?, item: PilloryThrow, from: Location, impact: Location,
        onContact: (() -> Unit)?, relicTarget: PilloryRelicScene? = null, thrower: Player? = null,
    ) {
        val world = from.world ?: return
        if (world != impact.world || kind != null && kind !in frames) return
        val motion = OriginPilloryMotion(item, from.jobPoint(), impact.jobPoint())
        val scene = OriginJobScene(flightRenderer, world, frameTicks = 1, displayRange = PILLORY_VIEW_RANGE)
        scene.render(motion.frame(0))
        flights += Flight(kind, motion, impact.clone(), scene, onContact, relicTarget, thrower)
        launches++
        world.playSound(from, Sound.ENTITY_SNOWBALL_THROW, .43f, if (item == PilloryThrow.TOMATO) 1.21f else .78f)
    }

    fun tick(onHit: (PilloryKind, PilloryHit) -> Unit = { _, _ -> }) {
        relic?.tick()
        standing?.tick()
        frames.values.forEach {
            it.impact.tick()
            it.stains.tick()
        }
        if (flights.isEmpty()) return
        flights.removeIf { flight ->
            val frame = flight.motion.frame(++flight.age, flight.impact.jobPoint())
            if (frame.isEmpty()) {
                flight.scene.close()
                return@removeIf true
            }
            flight.scene.render(frame)
            if (flight.age == flight.motion.hitTick) {
                contacts++
                val kind = flight.kind
                when {
                    flight.onContact != null -> flight.onContact.invoke()
                    kind == null -> flight.relicTarget?.hit(flight.motion.item, flight.impact)
                    else -> frames[kind]?.let { target ->
                        val stains = target.stains.add(flight.motion.item) ?: target.stains.snapshot()
                        val at = flight.impact
                        val from = flight.motion.from
                        val yaw = npcRouteYaw(at.x, at.z, from.x, from.z)
                        onHit(kind, PilloryHit(checkNotNull(flight.thrower), flight.motion.item, stains, yaw))
                        target.impact.show(flight.motion.item, flight.impact)
                    }
                }
                val at = flight.impact
                val world = requireNotNull(at.world)
                if (flight.motion.item == PilloryThrow.TOMATO) {
                    world.playSound(at, Sound.ENTITY_SLIME_SQUISH_SMALL, .82f, 1.28f)
                    world.playSound(at, Sound.BLOCK_SWEET_BERRY_BUSH_PICK_BERRIES, .6f, .9f)
                } else {
                    world.playSound(at, Sound.BLOCK_MUD_PLACE, 1f, .69f)
                    world.playSound(at, Sound.BLOCK_COMPOSTER_FILL, .75f, .76f)
                }
            }
            false
        }
    }

    private fun OriginJobScene.render(parts: List<JobPart>) {
        try {
            show(parts)
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    override fun close() {
        clearFlights()
        relic?.close()
        relic = null
        standing?.close()
        standing = null
        clearSupplies()
        PilloryKind.entries.forEach(::hide)
    }
}
