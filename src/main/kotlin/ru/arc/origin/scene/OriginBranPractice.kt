package ru.arc.origin.scene

import net.citizensnpcs.api.npc.NPC
import org.bukkit.Particle
import org.bukkit.Sound
import ru.arc.origin.Artisan
import ru.arc.origin.JobPoint
import ru.arc.origin.OriginArtisan
import ru.arc.origin.OriginBranSequence
import ru.arc.origin.OriginTrainingDummyModule
import ru.arc.origin.artisanAudience
import ru.arc.origin.inWorld
import ru.arc.origin.jobPoint
import ru.arc.origin.offset
import kotlin.math.hypot

/** The ordered WAIT/SWING steps are both the native fallback and the jointed performance's score. */
internal class OriginBranPractice(dummy: JobPoint, steps: List<OriginSceneStep>) {
    data class Hit(val at: JobPoint, val step: OriginSceneStep.Swing, val number: Int)
    val hits = linkedMapOf<Int, Hit>()
    val duration: Int

    init {
        var tick = 0
        var previousContact = 0
        for (step in steps) {
            when (step) {
                is OriginSceneStep.Wait -> tick += step.ticks.toInt()
                is OriginSceneStep.Swing -> {
                    require(step.actorId == Artisan.BRAN.id && step.feedbackAnchor == "dummy" &&
                        step.damageTargetNpcId == null && step.sound == "ENTITY_ARMOR_STAND_HIT" && step.particle == "CRIT")
                    val offset = step.contactOffset
                    require(hypot(offset.x, offset.z) in 0.10..0.25 && offset.y in -0.25..0.30)
                    val point = dummy.offset(offset.x, offset.y, offset.z)
                    tick += step.contactTicks.toInt()
                    repeat(step.repetitions) { n ->
                        if (n > 0) tick += step.periodTicks.toInt()
                        require(tick % OriginArtisan.FRAME == 0 && tick - previousContact >= 12) {
                            "Bran needs distinct preparation and recovery frames for each strike"
                        }
                        hits[tick] = Hit(point, step, n + 1)
                        previousContact = tick
                    }
                }
                else -> throw IllegalArgumentException("Only WAIT and SWING can be played as blade practice")
            }
        }
        require(hits.isNotEmpty() && tick - previousContact >= 12 && tick % OriginArtisan.FRAME == 0)
        duration = tick
    }
}

internal fun validateBranPractice(scene: OriginSceneDefinition, cycle: OriginSceneCycle, index: Int, end: Int) {
    val stand = scene.anchors.getValue("dummy-stage")
    val dummy = scene.anchors.getValue("dummy")
    require(hypot(stand.x - dummy.x, stand.z - dummy.z) in 1.0..1.35 && dummy.y - stand.y in .95..1.25)
    require(cycle.steps.getOrNull(index - 1) == OriginSceneStep.Equip(Artisan.BRAN.id, "IRON_SWORD"))
    OriginBranPractice(JobPoint(dummy.x, dummy.y, dummy.z), cycle.steps.subList(index + 1, end + 1))
}

internal fun OriginArtisanStep.playBranPractice(
    actor: NPC, scene: OriginSceneDefinition, cycle: OriginSceneCycle, resources: OriginSceneResources,
    execution: OriginSceneExecution, index: Int, available: () -> Boolean,
) {
    val world = actor.entity.world
    val feet = actor.entity.location.jobPoint()
    val dummy = scene.anchors.getValue(bench).inWorld(world).jobPoint()
    if (hypot(feet.x - dummy.x, feet.z - dummy.z) !in .96..1.52 || dummy.y - feet.y !in .95..1.25 ||
        !available() || !world.artisanAudience(feet, range)) {
        execution.finish("practice-unavailable")
        return
    }
    val model = resources.borrow(actor, role)
    if (model == null) {
        execution.advance(index + 1)
        return
    }
    val end = cycle.stepIds.indexOf(through)
    val drill = OriginBranPractice(dummy, cycle.steps.subList(index + 1, end + 1))
    val sequence = OriginBranSequence(feet, dummy, drill.hits.mapValues { it.value.at }, drill.duration)
    fun render(tick: Int) {
        // Wait for the client's interpolation before reacting, and re-check the priority of real players.
        val hit = drill.hits[tick - OriginArtisan.FRAME]
        val checkStation = hit != null || tick in drill.hits || tick % 10 == 0
        if (checkStation && (!available() || !world.artisanAudience(feet, range))) {
            execution.finish("practice-preempted")
            return
        }
        if (!model.show(sequence.frame(tick))) {
            execution.interrupt("artisan-moved", OriginSceneRecoveryPolicy.KEEP_CURRENT_POSITION)
            return
        }
        if (hit != null) {
            val at = hit.at.inWorld(world)
            if (!OriginTrainingDummyModule.practiceContact(actor, at)) {
                execution.finish("dummy-unavailable")
                return
            }
            val step = hit.step
            for (viewer in world.getNearbyPlayers(at, 10.0)) {
                if (hit.number % step.soundEvery == 0) {
                    viewer.playSound(at, Sound.ENTITY_ARMOR_STAND_HIT, step.soundVolume, step.soundPitch)
                }
                if (hit.number % step.particleEvery == 0) {
                    viewer.spawnParticle(Particle.CRIT, at, step.particleCount, .035, .055, .035, .035)
                }
            }
        }
        execution.after(OriginArtisan.FRAME.toLong()) {
            if (tick < sequence.duration) render(tick + OriginArtisan.FRAME)
            else {
                resources.releaseArtisan()
                execution.advanceAfterCompletedSteps(index, end + 1)
            }
        }
    }
    render(0)
}
