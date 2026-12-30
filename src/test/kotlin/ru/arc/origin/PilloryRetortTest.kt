package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.World
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.testing.MockBukkitTestRuntime

class PilloryRetortTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "a skeleton still answers manure that follows a tomato from a second visitor" {
        val at = Location(paper.addSimpleWorld("square"), 0.0, 68.0, 1.0)
        val renderer = mockk<PaperPacketDisplays>(relaxed = true)
        val replies = mutableListOf<Boolean>()
        PilloryImpact(renderer, at, null, { bones, _ -> replies += bones; "Опять?!" }) { item, _ -> item.name }.use { impact ->
            impact.show(PilloryThrow.TOMATO, at)
            repeat(5) { impact.tick() }
            impact.show(PilloryThrow.MANURE, at)
            repeat(25) { impact.tick() }
            replies.size shouldBe 0
            impact.tick()
            replies shouldBe listOf(true)
        }
    }

    "a dunk splash cannot hide the manure hit or immediately cut off the rider's answer" {
        val at = Location(paper.addSimpleWorld("square"), 0.0, 68.0, 1.0)
        val renderer = mockk<PaperPacketDisplays>(relaxed = true)
        val lines = mutableListOf<Component>()
        every { renderer.spawnText(any(), any()) } answers {
            lines += secondArg<Component>()
            mockk<PacketTextDisplay>(relaxed = true)
        }
        val reaction = PilloryImpact(renderer, at, PilloryKind.DUNK, { _, _ -> "Опять?!" }) { _, _ -> "По уши!" }
        reaction.show(PilloryThrow.MANURE, at)
        reaction.retort(at) shouldBe true
        repeat(18) { reaction.tick() }
        reaction.splash()
        lines.size shouldBe 1
        repeat(8) { reaction.tick() }
        lines.size shouldBe 3
        reaction.splash()
        lines.size shouldBe 3
        repeat(20) { reaction.tick() }
        reaction.splash()
        lines.size shouldBe 4
        reaction.close()
    }

    "bank speech leaves lowercase ж open without thinning the rest of the line or changing its text" {
        with(RetortStage(skeleton = false)) {
            val spoken = "Да где ж мой талон?!\nЖду уже час."
            bubble.say(spoken, mouth)
            val labels = mutableListOf<Component>()
            verify(exactly = 2) { renderer.spawnText(anchor, capture(labels)) }
            val text = labels.first()
            val padded = " Да где ж мой талон?! \n Жду уже час. "
            PlainTextComponentSerializer.plainText().serialize(text) shouldBe padded
            text.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.TRUE
            val regular = text.children().filter { it.decoration(TextDecoration.BOLD) == TextDecoration.State.FALSE }
            regular.map { PlainTextComponentSerializer.plainText().serialize(it) } shouldBe listOf("ж", "ж")
            val full = Component.text(padded).decorate(TextDecoration.BOLD)
            DialogTextLayout.naturalWidth(text) shouldBe requireNotNull(DialogTextLayout.naturalWidth(full)) - 1
            bubble.close()
        }
    }

    "a wide Cyrillic line fits one billboard and its tail fades and leaves with it" {
        with(RetortStage(skeleton = false)) {
            bubble.say("Щ".repeat(23), mouth)
            bubble.tick()
            // 23 wide bold glyphs, two spaces and the two edges of the paper.
            verify { body.transformation = match { it.translation.y == .154f && it.scale.x * 242 in 147.99f..148.01f } }
            verify { body.lineWidth = 512 }
            verify { renderer.spawnText(anchor, Component.text("▼", TextColor.color(0xFFF0C5))) }
            verify { tail.backgroundColor = Color.fromARGB(0) }
            verify { tail.transformation = match { it.scale.x == 1.72f && it.scale.y == .85f && it.translation.y == -.021f } }
            verify(exactly = 1) { world.playSound(mouth, any<Sound>(), any<Float>(), any<Float>()) }
            repeat(44) { bubble.tick() }
            verify { tail.transformation = match { it.translation.x == -.10f } }
            for (part in listOf(body, tail)) {
                verify { part.textOpacity = 32.toByte() }
                verify(exactly = 0) { part.remove() }
            }
            bubble.tick()
            bubble.close()
            for (part in listOf(body, tail)) verify(exactly = 1) { part.remove() }
        }
    }

    "a paired monologue stays readable until its own fade while a short answer keeps the original tempo" {
        with(RetortStage(skeleton = true)) {
            val page = PilloryPage("Я, дурак, до сих пор\nжду, что она напишет.", false)
            bubble.say(page.text, mouth, page.ticks)
            repeat(55) { bubble.tick() }
            verify(exactly = 0) { body.remove() }
            verify(exactly = 1) { body.textOpacity = any() }
            repeat(4) { bubble.tick() }
            verify { body.textOpacity = 32.toByte() }
            verify { tail.textOpacity = 32.toByte() }
            bubble.tick()
            for (part in listOf(body, tail)) verify(exactly = 1) { part.remove() }
            verify(exactly = 1) { world.playSound(mouth, Sound.ENTITY_SKELETON_AMBIENT, any<Float>(), any<Float>()) }
        }
    }

    "a stolen skull moves both parts of its two-line reply without replaying the voice" {
        with(RetortStage(skeleton = true)) {
            val moving = PilloryRetort(renderer, anchor, skeleton = true, reclining = false)
            moving.say("Эй, куда\nты меня тащишь?", mouth)
            moving.tick()
            val next = anchor.clone().add(1.0, .35, -.15)
            moving.move(next)
            verify { tail.transformation = match { it.translation.x == -.10f } }
            verify(exactly = 2) { renderer.spawnText(anchor, any()) }
            verify(exactly = 2) { world.playSound(mouth, any<Sound>(), any<Float>(), any<Float>()) }
            moving.close()
            for (part in listOf(body, tail)) {
                verify(exactly = 1) { part.teleport(next) }
                verify(exactly = 1) { part.remove() }
            }
        }
    }

    "replacing a fading skeleton reply restores the same two displays without doubling the voice or rattle" {
        with(RetortStage(skeleton = true)) {
            bubble.say("Я сдох, а вы всё тут?!", mouth)
            repeat(44) { bubble.tick() }
            verify { tail.transformation = match { it.translation.x == -.72f } }
            verify { body.interpolationDuration = 0 }
            verify { body.backgroundColor = Color.fromARGB(88, 224, 242, 241) }
            verify { tail.textOpacity = 88.toByte() }
            bubble.say("Хватит!", mouth)
            repeat(5) { bubble.tick() }
            verify(exactly = 2) { renderer.spawnText(anchor, any()) }
            verify(exactly = 1) { body.text(any()) }
            verify { tail.transformation = match { it.translation.x in -.4f..-.2f } }
            verify { body.transformation = match { it.scale.y == 1.16f && it.translation.y + .3f * it.scale.y < .52f } }
            verify(exactly = 2) { world.playSound(mouth, any<Sound>(), any<Float>(), any<Float>()) }
            verify(exactly = 1) { world.playSound(mouth, Sound.ENTITY_SKELETON_AMBIENT, any<Float>(), any<Float>()) }
            for (part in listOf(body, tail)) {
                verify(exactly = 2) { part.textOpacity = 255.toByte() }
                verify(exactly = 0) { part.remove() }
            }
            bubble.close()
            repeat(46) { bubble.tick() }
            for (part in listOf(body, tail)) verify(exactly = 1) { part.remove() }
        }
    }
})

private class RetortStage(skeleton: Boolean) {
    val world = mockk<World>(relaxed = true)
    val mouth = Location(world, -27.0, 69.5, 1.0)
    val anchor = mouth.clone().add(.0, 1.1, .0)
    val body = mockk<PacketTextDisplay>(relaxed = true)
    val tail = mockk<PacketTextDisplay>(relaxed = true)
    val renderer = mockk<PaperPacketDisplays> {
        every { spawnText(anchor, any()) } returnsMany listOf(body, tail)
    }
    val bubble = PilloryRetort(renderer, anchor, skeleton)
}
