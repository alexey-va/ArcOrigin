package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.World
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.abs

class OriginBankWallGuestTest : StringSpec({
    val feet = JobPoint(-60.64, 78.0625, 12.50)
    val wall = JobPoint(-60.0, feet.y, feet.z)
    val counter = JobPoint(-63.41, 79.0, 14.4)
    fun actor() = OriginBankWallGuest(feet, wall, counter)
    val signs = intArrayOf(-1, 1)

    // Test the actual rotated corners, including the wrist and the top layer of hair.
    fun JobPart.edge() = signs.maxOf { i -> signs.maxOf { j -> signs.maxOf { k ->
        localPoint(width * i / 2, height * j / 2, depth * k / 2).x
    } } }

    "three forehead contacts land on either sampling parity with two clear rebounds and a sag" {
        val guest = actor()
        val head = (0..136).map { tick -> guest.frame(tick).single { it.key == "head" } }
        fun gap(t: Int) = wall.x - head[t].edge()
        for (parity in 0..1) {
            val contact = (parity..136 step 2).filter { abs(gap(it)) < .000001 }
            contact shouldBe listOf(38 + parity, 52 + parity) + (68 + parity..94 step 2)
            for (hit in contact) {
                val part = head[hit]
                check(abs(part.localPoint(.0, part.height / 2, part.depth / 2).x - wall.x) < .000001)
            }
            for (t in listOf(32, 46, 60)) check(gap(t + parity) > .235)
        }
        check(head[68].at.y - head[90].at.y > .05)
        check(abs(head[0].yaw - head[32].yaw) > 1.8)
        check(guest.pose(38).lean > guest.pose(46).lean + .20)
        guest.pose(136) shouldBe guest.pose(0)
        guest.frame(136) shouldBe guest.frame(0)
    }

    "both palms stay planted through the knocks and every boot stays on the carpet" {
        val guest = actor()
        val idle = guest.frame(0)
        check(idle.size <= 28 && idle.map { it.key }.distinct().size == idle.size)
        check(idle.all { it.worldLight && it.block && it.target == null && it.label == null })
        val planted = guest.frame(32).associateBy { it.key }
        for (tick in 0..136) {
            val frame = guest.frame(tick)
            for ((part, original) in frame.zip(idle)) {
                check(part.key == original.key && part.material == original.material)
                check(part.edge() <= wall.x + .000001) { "Wall clip at $tick: ${part.key} ${part.edge()}" }
                if (part.key.endsWith("-boot")) {
                    part shouldBe original
                    check(abs(part.at.y - part.height / 2 - feet.y) < .000001)
                }
                if (tick in 32..100 && part.key.endsWith("-hand")) {
                    check(part.at.near(planted.getValue(part.key).at, .000001))
                    check(abs(part.edge() - wall.x) < .000001 && part.at.z in 12.10..12.90)
                }
            }
        }
    }

    "the current pose survives late arrival and a custom rhythm still ends on the cached idle frame" {
        val guest = OriginBankWallGuest(feet, wall, counter, BankWallRhythm(44, 60, 80, 30))
        val idle = guest.sample(900)
        guest.react(1000)
        for (tick in listOf(44, 60, 80, 110)) {
            val head = guest.sample(1000 + tick).single { it.key == "head" }
            check(abs(head.edge() - wall.x) < .000001)
        }
        check(guest.sample(1152) === idle && guest.sample(2400) === idle)
        shouldThrow<IllegalArgumentException> { BankWallRhythm(second = 40) }
        shouldThrow<IllegalArgumentException> { OriginBankWallGuest(feet, wall.offset(dz = .2), counter) }
        shouldThrow<IllegalArgumentException> { OriginBankWallGuest(feet, wall.offset(dx = .25), counter) }
    }

    "the cashier's audience sees one anchored rig and a reload retires every handle" {
        MockBukkitTestRuntime.open().use {
            val guest = actor()
            val renderer = mockk<PaperPacketDisplays>()
            val world = mockk<World>(relaxed = true)
            val audience = mockk<PacketDisplayAudienceGroup>()
            val display = mockk<PacketBlockDisplay>(relaxed = true)
            every { renderer.spawnBlock(any(), any()) } returns display
            val item = mockk<PacketItemDisplay>(relaxed = true)
            every { renderer.spawnItem(any(), any()) } returns item
            val frame = OriginBankModels.wall(guest.frame(0))
            val count = frame.count { it.block }
            val items = frame.size - count
            val anchor = feet.offset(dy = .95)
            check(items > 0 && frame.size < guest.frame(0).size)
            OriginBankWallDisplay(renderer, world, 2) { audience }.use { model ->
                model.show(null, 0, emptyList())
                model.show(guest, 2, emptyList())
                model.displayCount shouldBe frame.size
                model.show(guest, 4, emptyList())
                verify(exactly = count) { display.transformation = any() }
                guest.react(10)
                for (tick in listOf(48, 56, 78, 146)) model.show(guest, tick, emptyList())
                verify(exactly = count) {
                    renderer.spawnBlock(match { it.jobPoint() == anchor }, any())
                    display.audienceGroup = audience
                }
                verify(exactly = items) {
                    renderer.spawnItem(match { it.jobPoint() == anchor }, any())
                    item.audienceGroup = audience
                }
                verify(exactly = 0) { display.teleport(any()); display.remove(); item.teleport(any()); item.remove() }
                model.show(null, 148, emptyList())
                model.displayCount shouldBe 0
                verify(exactly = count) { display.remove() }
                model.show(actor(), 150, emptyList())
            }
            verify(exactly = items * 2) { item.remove() }
            verify(exactly = count * 2) { display.remove() }
            verify(exactly = 0) { audience.close(); renderer.createAudienceGroup(any()) }
        }
    }
})
