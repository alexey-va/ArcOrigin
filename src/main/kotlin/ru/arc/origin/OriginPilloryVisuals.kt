package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.paper.display.PaperPacketDisplays

// Native display range is expressed in multiples of 64 blocks. Interaction keeps its own reach.
internal const val PILLORY_VIEW_RANGE = 48f / 64f

/** The frames are shared and stationary. Each throw owns only its transient packet displays. */
internal class OriginPilloryVisuals(
    private val renderer: PaperPacketDisplays,
    private val hitLine: (PilloryThrow, String?) -> String,
) : AutoCloseable {
    private class Flight(
        val kind: PilloryKind,
        val motion: OriginPilloryMotion,
        val impact: Location,
        val scene: OriginJobScene,
        var age: Int = 0,
    )

    private class Frame(val scene: OriginJobScene, val stains: OriginPilloryStains, val impact: PilloryImpact)
    private val frames = mutableMapOf<PilloryKind, Frame>()
    private val flights = mutableListOf<Flight>()
    private var piles: OriginJobScene? = null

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
        val frame = OriginJobScene(renderer, requireNotNull(feet.world), frameTicks = 0, displayRange = PILLORY_VIEW_RANGE)
        frame.render(originPilloryFrame(kind, feet))
        val marks = OriginPilloryStains(renderer, kind, feet.clone(), player)
        frames[kind] = Frame(frame, marks, PilloryImpact(renderer, feet, kind, hitLine))
        try {
            stains.forEach { marks.add(it) }
        } catch (failure: Exception) {
            hide(kind)
            throw failure
        }
    }

    fun hide(kind: PilloryKind) {
        frames.remove(kind)?.let {
            it.impact.close()
            it.stains.close()
            it.scene.close()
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
        val world = from.world ?: return
        if (kind !in frames || world != impact.world) return
        val motion = OriginPilloryMotion(item, from.jobPoint(), impact.jobPoint())
        val scene = OriginJobScene(renderer, world, frameTicks = 1, displayRange = PILLORY_VIEW_RANGE)
        scene.render(motion.frame(0))
        flights += Flight(kind, motion, impact.clone(), scene)
        world.playSound(from, Sound.ENTITY_SNOWBALL_THROW, .43f, if (item == PilloryThrow.TOMATO) 1.21f else .78f)
    }

    fun tick(onHit: (PilloryKind, List<PilloryThrow>) -> Unit = { _, _ -> }) {
        frames.values.forEach {
            it.impact.tick()
            it.stains.tick()
        }
        if (flights.isEmpty()) return
        flights.removeIf { flight ->
            val frame = flight.motion.frame(++flight.age)
            if (frame.isEmpty()) {
                flight.scene.close()
                return@removeIf true
            }
            flight.scene.render(frame)
            if (flight.age == flight.motion.hitTick) {
                frames[flight.kind]?.let { target ->
                    val stains = target.stains.add(flight.motion.item) ?: target.stains.snapshot()
                    onHit(flight.kind, stains)
                    target.impact.show(flight.motion.item)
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
        clearSupplies()
        PilloryKind.entries.forEach(::hide)
    }
}
