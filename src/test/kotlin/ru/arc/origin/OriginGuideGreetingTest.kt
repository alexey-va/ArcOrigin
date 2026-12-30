package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Display
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime

class OriginGuideGreetingTest : StringSpec({
    "the invitation at the spawn entrance doubles in size with its tail anchored above the world picker" {
        MockBukkitTestRuntime.open().use { runtime ->
            with(GuideStage(runtime)) {
                val newcomer = visitor(11.0, newbie = true)
                step() shouldBe newcomer
                repeat(2) { step() }
                val paper = mutableListOf<Transformation>()
                val tail = mutableListOf<Transformation>()
                verify(exactly = 3) { parts.first().transformation = capture(paper) }
                verify(exactly = 3) { parts.last().transformation = capture(tail) }
                for ((frame, motion) in listOf(.64f, 1f, .96f).withIndex()) {
                    val scale = motion * 2.1f
                    paper[frame].scale.x shouldBe (148f / 140f) * scale
                    paper[frame].scale.y shouldBe paper[frame].scale.x
                    paper[frame].translation.y shouldBe .154f * scale
                    tail[frame].translation.y shouldBe -.021f * scale
                    tail[frame].scale.x shouldBe 1.72f * scale
                    tail[frame].scale.y shouldBe .85f * scale
                }
                guide.close()
            }
        }
    }

    "the first group shares a wave facing the newcomer and the next arrival still gets a private invitation" {
        MockBukkitTestRuntime.open().use { runtime ->
            with(GuideStage(runtime)) {
                val regular = visitor(3.0)
                val newcomer = visitor(10.0, newbie = true)
                val waiting = visitor(4.0, admitted = false)
                step() shouldBe newcomer
                lines shouldBe listOf(" Привет! В какой мир? ", "▼")
                val first = gates.single()
                first(regular) shouldBe true
                first(newcomer) shouldBe true
                first(waiting) shouldBe false
                guide.dismiss(regular)
                first(regular) shouldBe false
                first(newcomer) shouldBe true
                admitted += waiting
                repeat(29) { step() shouldBe null }
                guide.displayCount shouldBe 2
                step() shouldBe null
                guide.displayCount shouldBe 0
                first(newcomer) shouldBe false
                step() shouldBe null
                step() shouldBe waiting
                gates.size shouldBe 2
                gates.last()(waiting) shouldBe true
                gates.last()(newcomer) shouldBe false
                gates.last()(regular) shouldBe false
                guide.forget(waiting)
                guide.displayCount shouldBe 0
                audience -= waiting
                repeat(87) { step() shouldBe null }
                step() shouldBe newcomer
                repeat(200) { step() shouldBe null }
                lines.size shouldBe 4
                guide.close()
                for (part in parts) verify(exactly = 1) { part.remove() }
                for (group in groups) verify(exactly = 1) { group.close() }
            }
        }
    }

    "occlusion, tracking loss, vanish and spectator mode cannot attract a wave or retain a bubble" {
        MockBukkitTestRuntime.open().use { runtime ->
            with(GuideStage(runtime)) {
                val player = visitor(4.0)
                every { player.gameMode } returns GameMode.SPECTATOR
                step() shouldBe null
                every { player.gameMode } returns GameMode.SURVIVAL
                every { player.getMetadata("vanished") } returns listOf(mockk { every { asBoolean() } returns true })
                step() shouldBe null
                every { player.getMetadata("vanished") } returns emptyList()
                every { actor.isTrackedBy(player) } returns false
                step() shouldBe null
                every { actor.isTrackedBy(player) } returns true
                every { player.hasLineOfSight(actor) } returns false
                step() shouldBe null
                lines shouldBe emptyList()
                every { player.hasLineOfSight(actor) } returns true
                step(available = false) shouldBe null
                step() shouldBe player
                every { player.hasLineOfSight(actor) } returns false
                step() shouldBe null
                guide.displayCount shouldBe 0
                gates.single()(player) shouldBe false
                repeat(34) { step() shouldBe null }
                every { player.hasLineOfSight(actor) } returns true
                step() shouldBe player
                guide.close()
                gates.last()(player) shouldBe false
                for (part in parts) verify(exactly = 1) { part.remove() }
            }
        }
    }
})

private class GuideStage(runtime: MockBukkitTestRuntime) {
    val world = runtime.addSimpleWorld(GUILD_WORLD)
    val actor = mockk<LivingEntity>()
    val audience = mutableSetOf<Player>()
    val admitted = mutableSetOf<Player>()
    val guide = OriginGuideGreeting { it in admitted }
    val lines = mutableListOf<String>()
    val gates = mutableListOf<(Player) -> Boolean>()
    val groups = mutableListOf<PacketDisplayAudienceGroup>()
    val parts = mutableListOf<PacketTextDisplay>()
    private val renderer = mockk<PaperPacketDisplays>()
    private val settings = GuideGreetingSettings()
    private val at = Location(world, 9.3, 70.0, -4.2)
    private var readyAt = 0
    private var tick = 0

    init {
        every { renderer.createAudienceGroup(any()) } answers {
            gates.add(firstArg())
            mockk<PacketDisplayAudienceGroup>(relaxed = true).also { groups += it }
        }
        every { renderer.spawnText(any(), any()) } answers {
            firstArg<Location>() shouldBe at.clone().add(.0, 4.18, .0)
            lines += PlainTextComponentSerializer.plainText().serialize(secondArg<Component>())
            mockk<PacketTextDisplay>(relaxed = true).also { parts += it }
        }
    }

    fun visitor(distance: Double, newbie: Boolean = false, admitted: Boolean = true): Player {
        val player = mockk<Player>(relaxed = true)
        every { actor.isTrackedBy(player) } returns true
        every { player.hasLineOfSight(actor) } returns true
        every { player.isOnline } returns true
        every { player.world } returns world
        every { player.gameMode } returns GameMode.SURVIVAL
        every { player.location } answers { at.clone().add(.0, .0, distance) }
        every { player.hasPermission("group.newbie") } returns newbie
        if (admitted) this.admitted += player
        audience += player
        return player
    }

    fun step(available: Boolean = true): Player? {
        tick += OriginArtisan.FRAME
        guide.advance()
        val target = guide.scan(actor, at, audience, null, available && tick >= readyAt, settings)
        if (target != null) readyAt = tick + settings.cooldownTicks
        guide.show(renderer, at.jobPoint(), world, settings)
        if (target != null && guide.displayCount > 0) {
            for (part in parts.takeLast(2)) verify {
                part.audienceGroup = groups.last()
                part.billboard = Display.Billboard.CENTER
            }
        }
        return target
    }
}
