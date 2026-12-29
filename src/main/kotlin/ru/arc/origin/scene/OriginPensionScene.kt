package ru.arc.origin.scene

import ru.arc.origin.Artisan
import ru.arc.origin.BankStage
import java.util.UUID
import kotlin.math.abs

/** Two short plays share the same window and cast. A visitor can interrupt either one. */
internal class OriginPensionScene(val scene: OriginSceneDefinition) {
    val stage = BankStage(scene)
    private var replyUntil = 0L

    fun owns(id: Int, uuid: UUID): Boolean = scene.actors[id]?.uuid == uuid

    fun audienceAt(y: Double): Boolean = abs(y - scene.anchor.y) <= requireNotNull(scene.audienceHeight)

    fun answering(now: Long) = now < replyUntil

    fun stopReply(): Boolean {
        if (replyUntil == 0L) return false
        replyUntil = 0L
        return true
    }

    fun reply(id: Int, now: Long, durationTicks: Long): String? {
        val text = scene.actors[id]?.clickReply ?: return null
        if (answering(now)) return null
        replyUntil = now + durationTicks * 50
        return text
    }

    /** Do not start the other play immediately or repeat the same one after a long empty spell. */
    fun pause(coordinator: OriginSceneCoordinator, previous: String, now: Long, cooldown: Long) {
        for (cycle in scene.cycles) {
            val next = now + cooldown + if (cycle.id == previous) scene.retryMillis else 0L
            coordinator.delay(ID, cycle.id, next)
        }
    }

    companion object {
        const val ID = "blokbank"

        fun validate(scene: OriginSceneDefinition) {
            val identities = Artisan.entries.filter { it.bankActor }.associate { it.id to it.uuid }
            require(scene.actors.mapValues { it.value.uuid } == identities) {
                "Blokbank roles must match the pinned cashier and visitor models"
            }
            require(scene.anchors.keys.containsAll(listOf("counter", "window", "aside", "queue"))) {
                "Blokbank gestures need the counter, window, aside and queue anchors"
            }
            val cashier = scene.actors.values.singleOrNull { it.clickReply == null }
            require(cashier != null && cashier.id == Artisan.NINA.id && scene.maxConcurrentCycles == 1 && scene.audienceHeight != null) {
                "Only the Blokbank cashier must leave clicks to the bank"
            }
            for (cycle in scene.cycles) {
                require(cycle.actorIds == scene.actors.keys && cycle.steps.none {
                    it is OriginSceneStep.Move && it.actorId == cashier.id ||
                        it is OriginSceneStep.MoveGroup && cashier.id in it.actorIds
                }) { "Blokbank must lease the full cast and leave the cashier at the window" }
            }
        }
    }
}
