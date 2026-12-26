package ru.arc.origin

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.PacketEventsAPI
import com.github.retrooper.packetevents.manager.server.ServerManager
import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerClearTitles
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleText
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleTimes
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.title.Title
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.paper.testing.MockBukkitTestRuntime

class FairMugHitTest : StringSpec({
    "without PacketEvents only the online thrower hears the normal firearm hit cue" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>(relaxed = true)
            val eye = Location(world, 1.0, 71.62, 3.0)
            val owner = mockk<Player>(relaxed = true)
            every { owner.eyeLocation } returns eye
            every { owner.isOnline } returns false
            val hit = FairMugHit()
            hit.show(owner)
            every { owner.isOnline } returns true
            hit.show(owner)
            hit.close()
            hit.show(owner)
            verify(exactly = 1) {
                owner.playSound(eye, Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, .64f, 1.65f)
            }
            verify(exactly = 0) {
                world.playSound(any<Location>(), any<Sound>(), any<SoundCategory>(), any(), any())
                owner.showTitle(any<Title>())
                owner.clearTitle()
                owner.sendActionBar(any<Component>())
            }
        }
    }

    "the cross uses the pack's normal hit sprite and fades in four client ticks without a delayed clear" {
        withMugTitles {
            slot.times(7, 42, 8)
            slot.flash(0)
            times(0) shouldBe listOf(0, 3, 1)
            val text = (packets[1] as WrapperPlayServerSetTitleText).title as TextComponent
            text.content() shouldBe "×"
            text.font()?.asString() shouldBe "arc:hit_marker"
            text.shadowColor() shouldBe ShadowColor.none()
            text.color()?.value() shouldBe 0xFFFFFF
            text.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.FALSE
            text.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            advance(100)
            packets.size shouldBe 2
            slot.title()
            times(2) shouldBe listOf(7, 42, 8)
            slot.release()
            packets.size shouldBe 3
        }
    }

    "a pending subtitle and a visible banner take priority, including latency grace" {
        withMugTitles {
            slot.times(0, 20, 0)
            slot.subtitle(Component.text("Next"))
            advance(100)
            slot.flash(0)
            slot.title()
            advance(19)
            slot.flash(0)
            advance(7)
            slot.flash(1_000)
            packets.size shouldBe 0
            advance(1)
            slot.flash(1_000)
            packets.size shouldBe 2
        }
    }

    "a fresh complete duration preempts a cross and never receives the old clock" {
        withMugTitles {
            slot.times(2, 15, 3)
            slot.flash(0)
            slot.times(7, 42, 8)
            (packets[2] as WrapperPlayServerClearTitles).reset shouldBe false
            slot.title()
            slot.flash(0)
            slot.release()
            packets.size shouldBe 3
            slot.clear()
            slot.flash(0)
            advance(10)
            slot.title()
            times(5) shouldBe listOf(7, 42, 8)
            packets.size shouldBe 6
        }
    }

    "a new subtitle or partial timing preempts only our own glyph before the incoming packet" {
        withMugTitles {
            slot.times(2, 15, 3)
            slot.flash(0)
            slot.times(-1, 21, -1)
            (packets[2] as WrapperPlayServerClearTitles).reset shouldBe false
            times(3) shouldBe listOf(2, 15, 3)
            slot.flash(0)
            slot.subtitle(Component.text("Ready"))
            (packets[6] as WrapperPlayServerClearTitles).reset shouldBe false
            times(7) shouldBe listOf(2, 21, 3)
            slot.flash(0)
            slot.title()
            slot.release()
            packets.size shouldBe 8
        }
    }

    "a fresh connection inherits neither the old banner nor its durations" {
        withMugTitles {
            slot.times(2, 15, 3)
            slot.title()
            slot.flash(0)
            val rejoined = FairMugHitSlot(packets::add) { 0L }
            rejoined.flash(0)
            rejoined.release()
            rejoined.release()
            times(3) shouldBe listOf(10, 70, 20)
            packets.size shouldBe 4
        }
    }
})

private class MugTitles {
    val packets = mutableListOf<PacketWrapper<*>>()
    private var now = -1_000_000_000L
    val slot = FairMugHitSlot(packets::add) { now }
    fun advance(ticks: Int) { now += ticks * 50_000_000L }
    fun times(index: Int) = (packets[index] as WrapperPlayServerSetTitleTimes).run {
        listOf(fadeInTicks, stayTicks, fadeOutTicks)
    }
}

private fun withMugTitles(check: MugTitles.() -> Unit) {
    val previous = PacketEvents.getAPI()
    val api = mockk<PacketEventsAPI<Any>>(relaxed = true)
    every { api.serverManager } returns ServerManager { ServerVersion.V_26_1_2 }
    try {
        PacketEvents.setAPI(api)
        MugTitles().check()
    } finally {
        PacketEvents.setAPI(previous)
    }
}
