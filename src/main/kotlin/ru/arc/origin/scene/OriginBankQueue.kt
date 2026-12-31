package ru.arc.origin.scene

import ru.arc.npc.NpcRouteCell
import ru.arc.origin.Artisan
import ru.arc.origin.BankBubbleLayout
import ru.arc.origin.BankCue
import ru.arc.origin.BankSpeechLine
import ru.arc.origin.BankStage
import ru.arc.origin.BankVisitor
import ru.arc.origin.JobPoint
import ru.arc.origin.OriginBankWallGuest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor

/** Reuse the authored counter exchange, including its equipment, gestures and return routes. */
internal data class BankOpening(val script: OriginSceneCycle, val standing: Map<Int, JobPoint>)

internal fun OriginSceneCycle.atWindow(stage: BankStage): BankOpening {
    val lead = requireNotNull(BankVisitor.byCycle(id))
    val window = steps.indexOfFirst { it is OriginSceneStep.Move && it.actorId == lead.actorId && it.anchor == "window" }
    require(window >= 0) { "Blokbank $id needs a visit to the window" }
    val line = (window + 1 until steps.size).firstOrNull { steps[it] is OriginSceneStep.Speech }
    require(line != null && steps[line].actorId == lead.actorId) { "Blokbank $id needs a complaint at the window" }
    val standing = steps.take(line).filterIsInstance<OriginSceneStep.Move>().associate { it.actorId to it.anchor }
        .mapValues { (_, anchor) ->
            when (anchor) {
                "window" -> stage.window
                "aside" -> stage.aside
                "queue" -> stage.queue
                else -> throw IllegalArgumentException("Blokbank $id has an unfinished approach to $anchor")
            }
        }
    // The last look of each standing actor and the cashier is the one visible at the window.
    val looks = (0 until line).filter { steps[it] is OriginSceneStep.LookAtActor }
        .associateBy { steps[it].actorId }.filterKeys { it == Artisan.NINA.id || it in standing }.values
    val order = buildList {
        for (i in 0 until line) {
            if (steps[i] is OriginSceneStep.Equip || i in looks || i == line - 1 && steps[i] is OriginSceneStep.Sound) add(i)
        }
        add(line)
        // Zina can shout as she raises the book. Keep both impacts in sync with their sounds.
        if (lead == BankVisitor.PASSBOOK) {
            for (i in window + 1 until line) if (steps[i] is OriginSceneStep.Wait || steps[i] is OriginSceneStep.Swing) add(i)
        }
        addAll(line + 1 until steps.size)
    }
    return BankOpening(copy(steps = order.map(steps::get), stepIds = order.map(stepIds::get)), standing)
}

/** Only the two customers speaking in the current scene need a Citizens navigator. */
internal class OriginBankQueue(val scene: OriginSceneDefinition) {
    val stage = BankStage(scene)
    val wallGuest = wallGuest(scene)
    private val scripts = scene.cycles.associateBy { it.id }
    private val openings = if (stage.seats == null) emptyMap() else scripts.mapValues { it.value.atWindow(stage) }
    private var occupied = false
    private val idle = scripts.keys.associateWith { BankCue(it, "idle", 0, stage) }
    private var front = BankVisitor.PASSBOOK
    private var served = false
    private var speaker: Int? = null
    private var replyUntil = 0L
    private val lines = mutableMapOf<Int, BankSpeechLine>()

    // The scene can start a line between two cast scans. A late-mounted body reads only the remaining time.
    fun say(id: Int, owner: UUID, text: String, ticks: Int, now: Int): Boolean {
        if (id !in scene.actors) return false
        lines[id] = BankSpeechLine(owner, text, ticks, now, scene.bankBubble ?: BankBubbleLayout())
        return true
    }

    fun line(id: Int) = lines[id]

    fun clearLine(id: Int, owner: UUID) {
        if (lines[id]?.owner == owner) lines.remove(id)
    }

    // A previous two-play installation is still usable until the new hall file is activated.
    private val waiting get() = front.next.takeIf { it.cycle in scripts } ?: BankVisitor.PASSBOOK
    val due get() = (if (served) waiting else front).cycle
    val nextScript get() = scripts.getValue(due)

    fun observe(present: Boolean): BankOpening? {
        val arrived = present && !occupied
        occupied = present
        return if (arrived) openings[due] else null
    }

    fun home(id: Int): OriginScenePoint? {
        val places = stage.seats?.places ?: return null
        return when (id) {
            front.actorId -> places.getValue(front).exit
            waiting.actorId -> places.getValue(waiting).exit
            else -> null
        }
    }

    fun begin(cycle: String) {
        // A slow tick clock must not carry a previous click reply into the next guest's slot.
        lines.clear()
        stage.seats?.reset()
        front = requireNotNull(BankVisitor.byCycle(cycle))
        served = false
    }

    fun onStep(cycle: OriginSceneCycle, index: Int, now: Int) {
        if (cycle.wallReactionStep == cycle.stepIds[index]) wallGuest?.react(now)
    }

