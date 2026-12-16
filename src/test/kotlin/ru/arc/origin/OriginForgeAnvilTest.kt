package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.util.RayTraceResult
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import kotlin.math.abs

class OriginForgeAnvilTest : StringSpec({
    "all six orders follow the selected zone, keep the heat grade and require a finished inspection" {
        for (variant in OriginOddJobVariant.entries.filter { it.kind == OriginOddJobKind.FORGE }) {
            for (late in listOf(false, true)) {
                val orders = OriginOddJobsProgress(240_000, targetedForge = true)
                val id = UUID.randomUUID()
                val offer = OriginOddJobOffer(UUID.randomUUID(), variant, 7, false)
                val job = requireNotNull(orders.begin(id, offer, 0))
                fun current() = requireNotNull(orders.current(id))
                orders.act(id, OriginOddJobAction.BLANK, 100)
                orders.act(id, OriginOddJobAction.HEAT, 200)
                val ready = 200 + originOddJobHeatReady(job)
                (orders.act(id, OriginOddJobAction.HEAT, ready - 1) as OriginOddJobStep.Rejected).reason shouldBe OriginOddJobRejection.TOO_EARLY
                originForgeOverheated(current(), ready + 3_999) shouldBe false
                originForgeOverheated(current(), ready + 4_000) shouldBe true
                var now = ready + if (late) 4_000 else 3_999
                orders.act(id, OriginOddJobAction.HEAT, now)
                orders.act(id, OriginOddJobAction.PLACE, ++now)
                val grade = if (late) 90 else 100
                current().quality shouldBe grade
                now += 600
                val before = current()
                for (miss in listOf(-1, 3)) {
                    (orders.act(id, OriginOddJobAction.HAMMER, now, miss) as OriginOddJobStep.Rejected).reason shouldBe OriginOddJobRejection.WRONG_ZONE
                    current() shouldBe before
                }
                repeat(requireNotNull(before.forge).remainingStrikes) {
                    val work = requireNotNull(current().forge)
                    val zone = work.shape.indices.last(work::needsStrike)
                    val hit = orders.act(id, OriginOddJobAction.HAMMER, now, zone) as OriginOddJobStep.Changed
                    hit.workUnitId shouldBe null
                    val formed = requireNotNull(hit.job.forge)
                    formed.shape shouldBe work.shape.mapIndexed { i, n -> if (i == zone) n + 1 else n }
                    (originForgeForm(formed, true) != originForgeForm(work, true)) shouldBe true
                    now += 600
                    if (!formed.needsStrike(zone) && formed.remainingStrikes > 0) {
                        (orders.act(id, OriginOddJobAction.HAMMER, now, zone) as OriginOddJobStep.Rejected).reason shouldBe OriginOddJobRejection.WRONG_ZONE
                        current() shouldBe hit.job
                    }
                }
                val inspecting = current()
                inspecting.stage shouldBe OriginOddJobStage.FORGE_INSPECT
                val finished = requireNotNull(inspecting.forge)
                finished.shape shouldBe finished.target
                originForgeMarks(finished) shouldBe emptyList()
                originForgeGauge(finished).isEmpty() shouldBe (finished.product == OriginForgeProduct.HINGE)
                // The native anvil's narrow top spans 10/16 of a block in either orientation.
                for (p in originForgeForm(finished, true) + originForgeGauge(finished)) {
                    abs(p.center.x) + p.size.x / 2 shouldBeLessThan .3125
                    abs(p.center.z) + p.size.z / 2 shouldBeLessThan .3125
                }
                val end = inspecting.stageStartedAt + if (variant == OriginOddJobVariant.FORGE_HINGE) 1_200 else 600
                (orders.act(id, OriginOddJobAction.COLLECT, end - 1) as OriginOddJobStep.Rejected).reason shouldBe OriginOddJobRejection.TOO_EARLY
                orders.act(id, OriginOddJobAction.COLLECT, end)
                current().stage shouldBe OriginOddJobStage.FORGE_QUENCH
                orders.act(id, OriginOddJobAction.QUENCH, end + 500)
                orders.act(id, OriginOddJobAction.RETURN, end + 1_000)
                orders.finish(id, job.id)?.quality shouldBe grade
                orders.finish(id, job.id) shouldBe null
            }
        }
    }

    "the visible marks and rotated anvil agree at player height, including right-first and misses" {
        for (product in OriginForgeProduct.entries) {
            val work = OriginForgeWork(listOf(2, 2, 2), listOf(1, 1, 1), product, targeted = true)
            val marks = originForgeMarks(work)
            val body = originForgeForm(work, true)
            (body.size + marks.size <= 20) shouldBe true
            abs(body.minOf { it.center.y - it.size.y / 2 }) shouldBeLessThan 1e-6
            for (yaw in listOf(0f, 90f, -39f, 180f)) {
                val at = Location(null, 78.5, 71.002, 76.5, yaw, 0f)
                val eye = at.clone().add(.3, .618, -1.7)
                for (zone in listOf(2, 0, 1)) {
                    val target = marks[zone * 2].center.onAnvil(at)
                    eye.setDirection(target.toVector().subtract(eye.toVector()))
                    originForgeZone(eye, at, work, 4.5) shouldBe zone
                    originForgeZone(eye, at, work, 1.0) shouldBe null
                }
                eye.setDirection(at.clone().add(.9, .15, 0.0).toVector().subtract(eye.toVector()))
                originForgeZone(eye, at, work, 4.5) shouldBe null
            }
        }
    }

    "the pressed leaf and rivet travel around the same pin and close flush" {
        val work = OriginForgeWork(List(3) { 2 }, List(3) { 2 }, OriginForgeProduct.HINGE, OriginForgeMetal.COPPER, true)
        val leaf = originForgeForm(work, false).filter { it.center.x > 0.0 }
        leaf.count { it.material == Material.GOLD_BLOCK } shouldBe 1
        originForgeHingeAngle(0) shouldBe 0f
        originForgeHingeAngle(500) shouldBe .9f
        originForgeHingeAngle(1_000) shouldBe 0f
        for (piece in leaf) {
            val base = Quaternionf().rotateY(.7f)
            val open = originForgeLeafTransform(piece, base, originForgeHingeAngle(500))
            val closed = originForgeLeafTransform(piece, base, originForgeHingeAngle(1_000))
            (open.translation.y > closed.translation.y) shouldBe true
            val centre = closed.leftRotation.transform(Vector3f(closed.scale).mul(.5f)).add(closed.translation)
            val expected = base.transform(Vector3f(piece.center.x.toFloat(), piece.center.y.toFloat(), piece.center.z.toFloat()))
            centre.distance(expected).toDouble() shouldBeLessThan 1e-6
        }
    }

    "ordinary and Creative players can strike the right rivet first, inspect, quench and hand in one order" {
        mockkObject(OriginAttractions)
        try {
            every { OriginAttractions.forge } returns true
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) OddJobsFixture().use { f ->
                failOnUnsupportedMockBukkitOperation {
                    f.player.gameMode = mode
                    f.begin(349, OriginOddJobVariant.FORGE_HINGE)
                    f.pickupBlank()
                    f.stroke(OriginOddJobStationId.FIRE)
                    f.stroke(OriginOddJobStationId.FIRE, elapsed = 4_000)
                    f.stroke(OriginOddJobStationId.ANVIL)
                    val initial = f.requireStage(OriginOddJobStage.FORGE_HAMMER, "placed")
                    val work = requireNotNull(initial.forge)
                    val anvil = f.stations.getValue(OriginOddJobStationId.ANVIL)
                    val surface = anvil.anvilSurface()
                    surface.y shouldBe 71.002
                    val nextMark = work.contact(work.shape.indices.first(work::needsStrike)).onAnvil(surface).add(0.0, FORGE_MARK_LIFT, 0.0)
                    f.player.teleport(surface.clone().add(0.0, -1.002, -1.7).apply { yaw = 180f })
                    f.now = initial.stageStartedAt + ODD_JOB_HAMMER_READY_MILLIS - 1
                    f.game.tick(f.now)
                    verify(exactly = 0) { f.glint.guide(any(), any()) }
                    f.game.tick(++f.now)
                    verify(exactly = 1) { f.glint.guide(f.player, nextMark) }
                    fun strike(zone: Int): Boolean {
                        f.now += 700
                        val towards = work.contact(zone).onAnvil(surface).add(0.0, FORGE_MARK_LIFT, 0.0)
                        val feet = surface.clone().add(0.0, -1.002, -1.7)
                        feet.setDirection(towards.toVector().subtract(feet.toVector().setY(feet.y + f.player.eyeHeight)))
                        f.player.teleport(feet)
                        return f.game.work(f.player, left = zone != 0, clicked = anvil.block)
                    }
                    val wall = f.world.getBlockAt(anvil.block.x, 71, anvil.block.z - 1).also { it.type = Material.STONE }
                    f.world.obstruction = RayTraceResult(wall.location.toVector(), wall, BlockFace.NORTH)
                    strike(2) shouldBe false
                    f.world.obstruction = null
                    wall.type = Material.AIR
                    strike(2) shouldBe true
                    val pressed = f.requireStage(OriginOddJobStage.FORGE_HAMMER, "right pressed")
                    requireNotNull(pressed.forge).shape shouldBe work.shape.mapIndexed { i, n -> if (i == 2) n + 1 else n }
                    strike(2) shouldBe true
                    f.game.currentJob(f.player.uniqueId) shouldBe pressed
                    strike(0) shouldBe true
                    strike(1) shouldBe true
                    f.requireStage(OriginOddJobStage.FORGE_INSPECT, "leaf test")
                    verify { f.visuals.swingHinge(f.player, initial.id, any()) }
                    f.payments shouldBe emptyList()
                    f.stroke(OriginOddJobStationId.ANVIL, elapsed = 1_200)
                    f.stroke(OriginOddJobStationId.QUENCH)
                    f.clickNpc(349, sneaking = false)
                    f.payments.single().kind shouldBe OriginSideJobKind.FORGE
                    f.payments.single().id shouldBe initial.id
                    repeat(2) { f.payments.single().callback(SideJobRewardOutcome.CREDITED) }
                    f.actionBars().count { "Поручение принято" in it } shouldBe 1
                }
            }
        } finally {
            unmockkObject(OriginAttractions)
        }
    }
})
