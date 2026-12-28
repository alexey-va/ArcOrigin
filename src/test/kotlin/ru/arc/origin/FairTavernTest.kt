package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.MainHand
import org.bukkit.util.BoundingBox
import org.joml.Vector3f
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

    "flight starts at the visible hand in camera space, including steep aim and a close wall" {
        for (yaw in listOf(0f, 53f, -116f)) for (pitch in listOf(-72f, 0f, 56f)) {
            val eye = Location(null, -5.0, 71.62, 49.0, yaw, pitch)
            val front = eye.direction
            val right = eye.clone().apply { this.yaw += 90f; this.pitch = 0f }.direction
            val up = eye.clone().apply { this.pitch -= 90f }.direction
            for (side in listOf(false, true)) {
                val expected = eye.clone().add(front.clone().multiply(.94))
                    .add(right.clone().multiply(if (side) .43 else -.43)).subtract(up.clone().multiply(.30))
                val from = FairTavernModel.release(eye, side, 7.0)
                from.near(expected.jobPoint(), 1e-6) shouldBe true
                FairTavernModel.release(eye, side, .4).near(eye.jobPoint(), .39) shouldBe true
            }
        }
    }

    "the ray hits only visible parts of the current keeper even beyond normal interaction range" {
        val feet = Location(null, -3.5, 70.0, 51.5, 180f, 0f)
        for (yaw in listOf(180f, 115f, -30f)) {
            val parts = FairTavernModel.keeper(feet.apply { this.yaw = yaw })
            check(parts.all { it.worldLight })
            for (key in listOf("head", "cap", "fist1", "boot-1", "belt")) {
                val part = parts.single { it.key == key }
                val eye = Location(null, part.at.x, part.at.y, 43.0)
                val depth = checkNotNull(FairTavernModel.hit(parts, eye, 11.0))
                FairTavernModel.hit(parts, eye, depth - .01) shouldBe null
                val at = eye.clone().add(eye.direction.multiply(depth)).jobPoint()
                FairTavernModel.touches(parts, at) shouldBe true
                FairTavernModel.touches(parts, at.offset(dx = 2.0)) shouldBe false
            }
            FairTavernModel.hit(parts, Location(null, -3.5, 72.01, 43.0), 11.0) shouldBe null
        }
    }

    "a foamy cap recoils and the raised tankard leaves the turning keeper's fist without a gap" {
        val feet = Location(null, -3.5, 70.0, 51.5, 117f, 0f)
        fun pose(age: Int) = FairTavernModel.keeper(feet, replyAge = age)
        pose(4).any { it.key == "suds" } shouldBe true
        pose(4).none { it.key.startsWith("return-") } shouldBe true
        val raised = pose(16)
        val hand = raised.single { it.key == "fist-1" }
        raised.single { it.key == "return-handle" }.at.near(hand.at, 1e-8) shouldBe true
        (raised.single { it.key == "return-clay" }.at.y > feet.y + 1.55) shouldBe true
        val last = pose(FairTavernModel.RELEASE - 2).single { it.key == "return-clay" }
        val from = FairTavernModel.returnFrom(feet)
        last.at.near(from, 1e-8) shouldBe true
        pose(FairTavernModel.RELEASE).none { it.key.startsWith("return-") } shouldBe true
        val back = FairTavernFlight(from, from.offset(dz = -2.0), returning = true)
        back.frame(0).single { it.key == "clay" }.at shouldBe from
        (back.hitTick >= 12) shouldBe true
        pose(FairTavernModel.SETTLED) shouldBe pose(-1)
    }

    "a thrown mug arrives sooner across the room while the keeper still allows a dodge" {
        val from = JobPoint(.0, 71.3, .0)
        fun flight(distance: Double, reply: Boolean = false) =
            FairTavernFlight(from, from.offset(dz = distance), returning = reply)
        // One impact frame follows the travel frames.
        listOf(1.0, 6.0, 10.0, 22.0).map { flight(it).hitTick } shouldBe listOf(5, 9, 15, 27)
        listOf(1.0, 6.0, 10.0, 22.0).map { flight(it, true).hitTick } shouldBe listOf(12, 12, 18, 31)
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
                val renderer = tavernRenderer()
                val block = mockk<PacketBlockDisplay>(relaxed = true)
                every { renderer.spawnBlock(any(), any()) } returns block
                val fair = mockk<FairPlay>(relaxUnitFun = true)
                every { fair.renderer } returns renderer
                every { fair.free(any()) } returns true
                val thrower = tavernGuest(a, Location(world, -5.0, 70.0, 50.5, 180f, 0f))
                val other = tavernGuest(b, Location(world, -5.0, 70.0, 47.5, 180f, 0f))
                val droplets = mutableListOf<Particle.Trail>()
                every { other.spawnParticle(Particle.TRAIL, any<Location>(), 1, .0, .0, .0, .0, capture(droplets)) } returns Unit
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
                    for (t in 1..4) act.tick(t, guests)
                    verify(exactly = 0) { block.attachTo(other) }
                    droplets.isEmpty() shouldBe true
                    act.tick(5, guests)
                    verify(exactly = 1) { thrower.playSound(any<Location>(), Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, .64f, 1.65f) }
                    verify(exactly = 0) { other.playSound(any<Location>(), Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, any(), any()) }
                    verify(exactly = 0) { block.hideFrom(b) }
                    verify(exactly = FairTavernModel.foam.size) { block.attachTo(other) }
                    droplets.map { it.color.asRGB() } shouldBe List(4) { 0xFFF6DC }
                    verify(exactly = 0) { thrower.spawnParticle(Particle.TRAIL, any<Location>(), 1, .0, .0, .0, .0, any<Particle.Trail>()) }
                    verify(exactly = 1) { fair.say(any(), any(), false, any()) }
                    for (t in 6..24) act.tick(t, guests)
                    act.targets(thrower).size shouldBe 2
                    act.click(other, spot.key)
                    act.tick(25, emptyList())
                    droplets.size shouldBe 4
                    act.owns(b) shouldBe false
                    verify(exactly = 1) { fair.drop(b) }
                    verify(exactly = 0) { other.damage(any<Double>()) }
                }
            }
        }
    }

    "foam stays above the wearer's line of sight, snapping only across large turns" {
        fun cap(yaw: Float, pitch: Float = 0f, sneak: Boolean = false) =
            PilloryPose(0f, yaw, pitch, sneak, seated = false).on(PillorySurface.HAIR)
        for (sneak in listOf(false, true)) for (pitch in -90..90 step 5) {
            val pose = cap(117f, pitch.toFloat(), sneak)
            val height = if (sneak) 1.27 else 1.62
            val eye = pose.rotation.transformInverse(Vector3f(0f, (height - pose.center.y).toFloat(), 0f))
            FairTavernModel.foam.all { it.at.y - it.height / 2 > eye.y + .06 } shouldBe true
        }
        cap(180f).wornInterpolation(cap(0f)) shouldBe 0
        cap(0f, 75f).wornInterpolation(cap(0f, -75f)) shouldBe 0
        cap(5f).wornInterpolation(cap(0f)) shouldBe 1
        cap(179f).wornInterpolation(cap(-179f)) shouldBe 1
    }

    "a second direct hit still earns a reply if the first guest walks out during the wind-up" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>(relaxed = true)
            val block = mockk<PacketBlockDisplay>(relaxed = true)
            val renderer = tavernRenderer()
            every { renderer.spawnBlock(any(), any()) } returns block
            val fair = mockk<FairPlay>(relaxUnitFun = true)
            every { fair.renderer } returns renderer
            every { fair.free(any()) } returns true
            val first = tavernGuest(a, Location(world, -4.25, 70.0, 48.5, -14f, 0f))
            val second = tavernGuest(b, Location(world, -2.75, 70.0, 48.5, 14f, 0f))
            var guests = listOf(first, second)
            every { world.players } answers { guests }
            every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
            FairTavern(fair, base.clone().apply { this.world = world }).use { act ->
                // Two sightlines meet his cap without crossing another player.
                for (p in guests) {
                    act.click(p, act.targets(p).first().key)
                    act.click(p, "")
                }
                for (t in 1..7) act.tick(t, guests)
                guests = listOf(second)
                for (t in 8..55) act.tick(t, guests)
                verify(exactly = 3) { world.playSound(any<Location>(), Sound.ENTITY_SNOWBALL_THROW, any(), any()) }
                verify(exactly = 0) { block.attachTo(first) }
                verify(exactly = FairTavernModel.foam.size) { block.attachTo(second) }
            }
        }
    }

    "a solo hit draws one delayed reply, which can be dodged or cancelled without hitting another guest" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                for (outcome in listOf("stay", "dodge", "leave", "miss")) {
                    val world = mockk<World>(relaxed = true)
                    val block = mockk<PacketBlockDisplay>(relaxed = true)
                    val renderer = tavernRenderer()
                    every { renderer.spawnBlock(any(), any()) } returns block
                    val fair = mockk<FairPlay>(relaxUnitFun = true)
                    every { fair.renderer } returns renderer
                    every { fair.free(any()) } returns true
                    val pos = Location(world, -3.5, 70.0, 48.5, if (outcome == "miss") 55f else 0f, 0f)
                    val culprit = tavernGuest(a, pos)
                    val guest = tavernGuest(b, pos.clone())
                    var viewers = listOf(culprit)
                    every { world.players } answers { viewers }
                    every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } returns null
                    FairTavern(fair, base.clone().apply { this.world = world }).use { act ->
                        var now = 0
                        fun advance(ticks: Int) = repeat(ticks) { act.tick(++now, viewers) }
                        act.click(culprit, act.targets(culprit).first().key)
                        pos.y = 72.25
                        advance(1)
                        pos.y = 70.0
                        advance(249)
                        act.owns(a) shouldBe true
                        act.freeAim(a) shouldBe true
                        act.freeAim(b) shouldBe false
                        act.click(culprit, "")
                        act.owns(a) shouldBe false
                        act.freeAim(a) shouldBe false
                        verify(exactly = 1) { fair.drop(a) }
                        advance(4)
                        verify(exactly = 0) { fair.say(any(), any(), false, any()) }
                        advance(1)
                        verify(exactly = if (outcome == "miss") 0 else 1) {
                            fair.say(any(), "Лови сдачу!", false, any())
                        }
                        if (outcome == "leave") viewers = listOf(guest)
                        advance(FairTavernModel.RELEASE - 1)
                        verify(exactly = 1) { world.playSound(any<Location>(), Sound.ENTITY_SNOWBALL_THROW, any(), any()) }
                        advance(1)
                        if (outcome == "dodge") {
                            pos.x += 1.5
                            viewers = listOf(guest, culprit)
                        }
                        advance(11)
                        verify(exactly = 0) { block.attachTo(culprit) }
                        advance(20)
                        verify(exactly = if (outcome == "stay" || outcome == "dodge") 2 else 1) {
                            world.playSound(any<Location>(), Sound.ENTITY_SNOWBALL_THROW, any(), any())
                        }
                        if (outcome == "miss") {
                            val eye = culprit.eyeLocation
                            verify(exactly = 1) {
                                world.playSound(match<Location> {
                                    abs(it.y - 70.17) < 1e-8 && it.z > eye.z &&
                                        abs((it.x - eye.x) * eye.direction.z - (it.z - eye.z) * eye.direction.x) < 1e-8
                                },
                                    Sound.BLOCK_DECORATED_POT_SHATTER, any(), any())
                            }
                        }
                        verify(exactly = if (outcome == "stay") FairTavernModel.foam.size else 0) { block.attachTo(culprit) }
                        verify(exactly = if (outcome == "stay") 4 else 0) {
                            culprit.spawnParticle(Particle.TRAIL, any<Location>(), 1, .0, .0, .0, .0, any<Particle.Trail>())
                        }
                        verify(exactly = 0) { block.attachTo(guest) }
                        verify(exactly = 0) { culprit.damage(any<Double>()) }
                        verify(exactly = if (outcome == "miss") 0 else 1) {
                            culprit.playSound(any<Location>(), Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, .64f, 1.65f)
                        }
                    }
                }
            }
        }
    }
})

internal fun tavernRenderer() = mockk<PaperPacketDisplays>(relaxUnitFun = true) {
    every { createDetailGroup(any(), any(), any(), null, any()) } returns mockk(relaxed = true)
    every { createAudienceGroup(any()) } returns mockk(relaxed = true)
}

internal fun tavernGuest(id: UUID, pos: Location) = mockk<Player>(relaxed = true) {
    every { uniqueId } returns id
    every { getWorld() } returns pos.world!!
    every { location } answers { pos.clone() }
    every { eyeLocation } answers { pos.clone().add(.0, 1.62, .0) }
    every { boundingBox } answers { BoundingBox(pos.x - .3, pos.y, pos.z - .3, pos.x + .3, pos.y + 1.8, pos.z + .3) }
    every { canSee(any<Player>()) } returns true
    every { isOnline } returns true
    every { mainHand } returns MainHand.RIGHT
    every { bodyYaw } answers { pos.yaw }
    every { height } returns 1.8
    every { pose } returns Pose.STANDING
    every { getAttribute(Attribute.SCALE) } returns null
}
