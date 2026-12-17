package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.MainHand
import org.bukkit.util.BoundingBox
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs

class FairTavernTest : StringSpec({
    val a = UUID(1, 1)
    val b = UUID(2, 2)
    val base = Location(null, -5.0, 71.0, 52.43, 180f, 0f)

    "two full tankards touch their mats on the existing barrel tops and empty independently" {
        val full = FairTavernModel.tray(base)
        val leftTaken = FairTavernModel.tray(base, left = false)
        val empty = FairTavernModel.tray(base, left = false, right = false)
        full.map { it.key }.distinct().size shouldBe full.size
        full.all { it.at.x - it.width / 2 >= -6 && it.at.x + it.width / 2 <= -4 &&
            it.at.z - it.depth / 2 >= 52 && it.at.z + it.depth / 2 <= 53 } shouldBe true
        (abs(full.minOf { it.at.y - it.height / 2 } - base.y) < 1e-8) shouldBe true
        for (i in listOf(-1, 1)) {
            val mat = full.single { it.key == "mat$i" }
            val foot = full.single { it.key == "mug$i-foot" }
            (abs(foot.at.y - foot.height / 2 - mat.at.y - mat.height / 2) < 1e-8) shouldBe true
            (abs(foot.at.x - mat.at.x) < 1e-8) shouldBe true
        }
        leftTaken shouldBe full.filterNot { it.key.startsWith("mug-1-") }
        leftTaken.any { it.glow == OriginJobFocus.NEXT } shouldBe true
        empty.none { it.glow != null } shouldBe true
        empty.size + 2 * FairTavernModel.mug().size shouldBe full.size
    }

    "short and long arcs arrive intact before clay shatters and foam spreads at the point of contact" {
        val palm = JobPoint(-4.3, 70.84, 51.0)
        for (distance in listOf(.5, 6.0, 11.0)) {
            val target = palm.offset(.0, .78, -distance)
            val flight = FairTavernFlight(palm, target)
            val last = flight.hitTick - 1
            flight.center(0) shouldBe palm
            flight.center(last) shouldBe target
            (flight.center(last / 2).y > palm.y + .39) shouldBe true
            for (age in 0..last) {
                val frame = flight.frame(age)
                frame.map { it.key } shouldBe FairTavernModel.mug().map { it.key }
                frame.single { it.key == "clay" }.at shouldBe flight.center(age)
                frame.all { it.glow == null } shouldBe true
            }
            val chips = flight.frame(flight.hitTick)
            chips.all { it.key.startsWith("chip") && it.at.near(target, .15) } shouldBe true
            chips.map { it.material }.toSet() shouldBe setOf(Material.ORANGE_TERRACOTTA, Material.SNOW_BLOCK)
            flight.frame(flight.hitTick + 9).isNotEmpty() shouldBe true
            flight.frame(flight.hitTick + 10).isEmpty() shouldBe true
        }
    }

    "a table intercepts the low part of a throw and cancels its original player contact" {
        val flight = FairTavernFlight(JobPoint(.0, .84, .0), JobPoint(.0, 1.62, 9.0))
        val rim = JobPoint(.0, 1.0, .26)
        flight.stop(1, rim)
        flight.blocked shouldBe true
        flight.hitTick shouldBe 2
        flight.frame(1).single { it.key == "clay" }.at shouldBe rim
        flight.frame(2).all { it.at.near(rim, .15) } shouldBe true
    }

    "two distinct throwers start one bounded chase, switching targets and forgetting leavers" {
        val brawl = FairTavernBrawl()
        brawl.smash(a, 2) shouldBe false
        brawl.smash(a, 12) shouldBe false
        brawl.broom(13) shouldBe .0
        brawl.tick(171) { true }
        brawl.smash(b, 171) shouldBe true
        brawl.target(172) shouldBe a
        brawl.broom(179) shouldBe 1.0
        brawl.smash(a, 180) shouldBe false
        brawl.target(207) shouldBe b
        brawl.tick(208) { it != b }
        brawl.target(208) shouldBe a
        brawl.tick(311) { true }
        brawl.target(311) shouldBe null
        brawl.broom(311) shouldBe .0
        brawl.smash(a, 320) shouldBe false
        brawl.smash(b, 321) shouldBe false
        brawl.target(322) shouldBe null
    }

    "an old smash or an empty room cannot recruit someone into the next fight" {
        val brawl = FairTavernBrawl()
        brawl.smash(a, 1) shouldBe false
        brawl.tick(161) { true }
        brawl.smash(b, 161) shouldBe false
        brawl.smash(a, 162) shouldBe true
        brawl.tick(175) { false }
        brawl.target(175) shouldBe null
        brawl.broom(175) shouldBe .0
    }

    "the host plants a boot, lifts the broom at the fist and sweeps across the runner without crossing the floor" {
        val feet = Location(null, .0, .0, .0)
        val idle = FairTavernModel.keeper(feet)
        idle.none { it.key == "bristles" } shouldBe true
        val stand = FairTavernModel.keeper(feet, broom = 1.0)
        val bristles = stand.single { it.key == "bristles" }
        for (i in 0..20) {
            val frame = FairTavernModel.keeper(feet, i * PI / 5, .82, 1.0, i / 20.0)
            frame.map { it.key } shouldBe stand.map { it.key }
            (frame.size <= 32) shouldBe true
            (abs(frame.filter { it.key.startsWith("boot") }.minOf { it.at.y - it.height / 2 }) < 1e-8) shouldBe true
            val fist = frame.single { it.key == "fist1" }
            val stick = frame.single { it.key == "stick" }
            ((stick.at - fist.at).let { abs(it.dot(it) - .125 * .125) } < 1e-8) shouldBe true
        }
        val hit = FairTavernModel.keeper(feet, broom = 1.0, sweep = 1.0).single { it.key == "bristles" }
        (bristles.at.x - hit.at.x > 1.0 && hit.at.z > .95 && hit.at.y > .85) shouldBe true
        (FairTavernModel.foam.minOf { it.at.y - it.height / 2 } > .29) shouldBe true
    }

    "pickup, release and contact have distinct effects and leaving the yard ends both props" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val world = mockk<World>(relaxed = true)
                val renderer = mockk<PaperPacketDisplays>()
                val block = mockk<PacketBlockDisplay>(relaxed = true)
                every { renderer.spawnBlock(any(), any()) } returns block
                val fair = mockk<FairPlay>(relaxUnitFun = true)
                every { fair.renderer } returns renderer
                every { fair.free(any()) } returns true
                fun guest(id: UUID, z: Double): Player {
                    val pos = Location(world, -5.0, 70.0, z, 180f, 0f)
                    return mockk<Player>(relaxed = true) {
                        every { uniqueId } returns id
                        every { getWorld() } returns pos.world!!
                        every { location } answers { pos.clone() }
                        every { eyeLocation } answers { pos.clone().add(.0, 1.62, .0) }
                        every { boundingBox } answers { BoundingBox(-5.3, 70.0, z - .3, -4.7, 71.8, z + .3) }
                        every { canSee(any<Player>()) } returns true
                        every { isOnline } returns true
                        every { mainHand } returns MainHand.RIGHT
                        every { bodyYaw } returns 180f
                        every { height } returns 1.8
                        every { pose } returns Pose.STANDING
                        every { getAttribute(Attribute.SCALE) } returns null
                    }
                }
                val thrower = guest(a, 50.5)
                val other = guest(b, 47.5)
                val guests = listOf(thrower, other)
                every { world.players } returns guests
                every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
                FairTavern(fair, base.clone().apply { this.world = world }).use { act ->
                    val spot = act.targets(thrower).first()
                    act.click(thrower, spot.key)
                    act.click(other, spot.key)
                    act.owns(a) shouldBe true
                    act.owns(b) shouldBe false
                    act.targets(other).size shouldBe 1
                    act.click(thrower, "")
                    act.owns(a) shouldBe false
                    verify(exactly = 1) { fair.drop(a) }
                    for (t in 1..5) act.tick(t, guests)
                    verify(exactly = 0) { block.attachTo(other) }
                    act.tick(6, guests)
                    verify(exactly = FairTavernModel.foam.size) { block.hideFrom(b) }
                    verify(exactly = FairTavernModel.foam.size) { block.attachTo(other) }
                    verify(exactly = 1) { fair.say(any(), any(), false, any()) }
                    for (t in 7..24) act.tick(t, guests)
                    act.targets(thrower).size shouldBe 2
                    act.click(other, spot.key)
                    act.tick(25, emptyList())
                    act.owns(b) shouldBe false
                    verify(exactly = 1) { fair.drop(b) }
                    verify(exactly = 0) { other.damage(any<Double>()) }
                }
            }
        }
    }
})
