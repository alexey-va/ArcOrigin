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
    test("one viewer receives a short descending trail with a quiet interval and a bounded retarget") {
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
            every { who.eyeLocation } returns Location(stage, 4.0, 65.0, 6.0)
            val starts = mutableListOf<Location>()
            val paths = mutableListOf<Particle.Trail>()
            every { who.spawnParticle(Particle.TRAIL, capture(starts), 1, .0, .0, .0, .0, capture(paths)) } returns Unit
            val glint = OriginJobGlint()
            for (i in 0..64) {
                tick = i
                glint.guide(who, aim)
            }
            starts.size shouldBe 3
            val path = paths.first()
            path.duration shouldBe 7
            check(path.target.distance(aim) < .16)
            check(kotlin.math.abs(starts.first().y - path.target.y - .26) < 1E-6)
            aim shouldBe Location(stage, 4.0, 65.0, 4.0)
            glint.clear()
            tick = 65
            glint.guide(who, aim)
            starts.size shouldBe 3
            tick = 74
            glint.guide(who, aim.clone().add(1.0, .0, .0))
            starts.size shouldBe 4
            tick = 130
            glint.guide(who, aim.clone().add(10.0, .0, .0))
            glint.guide(who, Location(null, 4.0, 65.0, 4.0))
            every { who.gameMode } returns GameMode.SPECTATOR
            glint.guide(who, aim)
            starts.size shouldBe 4
            every { who.gameMode } returns GameMode.CREATIVE
            glint.guide(who, aim)
            verify(exactly = 5) { who.spawnParticle(Particle.TRAIL, any<Location>(), 1, .0, .0, .0, .0, any<Particle.Trail>()) }
        }
    }
})
