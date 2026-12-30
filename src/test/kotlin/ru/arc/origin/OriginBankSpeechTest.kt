package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Color
import org.bukkit.Location
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketDisplayPoseGroup
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs

class OriginBankSpeechTest : StringSpec({
    val feet = JobPoint(-63.5, 78.0625, 13.5)
    val rest = ScribePose(feet, .0, feet.offset(dy = 1.65, dz = 2.0), strideWeight = .0)
    val bow = rest.copy(lean = .4, crouch = .15, look = feet.offset(.0, .8, 1.0))
    val layout = BankBubbleLayout()
    fun figure(actor: BankVisitor, pose: ScribePose) =
        scribeActorFrame(actor.actorId, pose, bankVisitor = actor.cycle)

    "the two Citizens slots give all ten heads their own clearance, even when seated and leaning" {
        val seat = feet.offset(.0, .4375, -.75)
        val stage = BankStage(seat, feet, feet, feet, feet)
        for (actor in BankVisitor.entries) {
            val standing = bankFrame(actor.actorId, rest, BankCue(actor.cycle, "idle", 0, stage), null)
            for (pose in listOf(rest, bow, bankSeatFrame(actor, seat, .0, standing, 1.0).pose)) {
                val parts = figure(actor, pose)
                val head = parts.single { it.key == "head" }
                val tail = bankSpeechAnchor(actor.actorId, parts, emptyList(), pose.feet, layout)
                tail.x shouldBe head.at.x
                tail.z shouldBe head.at.z
                val top = parts.filter { it.key == "head" || it.key.startsWith("costume-") }.maxOf { it.crownTop() }
                check(abs(tail.y - top - .075) < .00001) { "$actor $pose $tail $top" }
                if (actor == BankVisitor.TICKET) check(tail.y < feet.y + 2.1)
            }
        }
    }

    "Nina keeps her name below the tail when she bends over a book" {
        val id = Artisan.NINA.id
        val parts = scribeActorFrame(id, bow)
        val tail = bankSpeechAnchor(id, parts, emptyList(), feet, layout)
        check(abs(tail.y - feet.y - 2.335) < .00001)
        check(tail.z > feet.z + .25)
    }

    "the raised sword and pick clear the paper without lifting a resting visitor's line" {
        for (actor in listOf(BankVisitor.GUARD, BankVisitor.MINER)) {
            val parts = figure(actor, rest)
            val grip = feet.offset(-.48, 1.78, .18)
            fun anchor(prop: JobPart) = bankSpeechAnchor(actor.actorId, parts, listOf(prop), feet, layout)
            val high = bankHandProp(actor, grip, rest.yaw, Math.PI / 2)
            val tip = high.localPoint(high.width / 2, high.height / 2, .0)
            val raised = anchor(high)
            check(raised.y + .154 * .96 * layout.scale > tip.y)
            val low = bankHandProp(actor, grip.offset(dy = -.7), rest.yaw, .0)
            anchor(low) shouldBe bankSpeechAnchor(actor.actorId, parts, emptyList(), feet, layout)
            check(raised.y > anchor(low).y + .2)
        }
    }

    "paper and tail track tiny steps every tick and fade together on the scene clock" {
        MockBukkitTestRuntime.open().use { runtime ->
            val world = runtime.addSimpleWorld(GUILD_WORLD)
            val renderer = mockk<PaperPacketDisplays>()
            val audience = mockk<PacketDisplayAudienceGroup>(relaxed = true)
            val pair = mockk<PacketDisplayPoseGroup>()
            every { renderer.createPoseGroup() } returns pair
            val parts = mutableListOf<PacketTextDisplay>()
            val positions = mutableListOf<Location>()
            val texts = mutableListOf<String>()
            every { renderer.spawnText(any(), any()) } answers {
                positions.add(firstArg())
                texts += PlainTextComponentSerializer.plainText().serialize(secondArg<Component>())
                mockk<PacketTextDisplay>(relaxed = true).also { parts += it }
            }
            val actor = BankVisitor.TICKET
            val speech = OriginBankSpeech(actor.actorId, renderer, world) { audience }
            val line = BankSpeechLine(UUID.randomUUID(), "А это тебе что?!", 42, 0, layout)
            speech.follow(figure(actor, rest), emptyList(), feet)
            speech.tick(line, 6)
            positions.size shouldBe 2
            positions.first() shouldBe positions.last()
            check(positions.first().y - feet.y in 1.97..2.0)
            texts shouldBe listOf(" А это тебе что?! ", "▼")
            for (tick in 7..10) {
                speech.follow(figure(actor, rest), emptyList(), feet)
                speech.tick(line, tick)
            }
            for (part in parts) {
                verify(exactly = 1) { part.audienceGroup = audience }
                verify(exactly = 1) { part.poseGroup = pair }
                verify(exactly = 1) { part.pauseWhenNotObserved = false }
                verify(exactly = 1) { part.teleportDuration = 2 }
                verify(exactly = 0) { part.teleport(any()) }
                verify(exactly = 0) { part.text(any()) }
            }
            for (tick in 11..18) {
                val dx = (tick - 10) * .004
                val pose = rest.copy(feet = feet.offset(dx = dx), look = rest.look.offset(dx = dx))
                speech.follow(figure(actor, pose), emptyList(), pose.feet)
                speech.tick(line, tick)
            }
            val traces = parts.map { part ->
                val trace = mutableListOf<Location>()
                verify(exactly = 8) { part.teleport(capture(trace)) }
                trace.forEachIndexed { index, at ->
                    check(abs(at.x - positions.first().x - (index + 1) * .004) < .000001)
                }
                verify(exactly = 1) { part.transformation = any() }
                verify(exactly = 1) { part.interpolationDuration = 0 }
                trace
            }
            traces.first() shouldBe traces.last()
            speech.follow(figure(actor, bow), emptyList(), feet)
            speech.tick(line, 19)
            speech.tick(line, 20)
            for (part in parts) verify(exactly = 1) { part.teleport(match { it.z > feet.z + .25 }) }
            val reply = BankSpeechLine(UUID.randomUUID(), "Мой талон!\nГде он?!", 40, 21, layout)
            for (tick in 21..60) {
                speech.tick(reply, tick)
                speech.displayCount shouldBe 2
            }
            val levels = listOf(32, 88, 144, 200, 255, 200, 144, 88, 32)
            for (part in parts) {
                val opacity = mutableListOf<Byte>()
                verify(exactly = levels.size) { part.textOpacity = capture(opacity) }
                opacity.map { it.toInt() and 255 } shouldBe levels
                verify(exactly = 2) { part.transformation = any() }
            }
            val backgrounds = mutableListOf<Color>()
            verify(exactly = levels.size) { parts.first().backgroundColor = capture(backgrounds) }
            backgrounds.map { it.alpha } shouldBe levels
            verify(exactly = 1) { parts.first().text(any()) }
            verify(exactly = 0) { parts.last().text(any()) }
            speech.tick(reply, 61)
            speech.displayCount shouldBe 0
            speech.tick(reply, 62)
            speech.close()
            speech.displayCount shouldBe 0
            parts.size shouldBe 2
            for (part in parts) verify(exactly = 1) { part.remove() }
            verify(exactly = 0) { audience.close() }
        }
    }
})
