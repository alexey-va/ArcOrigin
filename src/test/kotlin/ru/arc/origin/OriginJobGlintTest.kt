package ru.arc.origin

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Player
import ru.arc.paper.testing.MockBukkitTestRuntime

class OriginJobGlintTest : FunSpec({
    test("private pairs converge across the view, pause and stay bounded through retargets") {
        MockBukkitTestRuntime.open().use { runtime ->
            val stage = runtime.addSimpleWorld("studio")
            val who = mockk<Player>(relaxed = true)
            val aim = Location(stage, 4.0, 65.0, 4.0)
            var tick = 0
            every { who.ticksLived } answers { tick }
            every { who.world } returns stage
            every { who.isOnline } returns true
            every { who.isDead } returns false
            every { who.gameMode } returns GameMode.SURVIVAL
            val eye = Location(stage, 4.0, 65.0, 6.0, 180f, 0f)
            every { who.eyeLocation } returns eye
            val starts = mutableListOf<Location>()
            val paths = mutableListOf<Particle.Trail>()
            every { who.spawnParticle(Particle.TRAIL, capture(starts), 1, .0, .0, .0, .0, capture(paths)) } returns Unit
            val glint = OriginJobGlint()
            for (i in 0 until 20) {
                tick = i
                glint.guide(who, aim)
                starts.size shouldBe if (i < 10) 2 else 4
            }
            paths.map { it.duration } shouldBe listOf(7, 9, 7, 9)
            paths.take(2).map { it.color.asRGB() } shouldBe listOf(0xFFE59B, 0xFFBF65)
            val end = paths.first().target
            paths.all { it.target == end } shouldBe true
            check(end.distance(aim) < .16 && end.z > aim.z)
            check(starts[0].x > end.x && starts[1].x < end.x && starts[1].y > starts[0].y && starts[0].y > end.y)
            check(starts[2].x < end.x && starts[3].x > end.x)
            aim shouldBe Location(stage, 4.0, 65.0, 4.0)
            eye shouldBe Location(stage, 4.0, 65.0, 6.0, 180f, 0f)

            glint.clear()
            val next = aim.clone().add(1.0, .0, .0)
            glint.guide(who, next)
            starts.size shouldBe 4
            every { who.eyeLocation } returns Location(stage, next.x, next.y + 2.0, next.z, 90f, 90f)
            for (i in 20..48 step 4) {
                tick = i
                glint.guide(who, next)
            }
            // Four-tick workstations round up to 12 ticks, never overlap the nine-tick tail.
            starts.size shouldBe 10
            check(starts[4].z < next.z && starts[5].z > next.z)
            check(paths.drop(4).all { it.target.distance(next) < .20 })

            tick = 60
            glint.guide(who, aim.clone().add(10.0, .0, .0))
            glint.guide(who, Location(null, 4.0, 65.0, 4.0))
            glint.guide(who, who.eyeLocation)
            every { who.isOnline } returns false
            glint.guide(who, aim)
            every { who.isOnline } returns true
            every { who.isDead } returns true
            glint.guide(who, aim)
            every { who.isDead } returns false
            every { who.gameMode } returns GameMode.SPECTATOR
            glint.guide(who, aim)
            starts.size shouldBe 10
            every { who.gameMode } returns GameMode.CREATIVE
            glint.guide(who, aim)
            verify(exactly = 12) { who.spawnParticle(Particle.TRAIL, any<Location>(), 1, .0, .0, .0, .0, any<Particle.Trail>()) }
        }
    }
})