    fun visitor(id: Int, now: Long): BankVisitor? = when (id) {
        front.actorId -> front.takeIf { !served || speaker == id && answering(now) }
        waiting.actorId -> waiting
        else -> null
    }

    // Retain the witness's prop on the way home and during the break, without a new animation clock.
    fun waitingCue(id: Int, now: Long) = visitor(id, now)?.let { idle.getValue(it.cycle) }

    fun owns(id: Int, uuid: UUID): Boolean = scene.actors[id]?.uuid == uuid

    fun audienceAt(y: Double): Boolean = abs(y - scene.anchor.y) <= requireNotNull(scene.audienceHeight)

    fun inHall(x: Double, y: Double, z: Double): Boolean {
        if (!audienceAt(y)) return false
        // The floor is gated above. Flying vertically must not shrink its footprint.
        val dx = x - scene.anchor.x
        val dz = z - scene.anchor.z
        if (dx * dx + dz * dz <= scene.audienceRange * scene.audienceRange) return true
        // The north benches and the stair landing extend past the sound radius of the cashier.
        return stage.seats != null && NpcRouteCell(floor(x).toInt(), floor(z).toInt()) in scene.routeProfiles.getValue("queue").bounds
    }

    fun answering(now: Long) = now < replyUntil

    fun stopReply(): Boolean {
        if (replyUntil == 0L) return false
        speaker = null
        replyUntil = 0L
        return true
    }

    fun reply(id: Int, now: Long, durationTicks: Long): String? {
        if (answering(now)) return null
        val visitor = visitor(id, now) ?: return null
        val text = scripts.getValue(visitor.cycle).visitorReply ?: scene.actors[id]?.clickReply ?: return null
        speaker = id
        replyUntil = now + durationTicks * 50
        return text
    }

    /** Release runs after the return walk, including interruptions. Time away never skips a turn. */
    fun pause(coordinator: OriginSceneCoordinator, now: Long, cooldown: Long) {
        stage.seats?.reset()
        served = true
        coordinator.delay(ID, due, now + cooldown)
    }

    companion object {
        const val ID = "blokbank"

        private fun wallGuest(scene: OriginSceneDefinition): OriginBankWallGuest? {
            val feet = scene.anchors["wall-guest"]
            val wall = scene.anchors["wall-contact"]
            if (feet == null && wall == null) return null // Previous hall files have no spectator.
            require(feet != null && wall != null) { "Blokbank needs both wall-guest and wall-contact" }
            fun OriginScenePoint.point() = JobPoint(x, y, z)
            return OriginBankWallGuest(feet.point(), wall.point(), scene.anchors.getValue("counter").point(),
                requireNotNull(scene.wallRhythm))
        }

        fun validate(scene: OriginSceneDefinition) {
            val identities = Artisan.entries.filter { it.bankActor }.associate { it.id to it.uuid }
            require(scene.actors.mapValues { it.value.uuid } == identities) {
                "Blokbank roles must match the pinned cashier and visitor models"
            }
            require(scene.anchors.keys.containsAll(listOf("counter", "window", "aside", "queue"))) {
                "Blokbank gestures need the counter, window, aside and queue anchors"
            }
            // Validate both marks before a reload can replace the last usable stage.
            val spectator = wallGuest(scene)
            val stage = BankStage(scene)
            val cashier = scene.actors.values.singleOrNull { it.clickReply == null }
            require(cashier != null && cashier.id == Artisan.NINA.id && scene.maxConcurrentCycles == 1 && scene.audienceHeight != null) {
                "Only the Blokbank cashier must leave clicks to the bank"
            }
            val plays = scene.cycles.map { it.id }
            val legacy = plays == listOf("passbook", "ticket")
            require(legacy || plays == BankVisitor.entries.map { it.cycle }) {
                "Blokbank needs the full queue in witness order"
            }
            for (cycle in scene.cycles) {
                cycle.wallReactionStep?.let { step ->
                    require(spectator != null && step in cycle.stepIds) {
                        "Blokbank ${cycle.id} needs a wall guest and a known reaction step ($step)"
                    }
                }
                val visitor = requireNotNull(BankVisitor.byCycle(cycle.id))
                if (stage.seats != null) {
                    cycle.atWindow(stage) // Reject an unusable entrance before replacing the current generation.
                    val moves = cycle.steps.filterIsInstance<OriginSceneStep.Move>()
                    for (customer in listOf(visitor, visitor.next)) {
                        val last = moves.lastOrNull { it.actorId == customer.actorId }
                        require(last?.anchor == "seat-" + customer.cycle) {
                            "Blokbank guest $customer must return to their own bench"
                        }
                    }
                }
                require(visitor == BankVisitor.PASSBOOK || visitor == BankVisitor.TICKET || !cycle.visitorReply.isNullOrBlank()) {
                    "Blokbank guest ${cycle.id} has no click reply"
                }
                require(cycle.actorIds == scene.actors.keys && cycle.steps.none {
                    it is OriginSceneStep.Move && it.actorId == cashier.id ||
                        it is OriginSceneStep.MoveGroup && cashier.id in it.actorIds
                }) { "Blokbank must lease the full cast and leave the cashier at the window" }
            }
        }
    }
}
