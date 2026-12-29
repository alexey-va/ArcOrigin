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
import org.bukkit.World
import org.bukkit.entity.Player
import org.joml.Vector3f
import ru.arc.paper.testing.MockBukkitTestRuntime

class OriginSnowEffectTest : StringSpec({
    val origin = JobPoint(.0, .0, .0)
    val at = JobPoint(-17.25, 68.5, 3.75)
    val forward = JobPoint(.0, .0, 1.0)
    val down = JobPoint(.0, -1.0, .0)

    "the lit hand model leaves the palm intact and its wake starts inside it" {
        val ball = OriginSnowEffect.ball()
        ball.size shouldBe 5
        ball.all { it.block && !it.worldLight && it.target == null } shouldBe true
        ball.map { it.material }.toSet() shouldBe setOf(Material.SNOW_BLOCK, Material.PACKED_ICE)
        val release = OriginSnowEffect.flight(origin, forward, 0)
        release.take(ball.size) shouldBe ball
        release.drop(ball.size).all { it.at.near(origin, .10) } shouldBe true
    }

    "a compact tapered wake follows the velocity even on vertical shots without replacing displays" {
        val keys = OriginSnowEffect.flight(at, forward, 0).map { it.key }
        keys.distinct().size shouldBe 7
        for (dir in listOf(forward, down, down * -1.0, JobPoint(-.6, .8, .0))) {
            for (age in 0..22) {
                val frame = OriginSnowEffect.flight(at, dir, age)
                frame.map { it.key } shouldBe keys
                frame.first().at shouldBe at
                val wake = frame.drop(OriginSnowEffect.ball().size)
                val distances = wake.map { (at - it.at).dot(dir) }
                check(distances[0] > .0 && distances[0] < distances[1] && distances[1] < .55)
                check(wake.first().width > wake.last().width)
                for (part in wake) {
                    val axis = part.rotation().transform(Vector3f(.0f, .0f, 1f))
                    check(axis.distance(dir.x.toFloat(), dir.y.toFloat(), dir.z.toFloat()) < .00001f)
                }
            }
        }
    }

    "contact opens a wider fan on characters and every chip shrinks away under gravity" {
        val airborne = OriginSnowEffect.flight(at, forward, 5).map { it.key }
        for (character in listOf(false, true)) {
            val duration = if (character) 8 else 6
            val frames = (0 until duration).map { OriginSnowEffect.burst(at, forward, it, character) }
            val keys = frames.first().map { it.key }
            keys.distinct().size shouldBe if (character) 6 else 4
            keys.none { it in airborne } shouldBe true
            frames.first().all { it.at == at } shouldBe true
            frames.all { frame -> frame.map { it.key } == keys } shouldBe true
            frames[3].all { it.at.z < at.z && !it.at.near(at, .15) } shouldBe true
            for ((before, after) in frames.zipWithNext()) {
                before.zip(after).all { (a, b) -> b.block && b.width < a.width } shouldBe true
            }
            check(frames.last().first().at.y < frames[3].first().at.y)
            OriginSnowEffect.burst(at, forward, duration, character).isEmpty() shouldBe true
            for (age in 1 until duration) {
                OriginSnowEffect.burst(at, down, age, character).all { it.at.y > at.y } shouldBe true
            }
        }
    }

    "only nearby players get the snow and only a character hit gets a chime" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>()
            val near = mockk<Player>(relaxed = true)
            val far = mockk<Player>(relaxed = true)
            val contact = at.inWorld(world)
            every { near.location } returns contact
            every { far.location } returns contact.clone().add(16.0, .0, 16.0)
            every { world.getNearbyPlayers(any<Location>(), any<Double>()) } returns listOf(near, far)
            OriginSnowEffect.gather(contact)
            OriginSnowEffect.trail(contact, forward, 1)
            OriginSnowEffect.impact(contact, forward, false)
            verify(exactly = 0) { near.playSound(any<Location>(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, any(), any()) }
            OriginSnowEffect.impact(contact, forward, true)
            verify(exactly = 1) { near.playSound(contact, Sound.BLOCK_AMETHYST_BLOCK_CHIME, any(), any()) }
            verify(exactly = 2) { near.playSound(contact, Sound.BLOCK_SNOW_BREAK, any(), any()) }
            verify(exactly = 1) {
                near.spawnParticle(Particle.SNOWFLAKE, contact.clone().subtract(.0, .0, .12), 1,
                    any<Double>(), any<Double>(), any<Double>(), any<Double>())
            }
            verify(exactly = 0) {
                far.spawnParticle(any<Particle>(), any<Location>(), any<Int>(),
                    any<Double>(), any<Double>(), any<Double>(), any<Double>())
                far.playSound(any<Location>(), any<Sound>(), any(), any())
            }
            contact.jobPoint() shouldBe at
        }
    }
})
