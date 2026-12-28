package ru.arc.origin.scene

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import kotlin.math.abs

class ForgeChoreographyTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "the first shoe stays clamped from the anvil through actual water contact and the final reveal" {
        val forge = OriginScenePlan.load(Files.createTempDirectory("origin-shoe")).scene("forge")
        val cycle = forge.cycles.minBy { it.initialDelayMillis }
        cycle.id shouldBe "horseshoe-quench"
        cycle.initialDelayMillis shouldBe 0L
        cycle.actorIds shouldBe setOf(349, 362)
        val steps = cycle.stepIds.zip(cycle.steps).toMap()
        val order = listOf(
            "charge", "hot", "draw-hot", "bench", "draw", "turn-on-horn", "bend-crown",
            "pierce-left", "pierce-right", "carry-hot-crown", "quench", "touch-water", "hiss", "dip",
            "cool-crown", "drips", "carry-cold-crown", "return", "show", "remark", "pack-shoe-crown",
        )
        cycle.stepIds.filter { it in order } shouldBe order
        val strikes = listOf("draw", "draw-again").map { steps.getValue(it) as OriginSceneStep.Swing }
        strikes.sumOf { it.repetitions } shouldBe 2
        val metal = listOf("seat", "first-crown", "strip").map { steps.getValue(it) as OriginSceneStep.BlockDisplay }
        for ((hit, billet) in strikes.zip(metal)) {
            (abs(hit.contactOffset.y - billet.offset.y - billet.scale.y) < 1e-5) shouldBe true
            (abs(hit.contactOffset.x) < billet.scale.x / 2 && abs(hit.contactOffset.z) < billet.scale.z / 2) shouldBe true
        }
        val ends = listOf("left-shoulder", "right-shoulder", "left-arm", "right-arm")
        val before = ends.map { steps.getValue("seed-$it") as OriginSceneStep.BlockDisplay }
        before.all { abs(it.offset.x) + it.scale.x / 2 < metal.first().scale.x / 2 } shouldBe true
        for ((index, key) in listOf("draw", "draw-again").withIndex()) {
            val contact = cycle.stepIds.indexOf(key)
            val extension = cycle.steps.drop(contact + 1).takeWhile { it is OriginSceneStep.BlockDisplay }
                .filterIsInstance<OriginSceneStep.BlockDisplay>()
            extension.map { it.key }.toSet() shouldBe before.map { it.key }.toSet() + "shoe-crown"
            val hold = cycle.steps[contact + extension.size + 1] as OriginSceneStep.Wait
            extension.all { it.interpolationTicks in 2..hold.ticks.toInt() } shouldBe true
            (metal[index].scale.y > metal[index + 1].scale.y) shouldBe true
        }
        cycle.steps.filterIsInstance<OriginSceneStep.Equip>().none { it.material == "IRON_NUGGET" } shouldBe true
        val pieces = cycle.steps.filterIsInstance<OriginSceneStep.BlockDisplay>()
        val jaw = steps.getValue("rim-tool-jaw-a") as OriginSceneStep.BlockDisplay
        val grip = Vector3f(-1.035f, -.017f, -.555f)
        val hotCrown = Vector3f(-.258f, .185f, -.138f)
        val matrix = OriginScenePropContract.poseTransform(jaw)
        fun end(z: Float): Vector3f = Vector3f(matrix.scale.x / 2f, matrix.scale.y / 2f, z)
            .rotate(matrix.leftRotation).add(matrix.translation)
            .add(jaw.offset.x.toFloat(), jaw.offset.y.toFloat(), jaw.offset.z.toFloat())
        (end(0f).distance(grip) < .055f) shouldBe true
        (end(matrix.scale.z).distance(hotCrown) < .065f) shouldBe true
        val carried = pieces.filter { it.followActorId == 349 }
        carried.map { it.interpolationTicks }.distinct() shouldBe listOf(3)
        carried.all { it.followOffset.z < 0.9 } shouldBe true
        val legacy = steps.getValue("strip") as OriginSceneStep.BlockDisplay
        legacy.rotationXDegrees shouldBe 0f
        val old = OriginScenePropContract.resolve(
            forge.anchors.getValue("master-anvil"), legacy.origin, legacy.offset, legacy.scale, legacy.rotationYDegrees,
        )
        val flatTranslation = OriginScenePropContract.poseTransform(legacy).translation
        (flatTranslation.distance(Vector3f(old.translationX, old.translationY, old.translationZ)) < 1e-5f) shouldBe true
        val shoe = pieces.filter { it.key.startsWith("shoe-") }.map { it.key }.toSet()
        shoe.size shouldBe 7
        for (stage in listOf("carry-hot-", "rim-", "cool-", "carry-cold-", "present-")) {
            val parts = steps.filterKeys { it.startsWith(stage) }.values.filterIsInstance<OriginSceneStep.BlockDisplay>()
                .filter { it.key.startsWith("shoe-") }
            parts.map { it.key }.toSet() shouldBe shoe
            if (stage.startsWith("carry")) parts.all { it.followActorId == 349 } shouldBe true
        }
        val rim = pieces.filter { it.anchor == "quench-cauldron" && it.material == "MAGMA_BLOCK" }
        val dip = steps.getValue("dip") as OriginSceneStep.PropPose
        val contact = steps.getValue("touch-water") as OriginSceneStep.PropPose
        rim.all { it.offset.y > 0 } shouldBe true
        rim.any { bottom(it, contact).y < 0f } shouldBe true
        rim.any { bottom(it, dip).y < -0.10f } shouldBe true
        rim.any { bottom(it, dip).y > 0f } shouldBe true
        val show = steps.getValue("show") as OriginSceneStep.PropPose
        val final = OriginScenePropContract.poseParts(cycle.steps, cycle.stepIds.indexOf("show"), show.prefix, "show")
        final.map { it.key }.toSet() shouldBe shoe
        val crown = final.single { it.key == "shoe-crown" }
        val arm = final.single { it.key == "shoe-left-arm" }
        crown.material shouldBe "IRON_BLOCK"
        (bottom(arm, show).y - bottom(crown, show).y > .24f) shouldBe true
        val flat = show.copy(pitch = 0f, yaw = 0f, offset = OriginSceneVector.ZERO)
        (abs(bottom(arm, show).distance(bottom(crown, show)) - bottom(arm, flat).distance(bottom(crown, flat))) < 1e-5f) shouldBe true
    }

    "the scene rejects an absent, retired, moving or split assembly and a late impact" {
        val forge = OriginScenePlan.load(Files.createTempDirectory("origin-forge-validation")).scene("forge")
        val cycle = forge.cycles.single { it.id == "hammer-rhythm" }
        val part = cycle.steps.filterIsInstance<OriginSceneStep.BlockDisplay>().first()
        val retired = OriginSceneStep.RemoveDisplay(part.key)
        val moved = part.copy(key = "doran-moving", anchor = null, followActorId = 358)
        val split = part.copy(key = "doran-far", anchor = "stock-chest")
        for (parts in listOf(emptyList(), listOf(part, retired), listOf(moved), listOf(part, split))) {
            shouldThrow<IllegalArgumentException> {
                OriginScenePropContract.poseParts(parts, parts.size, "doran-", "bad-pose")
            }
        }
        val late = cycle.steps.map {
            if (it is OriginSceneStep.Swing) it.copy(contactTicks = it.periodTicks) else it
        }
        shouldThrow<IllegalArgumentException> { forge.copy(cycles = listOf(cycle.copy(steps = late))).validate() }
    }

    "perched animals retain their separate poses and service takes priority over every worker" {
        val forge = OriginScenePlan.load(Files.createTempDirectory("origin-forge-staff")).scene("forge")
        forge.cycles.filter { it.observesOnly }.flatMap { it.actorIds }.toSet() shouldBe setOf(352, 360)
        forge.cycles.filter { it.observesOnly }.all { it.yieldAnchor != null && it.yieldRange >= 2.5 } shouldBe true
        forge.actors.values.all { "rc_origin_forge_service_busy" in it.deniedDenizenFlags } shouldBe true
        val strikes = forge.cycles.flatMap { it.steps }.filterIsInstance<OriginSceneStep.Swing>()
        strikes.filter { it.contactTicks > 0 && (it.feedbackAnchor != null || it.feedbackSurface != null) }
            .map { it.actorId }.toSet() shouldBe setOf(349, 350, 351, 354, 355, 358, 362)
        strikes.filter { it.actorId == 355 && it.feedbackAnchor == "dummy" }.map { it.contactOffset }.distinct().size shouldBe 6
    }
})

/** Reconstruct the base centre from the exact per-part transform sent to the display renderer. */
private fun bottom(part: OriginSceneStep.BlockDisplay, pose: OriginSceneStep.PropPose): Vector3f {
    val model = OriginScenePropContract.poseTransform(part, pose)
    return Vector3f(model.scale.x / 2f, 0f, model.scale.z / 2f)
        .rotate(model.leftRotation).add(model.translation)
        .add(part.offset.x.toFloat(), part.offset.y.toFloat(), part.offset.z.toFloat())
}
