package ru.arc.origin.scene

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.npc.NpcRouteCell
import ru.arc.npc.findNpcGridPath
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.math.floor

class OriginPensionSceneTest : FreeSpec({
    lateinit var scene: OriginSceneDefinition

    beforeSpec {
        val path = Files.createTempDirectory("origin-pension-")
        try {
            // Exercise the ops override when provided, without ever writing into a running server.
            val source = System.getenv("ORIGIN_SCENES_TEST_FILE")
            if (source != null) {
                Files.createDirectories(path.resolve("modules"))
                Files.copy(Path.of(source), path.resolve("modules/origin-scenes.yml"))
            }
            MockBukkitTestRuntime.open().use {
                scene = OriginScenePlan.load(path, mergeDefaults = source == null).scene(OriginPensionScene.ID)
            }
        } finally {
            path.toFile().deleteRecursively()
        }
    }

    fun OriginScenePoint.cell() = NpcRouteCell(floor(x).toInt(), floor(z).toInt())

    "each play stages two visitors on carpet, off the player's side, then walks them home" {
        scene.cycles.map { it.id } shouldBe listOf("passbook", "ticket")
        val cashier = scene.actors.values.single { it.clickReply == null }
        val visitors = scene.actors.keys - cashier.id
        val route = scene.routeProfiles.getValue("queue")
        route.floorY shouldBe 78
        route.allows(NpcRouteCell(-66, 10)) shouldBe false // flower
        route.allows(NpcRouteCell(-66, 13)) shouldBe false // lectern
        route.allows(NpcRouteCell(-63, 13)) shouldBe false // player's window
        scene.cycles.forEach { cycle ->
            val moves = cycle.steps.filterIsInstance<OriginSceneStep.Move>()
            moves.map { it.actorId }.toSet() shouldBe visitors
            // The first entrance starts on stone. Subsequent visits start on the carpet.
            val homes = scene.actors.filterKeys { it in visitors }.mapValues { it.value.home.cell() }
            for (start in listOf(homes.mapValues { it.value.copy(z = 7) }, homes)) {
                val positions = start.toMutableMap()
                for (move in moves) {
                    val point = scene.anchors.getValue(move.anchor)
                    point.y shouldBe 78.0625
                    val from = positions.getValue(move.actorId)
                    val path = findNpcGridPath(from, listOf(point.cell()), route) { cell ->
                        cell == from || cell !in positions.values
                    }
                    path?.last() shouldBe point.cell()
                    positions[move.actorId] = point.cell()
                }
            }
            for (id in visitors) {
                val last = moves.last { it.actorId == id }
                scene.anchors.getValue(last.anchor) shouldBe scene.actors.getValue(id).home
            }
            val lines = cycle.steps.filterIsInstance<OriginSceneStep.Speech>()
            lines.map { it.actorId }.toSet() shouldBe scene.actors.keys
            lines.any { "пенси" in it.text.lowercase() } shouldBe true
            lines.all { it.text.lines().all { line -> line.length <= 25 } } shouldBe true
            cycle.steps.filterIsInstance<OriginSceneStep.Swing>().any {
                it.feedbackAnchor == "counter" && it.contactTicks > 0 && it.sound != null
            } shouldBe true
            var remaining = 0L
            for (step in cycle.steps) when (step) {
                is OriginSceneStep.Speech -> {
                    (remaining <= 0) shouldBe true
                    remaining = requireNotNull(step.durationTicks).toLong()
                }
                is OriginSceneStep.Wait -> remaining -= step.ticks
                is OriginSceneStep.Swing -> remaining -= (step.repetitions - 1) * step.periodTicks + step.contactTicks
                else -> Unit
            }
            (remaining <= 0) shouldBe true
        }
    }

    "only the two pensioners answer, dropping repeated clicks until the previous line expires" {
        val bank = OriginPensionScene(scene)
        val (first, second) = scene.actors.values.filter { it.clickReply != null }
        val cashier = scene.actors.values.single { it.clickReply == null }
        bank.owns(first.id, requireNotNull(first.uuid)) shouldBe true
        bank.owns(first.id, UUID.randomUUID()) shouldBe false
        bank.reply(cashier.id, 100, 60) shouldBe null
        bank.reply(first.id, 100, 60) shouldBe first.clickReply
        bank.reply(second.id, 3099, 60) shouldBe null
        bank.reply(second.id, 3100, 60) shouldBe second.clickReply
        bank.stopReply() shouldBe true
        bank.stopReply() shouldBe false
        bank.answering(3101) shouldBe false
        bank.audienceAt(78.0625) shouldBe true
        bank.audienceAt(70.0) shouldBe false
    }

    "one pause covers both plays and the other play has priority even after a long absence" {
        val bank = OriginPensionScene(scene)
        val coordinator = OriginSceneCoordinator()
        val casts = scene.cycles.associate { it.id to it.actorIds }
        for (cycle in scene.cycles) {
            bank.pause(coordinator, cycle.id, 100, 30000)
            coordinator.readyCycleIds(scene.id, casts, 30099) shouldBe emptyList()
            val next = casts.keys.single { it != cycle.id }
            coordinator.readyCycleIds(scene.id, casts, 30100) shouldBe listOf(next)
            coordinator.readyCycleIds(scene.id, casts, 9000000) shouldBe listOf(next)
        }
    }

    "reject an unpinned cast and a route that would pull the teller away from the service window" {
        val cashier = scene.actors.values.single { it.clickReply == null }
        shouldThrow<IllegalArgumentException> {
            scene.copy(actors = scene.actors + (cashier.id to cashier.copy(uuid = null))).validate()
        }
        val cycle = scene.cycles.first()
        val steps = cycle.steps.map {
            if (it is OriginSceneStep.Move) it.copy(actorId = cashier.id) else it
        }
        shouldThrow<IllegalArgumentException> { scene.copy(cycles = listOf(cycle.copy(steps = steps))).validate() }
    }
})
