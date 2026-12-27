package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OriginScribeFollowTest {
    @Test
    fun `a click ending the desk scene keeps the pause and a real shift takes both hands immediately`() {
        val cast = mockk<OriginScribeCast>()
        val viewer = mockk<Player>()
        val actor = mockk<LivingEntity>()
        val location = Location(null, 48.5, 72.0, 19.213)
        var free = true
        var spectator = true
        var count = 0
        every { actor.location } answers { location.clone() }
        every { actor.equipment } returns null
        every { viewer.location } answers { location.clone().add(.0, .0, 3.0) }
        every { viewer.isDead } returns false
        every { viewer.gameMode } answers { if (spectator) GameMode.SPECTATOR else GameMode.CREATIVE }
        every { cast.draw(393) } answers { count++; 0 }
        mockkObject(OriginSpawnModule, OriginGuildModule)
        try {
            every { OriginSpawnModule.scribes } returns cast
            every { OriginGuildModule.freeForGesture() } answers { free }
            val motion = OriginScribeFollow(393)
            fun step() = motion.sample(actor, true, false, setOf(viewer))
            assertNotNull(step())
            repeat(50) { assertNull(step()) }
            assertEquals(0, count)
            spectator = false
            repeat(15) { step() }
            assertEquals(1, count)
            val working = checkNotNull(step())
            assertTrue(motion.held(working).isNotEmpty())
            free = false
            val stopped = checkNotNull(step())
            assertTrue(motion.held(stopped).isEmpty())
            repeat(35) { assertNull(step()) }
            assertEquals(1, count)
            free = true
            motion.pause()
            motion.reset()
            repeat(29) { step() }
            assertEquals(1, count)
            repeat(13) { step() }
            assertEquals(2, count)
            location.add(.15, .0, .0)
            val walk = checkNotNull(step())
            assertTrue(motion.held(walk).isEmpty())
            assertTrue(walk.stride != .0)
            assertEquals(location.jobPoint(), walk.feet)
        } finally {
            unmockkObject(OriginSpawnModule, OriginGuildModule)
        }
    }
}
