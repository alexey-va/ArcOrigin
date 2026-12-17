package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.paper.display.PaperPacketDisplays

// Native display range is expressed in multiples of 64 blocks. Interaction keeps its own reach.
internal const val PILLORY_VIEW_RANGE = 48f / 64f
internal const val FLIGHT_SOURCE = "pillory-flights"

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
        var age: Int = 0,
        var led: Boolean = false,
    )

    private class Frame(val scene: OriginJobScene, val stains: OriginPilloryStains, val impact: PilloryImpact)
    private val frames = mutableMapOf<PilloryKind, Frame>()
    private val flights = mutableListOf<Flight>()
    private var launches = 0L
    private var contacts = 0L

    fun flightStatus(): String =
        "airborne=${flights.count { it.age < it.motion.hitTick }} bursts=${flights.count { it.age >= it.motion.hitTick }} " +
            "launched=$launches landed=$contacts stepTicks=1"

    private var piles: OriginJobScene? = null
    var relic: PilloryRelicScene? = null
        private set

    fun relic(feet: Location, name: String) {
        check(relic == null)
        val impact = PilloryImpact(renderer, feet, null, retortLine, hitLine)
        val prop = PilloryRelicScene(renderer, feet.clone(), impact, monologue)
        relic = prop
        prop.open(name)
        prop.muted = frames.isNotEmpty()
    }

    fun supplies(tomatoes: Location, manure: Location) {
        val scene = piles ?: OriginJobScene(renderer, requireNotNull(tomatoes.world), frameTicks = 0, displayRange = PILLORY_VIEW_RANGE)
        scene.render(originPilloryPile(PilloryThrow.TOMATO, tomatoes) + originPilloryPile(PilloryThrow.MANURE, manure))
        piles = scene
    }

    fun clearSupplies() {
        piles?.close()
        piles = null
    }

    fun show(kind: PilloryKind, feet: Location, player: Player, stains: List<PilloryThrow> = emptyList()) {
        hide(kind)
        val moving = kind == PilloryKind.DUNK || kind == PilloryKind.SPIN
        val frame = OriginJobScene(renderer, requireNotNull(feet.world), frameTicks = if (moving) 1 else 0,
            displayRange = PILLORY_VIEW_RANGE)
        frame.render(originPilloryFrame(kind, feet))
        val marks = OriginPilloryStains(renderer, kind, feet.clone(), player)
        frames[kind] = Frame(frame, marks, PilloryImpact(renderer, feet, kind, retortLine, hitLine))
        try {
            stains.forEach { marks.add(it) }
            relic?.muted = true
        } catch (failure: Exception) {
            hide(kind)
            throw failure
        }
    }

    fun animate(kind: PilloryKind, feet: Location, tick: Int) {
        val frame = frames[kind] ?: return
        frame.scene.render(originPilloryFrame(kind, feet, tick))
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

    fun hide(kind: PilloryKind) {
        frames.remove(kind)?.let {
            it.impact.close()
            it.stains.close()
            it.scene.close()
            if (frames.isEmpty()) relic?.muted = false
        }
        flights.removeIf { flight ->
            if (flight.kind != kind) false else {
                flight.scene.close()
                true
            }
        }
    }

    fun clearFlights() {
        flights.forEach { it.scene.close() }
        flights.clear()
    }

    fun throwAt(kind: PilloryKind, item: PilloryThrow, from: Location, impact: Location) {
        launch(kind, item, from, impact, null)
    }

    fun throwAtRelic(item: PilloryThrow, from: Location, impact: Location) {
        val target = relic ?: return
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
        onContact: (() -> Unit)?, relicTarget: PilloryRelicScene? = null,
    ) {
        val world = from.world ?: return
        if (world != impact.world || kind != null && kind !in frames) return
        val motion = OriginPilloryMotion(item, from.jobPoint(), impact.jobPoint())
        val scene = OriginJobScene(flightRenderer, world, frameTicks = 1, displayRange = PILLORY_VIEW_RANGE)
        scene.render(motion.frame(0))
        flights += Flight(kind, motion, impact.clone(), scene, onContact, relicTarget)
        launches++
        world.playSound(from, Sound.ENTITY_SNOWBALL_THROW, .43f, if (item == PilloryThrow.TOMATO) 1.21f else .78f)
    }

    fun tick(onHit: (PilloryKind, List<PilloryThrow>) -> Unit = { _, _ -> }) {
        relic?.tick()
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
                        onHit(kind, stains)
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
        clearSupplies()
        PilloryKind.entries.forEach(::hide)
    }
}
