package ru.arc.origin.scene

import net.citizensnpcs.api.npc.NPC
import org.bukkit.Material
import ru.arc.config.Config
import ru.arc.origin.Artisan
import ru.arc.origin.OriginArtisan
import ru.arc.origin.OriginSaddlerSequence
import ru.arc.origin.OriginSpawnModule
import ru.arc.origin.smithSequence
import ru.arc.origin.artisanAudience
import ru.arc.origin.jobPoint
import kotlin.math.hypot

/** The old native steps are the fallback when the profile or the close audience is missing.
 * On success the *same* lease jumps over them and resumes at the existing route or handoff. */
internal data class OriginArtisanStep(
    val role: Artisan, val bench: String, val through: String, val range: Double,
) : OriginSceneStep {
    override val actorId get() = role.id
    val budgetTicks get() = if (role == Artisan.EMMA) 400L else 220L

    fun validate(scene: OriginSceneDefinition, cycle: OriginSceneCycle, index: Int) {
        require(cycle.actorIds == setOf(actorId) && range in 4.0..24.0)
        require(when (role) {
            Artisan.BRAN -> scene.id == "forge" && cycle.id == "blade-practice" && through == "lower-blade" &&
                bench == "dummy" && cycle.yieldAnchor == bench && cycle.yieldRange >= 2.0
            Artisan.EMMA -> scene.id == "mount-yard" && cycle.id == "saddler-work" && through == "empty-hand" &&
                bench == "saddler-bench" && scene.propSurfaces[bench]?.searchRadius == 0
            Artisan.DORAN -> scene.id == "forge" && cycle.id == "hammer-rhythm" && through == "pack" &&
                bench == "hammer-anvil" && bench in scene.anchors
            Artisan.EDGAR -> scene.id == "forge" && cycle.id == "master-rivet" && through == "rivet" &&
                bench == "master-work-surface" && scene.propSurfaces[bench]?.searchRadius == 0
            else -> false
        }) { "Invalid work surface or actor for ${cycle.id}" }
        val end = cycle.stepIds.indexOf(through)
        require(end >= index && (end > index || role == Artisan.EDGAR)) { "Invalid fallback boundary $through" }
        require(cycle.steps.subList(index + 1, end + 1).none {
            it is OriginSceneStep.Move || it is OriginSceneStep.MoveGroup || it is OriginArtisanStep ||
                (it is OriginSceneStep.Swing && it.damageTargetNpcId != null)
        }) { "An artisan cannot skip a route, another performance or combat" }
        if (role == Artisan.BRAN) validateBranPractice(scene, cycle, index, end)
        if (role == Artisan.EMMA) {
            require(cycle.stepIds.getOrNull(end + 1) == "carry-seat")
            for (name in listOf("start", "stitch-line", "ready")) {
                val line = cycle.stepIds.indexOf(name)
                require(line in index + 1..end && cycle.steps[line] is OriginSceneStep.Speech)
            }
        }
    }

    fun play(actor: NPC?, scene: OriginSceneDefinition, cycle: OriginSceneCycle, resources: OriginSceneResources,
             execution: OriginSceneExecution, index: Int, available: () -> Boolean, speak: (String) -> Unit) {
        if (actor == null || !actor.isSpawned || actor.uniqueId != role.uuid) {
            execution.interrupt("artisan-changed", OriginSceneRecoveryPolicy.KEEP_CURRENT_POSITION)
            return
        }
        if (role == Artisan.BRAN) {
            playBranPractice(actor, scene, cycle, resources, execution, index, available)
            return
        }
        val body = actor.entity
        val world = body.world
        val feet = body.location.jobPoint()
        val surface = scene.propSurfaces[bench]
        val probe = (surface?.near ?: scene.anchors.getValue(bench)).inWorld(world)
        if (!world.isChunkLoaded(probe.blockX shr 4, probe.blockZ shr 4)) {
            execution.finish("artisan-bench-unloaded")
            return
        }
        val point = if (surface != null) surface.resolve(world)?.inWorld(world)
            else probe.takeIf { world.getBlockAt(it.blockX, it.blockY - 1, it.blockZ).type == Material.SMITHING_TABLE }
        if (point == null ||
            point.y - feet.y !in .96..1.09 || hypot(point.x - feet.x, point.z - feet.z) !in .65..1.79 ||
            !point.block.type.isAir) {
            execution.finish("artisan-bench-missing")
            return
        }
        val model = if (world.artisanAudience(feet, range)) resources.borrow(actor, role) else null
        if (model == null) {
            execution.advance(index + 1)
            return
        }
        // Native props use a small lift. The jointed models already include clearance above the block.
        val top = point.jobPoint().copy(y = point.blockY.toDouble())
        // LOOK_AT_SURFACE has only just begun its turn. Use the final direction to the bench,
        // which is also the native carrier's direction by the time the saddle is raised.
        val sequence = if (role == Artisan.EMMA) OriginSaddlerSequence(feet, top)
            else smithSequence(feet, top, OriginSpawnModule.scribes?.draw(role.id) ?: 0, role)
        fun render(tick: Int) {
            if (tick % 10 == 0 && (!available() || !world.artisanAudience(feet, range))) {
                execution.finish("artisan-unavailable")
                return
            }
            if (!model.show(sequence, tick)) {
                execution.interrupt("artisan-moved", OriginSceneRecoveryPolicy.KEEP_CURRENT_POSITION)
                return
            }
            if (role == Artisan.EMMA) {
                val line = when (tick) {
                    0 -> "start"
                    OriginSaddlerSequence.STITCH_LINE_TICK -> "stitch-line"
                    OriginSaddlerSequence.READY_TICK -> "ready"
                    else -> null
                }
                if (line != null) speak((cycle.steps[cycle.stepIds.indexOf(line)] as OriginSceneStep.Speech).text)
            }
            execution.after(OriginArtisan.FRAME.toLong()) {
                if (tick < sequence.duration) render(tick + OriginArtisan.FRAME)
                else {
                    resources.releaseArtisan()
                    execution.advanceAfterCompletedSteps(index, cycle.stepIds.indexOf(through) + 1)
                }
            }
        }
        render(0)
    }

    companion object {
        fun parse(source: Config, root: String) = OriginArtisanStep(
            requireNotNull(Artisan.byId(source.integer("$root.actor-id"))) { "Unknown artisan in $root" },
            source.string("$root.bench"), source.string("$root.through"), source.real("$root.range", 18.0),
        )
    }
}
