package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

class FairGoblinTest {
    private val id = UUID(1, 0)
    private val other = UUID(0, 1)
    private val at = Location(null, 21.2, 67.0, -14.1)
    private val eyes = at.clone().add(.0, 1.62, .0)

    private fun enter() = checkNotNull(FairGoblinRun.enter(id, at, at, 1))

    @Test
    fun `one local head leaves the visitor at contact and stays on the running goblin until caught`() {
        val run = enter()
        val skin: () -> ItemStack = { error("the model must not ask for a new stack on each tick") }
        assertFalse(run.catch(id))
        var snatched = 0
        var prior: JobPoint? = null
        repeat(75) {
            assertTrue(run.advance(at, eyes, false))
            val parts = run.frame(skin)
            assertEquals(parts.size, parts.map { it.key }.toSet().size)
            assertTrue(parts.size <= 30)
            if (run.snatching) snatched++
            val copy = parts.singleOrNull { it.material == Material.PLAYER_HEAD }
            if (snatched == 0) assertNull(copy)
            else {
                checkNotNull(copy)
                assertSame(skin, copy.item)
                assertTrue(copy.fixed)
                if (run.snatching) {
                    assertTrue(eyes.jobPoint().near(copy.at, .55))
                    assertFalse(eyes.jobPoint().near(copy.at, .41))
                }
                prior?.let { assertTrue(it.near(copy.at, .43)) }
                prior = copy.at
                if (run.chasing) {
                    assertFalse(parts.any { it.key == "head" || it.key == "cap" })
                    assertEquals(2, parts.count { it.key.startsWith("tip") })
                    assertTrue(copy.at.near(run.feet.jobPoint().offset(dy = .97), .14))
                }
            }
        }
        assertEquals(1, snatched)
        assertFalse(run.catch(other))
        assertTrue(run.catch(id))
        assertFalse(run.catch(id))
        assertTrue(run.frame().any { it.key == "mask" })
        assertTrue(run.frame().all { it.worldLight })
        repeat(10) { assertTrue(run.advance(at, eyes, false)) }
        assertTrue(run.frame().single { it.key == "mask" }.at.near(eyes.jobPoint(), .55))
        assertTrue(run.advance(at, eyes, false))
        assertFalse(run.frame().any { it.key == "mask" })
        assertTrue(run.frame().any { it.key == "head" })
        repeat(8) { assertTrue(run.advance(at, eyes, false)) }
        assertFalse(run.advance(at, eyes, false))
        assertTrue(run.finished)
    }

    @Test
    fun `only the pursued player's swing is copied and looking down or ducking moves the mask`() {
        val a = enter()
        val b = enter()
        repeat(40) {
            if (!a.chasing) {
                assertTrue(a.advance(at, eyes, false))
                assertTrue(b.advance(at, eyes, false))
            }
        }
        assertTrue(a.chasing)
        a.swing(id)
        b.swing(other)
        val looking = at.clone().apply { yaw = 90f; pitch = 38f }
        repeat(4) {
            assertTrue(a.advance(looking, eyes, true))
            assertTrue(b.advance(at, eyes, false))
        }
        val first = a.frame().associateBy { it.key }
        val second = b.frame().associateBy { it.key }
        val mask = first.getValue("mask")
        val still = second.getValue("mask")
        assertTrue(abs(mask.yaw - still.yaw) > .3 && mask.pitch - still.pitch > .3)
        assertTrue(still.at.y - mask.at.y > .14)
        assertTrue(first.getValue("hand-1").pitch < second.getValue("hand-1").pitch - 1.0)
        assertEquals(first.getValue("hand1").pitch, second.getValue("hand1").pitch)
        assertEquals(at.y, first.getValue("boot1").at.y - .064, 1e-8)
    }

    @Test
    fun `each route stays in the clearing and ends even if the visitor never clicks`() {
        val original = at.clone()
        for (yaw in listOf(0f, 90f, -135f, 180f)) for (side in listOf(-1, 1)) {
            val visitor = at.clone().apply { this.yaw = yaw }.add(side * 2.92, .0, .35)
            val eye = visitor.clone().add(.0, 1.62, .0)
            val run = checkNotNull(FairGoblinRun.enter(id, at, visitor, side))
            var count = 0
            var last = run.feet.clone()
            while (run.advance(visitor, eye, false)) {
                assertTrue(++count < 230)
                assertTrue(hypot(run.feet.x - at.x, run.feet.z - at.z) <= 3.36)
                assertTrue(hypot(run.feet.x - last.x, run.feet.z - last.z) <= .194)
                last = run.feet.clone()
            }
            assertEquals(FairGoblinRun.Beat.ESCAPED, run.beat)
            assertTrue(run.finished)
            assertFalse(run.catch(id))
        }
        assertEquals(original, at)
        assertNull(FairGoblinRun.enter(id, at, at.clone().add(.0, 1.0, .0), 1))
        assertNull(FairGoblinRun.enter(id, at, at.clone().add(.0, .0, 4.0), -1))
    }
}
