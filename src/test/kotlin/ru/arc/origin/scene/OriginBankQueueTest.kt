package ru.arc.origin.scene

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.npc.NpcRouteCell
import ru.arc.npc.findNpcGridPath
import ru.arc.origin.Artisan
import ru.arc.origin.BankVisitor
import ru.arc.origin.OriginScribeCast
import ru.arc.origin.bankBenchParts
import ru.arc.origin.bankHeading
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.math.floor

class OriginBankQueueTest : FreeSpec({
    lateinit var scene: OriginSceneDefinition

    beforeSpec {
        val path = Files.createTempDirectory("origin-bank-queue-")
        try {
            // Exercise the ops override when provided, without ever writing into a running server.
            val source = System.getenv("ORIGIN_SCENES_TEST_FILE")
            if (source != null) {
                Files.createDirectories(path.resolve("modules"))
                Files.copy(Path.of(source), path.resolve("modules/origin-scenes.yml"))
            }
            MockBukkitTestRuntime.open().use {
                scene = OriginScenePlan.load(path, mergeDefaults = source == null).scene(OriginBankQueue.ID)
            }
        } finally {
            path.toFile().deleteRecursively()
        }
    }

    fun OriginScenePoint.cell() = NpcRouteCell(floor(x).toInt(), floor(z).toInt())

    "the first viewer catches each of the ten customers already speaking before any wait or walk" {
        val bank = OriginBankQueue(scene)
        val seats = requireNotNull(bank.stage.seats)
        val coordinator = OriginSceneCoordinator()
        for ((index, lead) in BankVisitor.entries.withIndex()) {
            val now = 5000L + index
            val original = bank.nextScript
            val opening = requireNotNull(bank.observe(true))
            val entry = opening.script
            entry.id shouldBe lead.cycle
            entry.actorIds shouldBe original.actorIds
            val actions = entry.steps.takeWhile {
                it !is OriginSceneStep.Wait && it !is OriginSceneStep.Move && it !is OriginSceneStep.Swing
            }
            val complaint = actions.filterIsInstance<OriginSceneStep.Speech>().single()
            complaint.actorId shouldBe lead.actorId
            val window = original.steps.indexOfFirst { it is OriginSceneStep.Move && it.anchor == "window" }
            complaint shouldBe original.steps.drop(window).filterIsInstance<OriginSceneStep.Speech>().first()
            val equipment = actions.filterIsInstance<OriginSceneStep.Equip>().map { it.material }
            equipment shouldBe when (lead) {
                BankVisitor.PASSBOOK -> listOf("BOOK")
                BankVisitor.TICKET -> listOf("PAPER")
                else -> emptyList()
            }
            val looking = actions.filterIsInstance<OriginSceneStep.LookAtActor>().associate { it.actorId to it.targetActorId }
            looking[lead.actorId] shouldBe Artisan.NINA.id
            looking[Artisan.NINA.id] shouldBe lead.actorId
            opening.standing[lead.actorId] shouldBe bank.stage.window
            opening.standing[lead.next.actorId] shouldBe if (lead == BankVisitor.PASSBOOK) null else bank.stage.aside
            (Artisan.NINA.id in opening.standing) shouldBe false
            entry.stepIds.map { original.steps[original.stepIds.indexOf(it)] } shouldBe entry.steps
            entry.steps.takeLast(4) shouldBe original.steps.takeLast(4)
            if (lead == BankVisitor.PASSBOOK) entry.stepIds.takeLastWhile { it != "demand" }.take(3) shouldBe
                listOf("wait-turn", "bang", "protest")
            bank.begin(entry.id)
            for (id in opening.standing.keys) {
                seats.stand(id, 100)
                seats.amount(id, 100) shouldBe .0
                seats.rise(id, 125) shouldBe false
                seats.sit(id, 150) shouldBe true
                seats.amount(id, 150 + seats.ticks) shouldBe 1.0
            }
            bank.observe(true) shouldBe null // a second viewer cannot restart the exchange
            bank.observe(false) shouldBe null
            bank.pause(coordinator, now, 6000)
            coordinator.isDue(scene.id, bank.due, now + 1) shouldBe false
            bank.nextScript shouldBe scene.cycles[(index + 1) % scene.cycles.size]
        }
    }

    "the landing and the whole waiting room are in the same audience as the counter" {
        val bank = OriginBankQueue(scene)
        bank.inHall(-61.5, 78.0625, 11.1) shouldBe true
        bank.inHall(-67.65, 78.0, .5) shouldBe true
        for (seat in requireNotNull(bank.stage.seats).places.values) {
            bank.inHall(seat.exit.x, seat.exit.y, seat.exit.z) shouldBe true
        }
        bank.inHall(-59.0, 78.0, -8.25) shouldBe true
        bank.inHall(-59.0, 78.0, -11.0) shouldBe false
        bank.inHall(-61.5, 70.0, 11.1) shouldBe false
        bank.inHall(-61.5, 86.0, 11.1) shouldBe false
    }

    "flying to the rafters keeps the same audience and does not restart the argument" {
        val bank = OriginBankQueue(scene)
        val seats = requireNotNull(bank.stage.seats)
        val threshold = scene.audienceRange
        val rim = scene.anchor.x - threshold + .01
        bank.observe(bank.inHall(-61.5, 78.0625, 11.1))?.script?.id shouldBe bank.due
        for (y in listOf(78.0, 80.5625, 80.625, 81.5, 82.2, 82.7, 80.0, 78.0625)) {
            bank.inHall(-61.5, y, 11.1) shouldBe true
            bank.observe(bank.inHall(-61.5, y, 11.1)) shouldBe null
            bank.inHall(rim, y, scene.anchor.z) shouldBe true
            bank.inHall(rim - .02, y, scene.anchor.z) shouldBe false
            for (seat in seats.places.values) bank.inHall(seat.exit.x, y, seat.exit.z) shouldBe true
        }
        bank.inHall(-68.5, 75.5, 4.86) shouldBe false
        bank.inHall(-68.5, 75.5625, 4.86) shouldBe true
        for (y in listOf(72.0, 75.2, 84.0, 85.0625)) {
            bank.inHall(-61.5, y, 11.1) shouldBe false
            bank.inHall(-59.0, y, -8.25) shouldBe false
        }
        bank.observe(bank.inHall(-61.5, 85.0, 11.1)) shouldBe null
        bank.observe(bank.inHall(-61.5, 82.2, 11.1))?.script?.id shouldBe bank.due
    }

    "the three bodies use the stage identities even when desk greetings are turned off" {
        val bank = Artisan.entries.filter { it.bankActor }
        bank.map { it.id }.toSet() shouldBe scene.actors.keys
        for (actor in bank) {
            OriginScribeCast.identities[actor.id] shouldBe scene.actors.getValue(actor.id).uuid
            (actor.id in OriginScribeCast.greetingOnly) shouldBe false
        }
        Artisan.NINA.id shouldBe scene.actors.values.single { it.clickReply == null }.id
        Artisan.ARTHUR.greetsVisitors shouldBe true
        Artisan.ARTHUR.bankActor shouldBe false
    }

    "a turn at the desk crosses the yaw seam without spinning or snapping" {
        bankHeading(179.0, -179.0) shouldBe 181.0
        bankHeading(-176.0, 174.0) shouldBe -186.0
        bankHeading(10.0, 140.0) shouldBe 26.0
        (1..2).fold(10.0) { yaw, _ -> bankHeading(yaw, 140.0) } shouldBe 42.0
        (1..10).fold(10.0) { yaw, _ -> bankHeading(yaw, 140.0) } shouldBe 140.0
    }

    "only bank speech bypasses the Citizens label and the interrupted play cannot clear a click reply" {
        val bank = OriginBankQueue(scene)
        val script = UUID.randomUUID()
        val reply = UUID.randomUUID()
        val guest = Artisan.TAISIYA.id
        bank.say(Artisan.GUIDE.id, script, "Привет!", 60, 10) shouldBe false
        bank.line(Artisan.GUIDE.id) shouldBe null
        bank.say(guest, script, "А это тебе что?!", 42, 10) shouldBe true
        bank.say(guest, reply, "С утра не видела!", 100, 19) shouldBe true
        bank.clearLine(guest, script)
        val line = requireNotNull(bank.line(guest))
        line.text shouldBe "С утра не видела!"
        line.start shouldBe 19
        line.layout shouldBe scene.bankBubble
        bank.clearLine(guest, reply)
        bank.line(guest) shouldBe null
        bank.say(guest, reply, "С утра не видела!", 100, 19) shouldBe true
        bank.begin(BankVisitor.MINER.cycle)
        bank.line(guest) shouldBe null
    }

    "each dispute cues one spectator off the route without adding a role or changing the next turn" {
        val bank = OriginBankQueue(scene)
        val wall = requireNotNull(bank.wallGuest)
        val guest = scene.anchors.getValue("wall-guest")
        val contact = scene.anchors.getValue("wall-contact")
        guest shouldBe OriginScenePoint(-60.64, 78.0625, 12.5)
        contact shouldBe OriginScenePoint(-60.0, guest.y, guest.z)
        scene.routeProfiles.getValue("queue").allows(guest.cell()) shouldBe false
        val timing = requireNotNull(scene.wallRhythm)
        for ((i, cycle) in scene.cycles.withIndex()) {
            bank.begin(cycle.id)
            val marker = cycle.stepIds.indexOf(requireNotNull(cycle.wallReactionStep))
            check(cycle.steps[marker] is OriginSceneStep.Wait)
            val now = i * 1000
            val rest = wall.sample(now)
            for (step in 0 until marker) bank.onStep(cycle, step, now)
            check(wall.sample(now + timing.first) === rest)
            bank.onStep(cycle, marker, now + 100)
            bank.onStep(cycle, marker + 1, now + 114)
            wall.sample(now + 100 + timing.first) shouldBe wall.frame(timing.first)
            check(wall.sample(now + 100 + timing.duration) === rest)
            bank.due shouldBe cycle.id
        }
    }

    "a rolling upgrade may omit the entire wall vignette but a partial stage cannot replace the hall" {
        val old = scene.copy(anchors = scene.anchors - setOf("wall-guest", "wall-contact"), wallRhythm = null,
            cycles = scene.cycles.map { it.copy(wallReactionStep = null) })
        old.validate()
        OriginBankQueue(old).wallGuest shouldBe null
        shouldThrow<IllegalArgumentException> { scene.copy(anchors = scene.anchors - "wall-contact").validate() }
        val unknown = scene.cycles.first().copy(wallReactionStep = "missing")
        shouldThrow<IllegalArgumentException> { scene.copy(cycles = listOf(unknown) + scene.cycles.drop(1)).validate() }
    }

    "each pair can go around the atrium and walk back to their own seats without crossing the player window" {
        scene.cycles.map { it.id } shouldBe BankVisitor.entries.map { it.cycle }
        scene.cycles.size shouldBe 10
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
            val bank = OriginBankQueue(scene)
            bank.begin(cycle.id)
            val homes = visitors.associateWith { requireNotNull(bank.home(it)).cell() }
            val positions = homes.toMutableMap()
            for (move in moves) {
                val point = scene.anchors.getValue(move.anchor)
                (point.y == 78.0625 || point.y == 78.0) shouldBe true
                val from = positions.getValue(move.actorId)
                val path = findNpcGridPath(from, listOf(point.cell()), route) { cell ->
                    cell == from || cell !in positions.values
                }
                path?.last() shouldBe point.cell()
                positions[move.actorId] = point.cell()
            }
            positions shouldBe homes
            val lines = cycle.steps.filterIsInstance<OriginSceneStep.Speech>()
            lines.map { it.actorId }.toSet() shouldBe scene.actors.keys
            val lead = requireNotNull(BankVisitor.byCycle(cycle.id))
            moves.first { it.anchor == "window" }.actorId shouldBe lead.actorId
            lines.all { it.text.lines().size <= 2 && it.text.lines().all { line -> line.length <= 22 } } shouldBe true
            (lines.count { it.actorId == lead.actorId } >= 3) shouldBe true
            cycle.steps.filterIsInstance<OriginSceneStep.Sound>().any { it.actorId == lead.actorId } shouldBe true
            if (lead == BankVisitor.PASSBOOK || lead == BankVisitor.TICKET) {
                lines.any { "пенси" in it.text.lowercase() } shouldBe true
                cycle.steps.filterIsInstance<OriginSceneStep.Swing>().any {
                    it.feedbackAnchor == "counter" && it.contactTicks > 0 && it.sound != null
                } shouldBe true
            } else {
                val beats = cycle.stepIds.filter { it.startsWith("beat-") }
                beats shouldBe lines.indices.map { "beat-${it + 1}" }
            }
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

    "all ten guests have independent seats and only the called guest stands up" {
        val bank = OriginBankQueue(scene)
        val seats = requireNotNull(bank.stage.seats)
        seats.benches.size shouldBe 5
        for ((first, second) in seats.benches) {
            val parts = bankBenchParts(first.tread, second.tread, first.exit.yaw.toDouble())
            parts.map { it.key }.toSet() shouldBe setOf("back", "crest", "left", "right")
            parts.all { it.worldLight && it.block && it.at.y - it.height / 2 >= 78.5 } shouldBe true
        }
        seats.places.size shouldBe 10
        seats.places.values.map { it.tread }.distinct().size shouldBe 10
        for (person in BankVisitor.entries) {
            bank.begin(person.cycle)
            val id = person.actorId
            bank.home(id) shouldBe seats.places.getValue(person).exit
            bank.home(person.next.actorId) shouldBe seats.places.getValue(person.next).exit
            bank.home(Artisan.NINA.id) shouldBe null
            seats.amount(id, 100) shouldBe 1.0
            seats.rise(id, 100) shouldBe true
            seats.rise(id, 101) shouldBe false
            seats.amount(id, 100 + seats.ticks / 2) shouldBe .5
            seats.amount(id, 100 + seats.ticks) shouldBe .0
            seats.amount(person.next.actorId, 200) shouldBe 1.0
            seats.sit(id, 200) shouldBe true
            seats.sit(id, 201) shouldBe false
            seats.amount(id, 200 + seats.ticks / 2) shouldBe .5
            seats.amount(id, 200 + seats.ticks) shouldBe 1.0
            seats.rise(id, 300) shouldBe true
            val halfway = 300 + seats.ticks / 2
            seats.sit(id, halfway) shouldBe true
            seats.amount(id, halfway) shouldBe .5
            bank.pause(OriginSceneCoordinator(), 500, 3000)
            seats.amount(id, 500) shouldBe 1.0
        }
    }

    "a partial seating chart, a duplicate or an exit behind a railing cannot replace the hall" {
        fun altered(mark: OriginScenePoint) = scene.copy(anchors = scene.anchors + ("seat-miner" to mark))
        val mark = scene.anchors.getValue("seat-fish")
        shouldThrow<IllegalArgumentException> { scene.copy(anchors = scene.anchors - "seat-baker").validate() }
        shouldThrow<IllegalArgumentException> { altered(mark).validate() }
        shouldThrow<IllegalArgumentException> { altered(mark.copy(x = -60.5)).validate() }
        shouldThrow<IllegalArgumentException> { altered(mark.copy(yaw = 45f)).validate() }
    }

    "the opening visitors answer but leave their cashier and the other floor alone" {
        val bank = OriginBankQueue(scene)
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

    "the witness moves up one place without changing identity and each reply follows the right guest" {
        val bank = OriginBankQueue(scene)
        val coordinator = OriginSceneCoordinator()
        val replies = linkedSetOf<String>()
        val turns = mutableListOf<String>()
        repeat(2) { pass ->
            BankVisitor.entries.forEachIndexed { index, lead ->
                val now = 100_000L * (index + pass * 10)
                turns += bank.due
                bank.due shouldBe lead.cycle
                bank.visitor(lead.actorId, now) shouldBe lead
                bank.begin(bank.due)
                bank.visitor(lead.next.actorId, now) shouldBe lead.next
                bank.reply(Artisan.NINA.id, now, 60) shouldBe null
                val reply = requireNotNull(bank.reply(lead.actorId, now, 60))
                replies += reply
                reply shouldBe (scene.cycles[index].visitorReply ?: scene.actors.getValue(lead.actorId).clickReply)
                bank.pause(coordinator, now, 4_000)
                bank.visitor(lead.actorId, now + 2999) shouldBe lead
                bank.visitor(lead.actorId, now + 3000) shouldBe null
                bank.waitingCue(lead.actorId, now + 3000) shouldBe null
                bank.waitingCue(lead.next.actorId, now + 3000)?.cycle shouldBe lead.next.cycle
                bank.reply(lead.actorId, now + 3000, 60) shouldBe null
                bank.visitor(lead.next.actorId, now + 3000) shouldBe lead.next
                bank.due shouldBe lead.next.cycle
                coordinator.isDue(scene.id, bank.due, now + 3999) shouldBe false
                coordinator.isDue(scene.id, bank.due, now + 4000) shouldBe true
                coordinator.isDue(scene.id, bank.due, now + 90_000) shouldBe true
            }
        }
        turns.take(10).distinct().size shouldBe 10
        turns.take(10) shouldBe turns.drop(10)
        replies.size shouldBe 10
    }

    "a manual start uses its own cast and leaves the next guest in line when the audience leaves" {
        val bank = OriginBankQueue(scene)
        bank.begin("pirate")
        bank.visitor(467, 10) shouldBe BankVisitor.PIRATE
        bank.visitor(468, 10) shouldBe BankVisitor.BAKER
        val reply = bank.reply(468, 10, 60)
        reply shouldBe scene.cycles.last().visitorReply
        bank.pause(OriginSceneCoordinator(), 11, 4000)
        bank.visitor(467, 12) shouldBe null
        bank.stopReply() shouldBe true
        bank.visitor(468, 13) shouldBe BankVisitor.BAKER
        bank.due shouldBe "baker"
        bank.begin(bank.due)
        bank.visitor(467, 5000) shouldBe BankVisitor.PASSBOOK
    }

    "the two-play config from the previous release can finish its round during a rolling upgrade" {
        val old = scene.copy(
            cycles = scene.cycles.take(2).map { play ->
                play.copy(steps = play.steps.map { step ->
                    if (step is OriginSceneStep.Move && step.anchor.startsWith("seat-"))
                        step.copy(anchor = if (step.actorId == 467) "zina-home" else "taya-home")
                    else step
                })
            },
            anchors = scene.anchors.filterKeys { !it.startsWith("seat-") } + mapOf(
                "zina-home" to scene.actors.getValue(467).home, "taya-home" to scene.actors.getValue(468).home,
            ),
        )
        old.validate()
        val bank = OriginBankQueue(old)
        bank.stage.seats shouldBe null
        bank.observe(true) shouldBe null
        bank.begin("ticket")
        bank.visitor(467, 0) shouldBe BankVisitor.PASSBOOK
        bank.pause(OriginSceneCoordinator(), 20, 2000)
        bank.due shouldBe "passbook"
    }

    "reject a broken cast order, a missing personal reply and an accent past the end of its gesture" {
        shouldThrow<IllegalArgumentException> { scene.copy(cycles = scene.cycles.reversed()).validate() }
        val miner = scene.cycles.single { it.id == "miner" }
        fun replace(script: OriginSceneCycle) = scene.copy(cycles = scene.cycles.map { if (it == miner) script else it })
        shouldThrow<IllegalArgumentException> { replace(miner.copy(visitorReply = null)).validate() }
        val step = miner.steps.filterIsInstance<OriginSceneStep.Wait>().single { it.contact != null }
        step.contactTicks shouldBe 12L
        val late = step.copy(contactTicks = step.ticks)
        shouldThrow<IllegalArgumentException> {
            replace(miner.copy(steps = miner.steps.map { if (it == step) late else it })).validate()
        }
    }

    "reject an unpinned cast and a route that would pull the teller away from the service window" {
        val cashier = scene.actors.values.single { it.clickReply == null }
        shouldThrow<IllegalArgumentException> {
            scene.copy(actors = scene.actors + (cashier.id to cashier.copy(uuid = null))).validate()
        }
        shouldThrow<IllegalArgumentException> {
            scene.copy(actors = scene.actors + (cashier.id to cashier.copy(uuid = UUID.randomUUID()))).validate()
        }
        shouldThrow<IllegalArgumentException> { scene.copy(anchors = scene.anchors - "counter").validate() }
        val cycle = scene.cycles.first()
        val steps = cycle.steps.map {
            if (it is OriginSceneStep.Move) it.copy(actorId = cashier.id) else it
        }
        shouldThrow<IllegalArgumentException> { scene.copy(cycles = listOf(cycle.copy(steps = steps)) + scene.cycles.drop(1)).validate() }
    }
})
