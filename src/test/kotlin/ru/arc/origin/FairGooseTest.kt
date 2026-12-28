package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.RayTraceResult
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class FairGooseTest : StringSpec({
    val at = Location(null, -24.38, 67.0, -4.18, -90f, 0f)
    val lap = FairGoosePose.LAP

    "the bill picks up the original face exactly once, leaving the other stains and targets behind" {
        for (yaw in listOf(-90f, 0f, 37f, 180f)) {
            val feet = at.clone().apply { this.yaw = yaw }
            val pivot = PilloryRelic.pivot(feet)
            val intact = PilloryRelic.frame(feet, 0, PilloryThrow.entries).associateBy { it.key }
            val body = PilloryRelic.frame(feet, 0, PilloryThrow.entries, withSkull = false).associateBy { it.key }
            body["stain0"] shouldBe null
            body["stain1"] shouldBe intact.getValue("stain1")
            for (p in listOf(0, lap)) {
                val pose = FairGoosePose(feet, p)
                pose.grip.jobPoint().near(pivot.jobPoint(), 1e-8) shouldBe true
                for (part in pose.skull()) {
                    body[part.key] shouldBe null
                    part.at.near(intact.getValue(part.key).at, 1e-7) shouldBe true
                }
            }
            val above = pivot.jobPoint().offset(dy = .14)
            val origin = above.offset(4 * feet.direction.x, .0, 4 * feet.direction.z)
            (PilloryRelic.hit(feet, origin, above - origin, 6.0) != null) shouldBe true
            PilloryRelic.hit(feet, origin, above - origin, 6.0, withSkull = false) shouldBe null
            val rib = body.getValue("rib1").at
            (PilloryRelic.hit(feet, origin, rib - origin, 6.0, withSkull = false) != null) shouldBe true
        }
    }

    "the full lap keeps one web on the path, the skull in reach and a fallen jaw above the ground" {
        val poses = (0..lap).map { FairGoosePose(at, it) }
        val keys = poses.first().frame().map { it.key }
        keys.distinct().size shouldBe keys.size
        for (pose in poses) {
            val parts = pose.frame()
            (parts + pose.skull()).all { it.worldLight } shouldBe true
            parts.map { it.key } shouldBe keys
            val foot = parts.filter { it.key.startsWith("web") }.minOf { it.at.y - it.height / 2 }
            (foot - at.y in .0.. .003) shouldBe true
            (pose.feet.x in -23.5..-18.5 && pose.feet.z in -10.5..6.0) shouldBe true
            if (pose.feet.z > -.4) (pose.feet.x <= -20.6) shouldBe true
            val drop = pose.landing(at)
            (drop.x > -23.7) shouldBe true
            val jaw = PilloryRelic.detached(drop).single { it.key == "jaw" }
            val bottom = jaw.at.y - (abs(sin(jaw.pitch)) * jaw.depth + abs(cos(jaw.pitch)) * jaw.height) / 2
            (bottom - at.y in .0.. .01) shouldBe true
        }
        poses.zipWithNext().all { (a, b) ->
            a.feet.jobPoint().near(b.feet.jobPoint(), .144) && a.grip.jobPoint().near(b.grip.jobPoint(), .34)
        } shouldBe true
    }

    "a tomato reaches the interpolated bird and skull but not a wall, a nearer target or clear sky" {
        val pose = FairGoosePose(at, 95)
        val before = FairGoosePose(at, 93)
        val parts = pose.frame() + pose.skull()
        val last = before.frame() + before.skull()
        val eye = pose.feet.jobPoint().offset(6.0, 1.62)
        for (key in listOf("wing1", "crown", "bill", "jaw", "skull")) {
            val aim = last.single { it.key == key }.at - eye
            val hit = checkNotNull(fairGooseHit(parts, last, eye, aim, 8.0))
            (hit in 5.0..7.0) shouldBe true
            fairGooseHit(parts, last, eye, aim, hit - .01) shouldBe null
        }
        fairGooseHit(parts, last, eye, JobPoint(-1.0, .1, .0), 8.0) shouldBe null
        fairGooseHit(parts, last, eye, JobPoint(.0, .0, .0), 8.0) shouldBe null
    }

    "a pass leaves the hand, rises and settles into the actual socket without moving either anchor" {
        val from = at.clone().add(5.0, .84, 1.0)
        val to = PilloryRelic.pivot(at)
        val arc = FairGooseToss(from.clone(), to.clone(), 10, .55)
        arc.center(0).jobPoint() shouldBe from.jobPoint()
        (arc.center(5).y > maxOf(from.y, to.y) + .4) shouldBe true
        arc.center(10).jobPoint().near(to.jobPoint(), 1e-8) shouldBe true
        arc.frame(0) shouldBe PilloryRelic.detached(from)
    }

    "one pickup survives duplicate input, a pass reaches a friend and a prisoner immediately recalls it" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val world = mockk<World>(relaxed = true)
                val feet = at.clone().also { it.world = world }
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val title = mockk<PacketTextDisplay>(relaxed = true)
                every { renderer.spawnText(any(), any()) } returns title
                every { renderer.spawnBlock(any(), any()) } returns mockk<PacketBlockDisplay>(relaxed = true)
                val relic = PilloryRelicScene(renderer, feet, mockk(relaxed = true), emptyList(),
                    PilloryDisplayFixture(renderer, feet.clone().add(.0, 1.0, .0), 2.0, 1))
                relic.open("addscoren")
                val fair = mockk<FairPlay>(relaxed = true)
                every { fair.renderer } returns renderer
                every { fair.free(any()) } returns true
                val player = mockk<Player>(relaxed = true)
                val friend = mockk<Player>(relaxed = true)
                val id = UUID.randomUUID()
                val catcher = UUID.randomUUID()
                every { player.uniqueId } returns id
                every { player.world } returns world
                every { player.location } answers { feet.clone().add(2.0, .0, .0) }
                every { player.eyeLocation } answers { player.location.add(.0, 1.62, .0) }
                every { player.canSee(friend) } returns true
                every { friend.uniqueId } returns catcher
                every { friend.world } returns world
                every { friend.isOnline } returns true
                every { friend.location } answers { feet.clone().add(5.0, .0, .0) }
                every { friend.boundingBox } answers { BoundingBox.of(friend.location.add(.0, .9, .0), .3, .9, .3) }
                every { world.getNearbyPlayers(any<Location>(), 8.0) } returns listOf(friend)
                every { world.rayTraceBlocks(any(), any(), any(), FluidCollisionMode.NEVER, true) } returns null
                var goose = FairGoose(fair, feet, relic)
                var t = 0
                fun ticks(n: Int) = repeat(n) { goose.tick(++t, listOf(player, friend)) }
                ticks(190)
                goose.headAway shouldBe true
                relic.borrowHead { error("second owner") } shouldBe false
                val contact = goose.onTomato()
                ticks(7)
                goose.targets(player).isEmpty() shouldBe true
                contact()
                ticks(7)
                goose.targets(player).isEmpty() shouldBe true
                ticks(1)
                goose.targets(player).single().key shouldBe "skull"
                repeat(2) { goose.click(player, "skull") }
                goose.owns(id) shouldBe true
                verify(exactly = 1) { fair.carry(player, any<List<JobPart>>()) }
                goose.click(player, "")
                goose.owns(id) shouldBe false
                ticks(5)
                goose.owns(catcher) shouldBe false
                ticks(1)
                goose.owns(catcher) shouldBe true
                verify(exactly = 1) { fair.carry(friend, any<List<JobPart>>()) }
                relic.muted = true
                goose.headAway shouldBe false
                goose.owns(catcher) shouldBe false
                contact()
                ticks(10)
                goose.targets(player).isEmpty() shouldBe true
                verify(exactly = 1) { fair.drop(id) }
                verify(exactly = 1) { fair.drop(catcher) }
                verify(exactly = 0) { title.isVisibleByDefault = true }
                relic.muted = false
                verify(exactly = 1) { title.isVisibleByDefault = true }
                goose.close()

                fun passAgain() {
                    goose = FairGoose(fair, feet, relic)
                    ticks(190)
                    goose.onTomato()()
                    ticks(8)
                    goose.click(player, "skull")
                    goose.click(player, "")
                    ticks(5)
                    goose.headAway shouldBe true
                }
                passAgain()
                goose.tick(++t, listOf(friend)) // The thrower has left the world.
                goose.headAway shouldBe false
                goose.close()

                passAgain()
                every { fair.free(friend) } returns false // Another workstation claimed the catcher.
                ticks(1)
                goose.owns(catcher) shouldBe false
                goose.close()

                every { fair.free(friend) } returns true
                passAgain()
                val wall = RayTraceResult(friend.location.toVector())
                every { world.rayTraceBlocks(any(), any(), any(), FluidCollisionMode.NEVER, true) } returns wall
                ticks(1)
                goose.owns(catcher) shouldBe false
                verify(exactly = 1) { fair.carry(friend, any<List<JobPart>>()) }
                verify(exactly = 1) { fair.drop(catcher) }
                goose.close()
                relic.close()
            }
        }
    }
})
