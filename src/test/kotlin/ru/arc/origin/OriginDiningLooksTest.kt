package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.citizensnpcs.api.ai.Navigator
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.trait.LookClose
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.LivingEntity
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.npc.NpcRouteRotation
import ru.arc.origin.scene.OriginSceneResources
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs

class OriginDiningLooksTest : StringSpec({
    "a nod starts from the seated guest's sightline and returns to the partner's current eyes" {
        MockBukkitTestRuntime.open().use {
            val f = DiningLookFixture()
            val resources = f.resources()
            resources.faceDiningPartner(f.actor, f.partner)
            resources.faceDiningPartner(f.actor, f.partner, 6f)
            f.eyes.y -= 1.0
            resources.faceDiningPartner(f.actor, f.partner)
            val pitches = f.turns.map { it.second }
            (pitches[0] < 0f) shouldBe true
            (abs(pitches[1] - pitches[0] - 6f) < .001f) shouldBe true
            (pitches[2] > 0f) shouldBe true
            resources.cleanup() shouldBe emptyList()
        }
    }

    "a new response outlives the old timeout and stale release, then restores one original pose" {
        MockBukkitTestRuntime.open().use {
            val f = DiningLookFixture()
            val old = UUID.randomUUID()
            val next = UUID.randomUUID()
            f.looks.watch(f.actor, f.partner, old, 4)
            f.looks.watch(f.actor, f.partner, next, 10)
            f.looks.stop(f.actor.id, old)
            f.eyes.x += 1
            f.scheduler.tick(4)
            f.looks.watching(f.actor.id) shouldBe true
            f.turns.size shouldBe 3
            (f.turns.last().first != f.turns.first().first) shouldBe true
            f.scheduler.tick(6)
            f.looks.watching(f.actor.id) shouldBe false
            f.turns.last() shouldBe (37f to 5f)
            f.turns.size shouldBe 4
        }
    }

    "leaving the world stops tracking and a replacement route keeps its own pose" {
        MockBukkitTestRuntime.open().use {
            val f = DiningLookFixture()
            val token = UUID.randomUUID()
            f.looks.watch(f.actor, f.partner, token, 32)
            f.eyes.world = mockk<World>(relaxed = true)
            f.scheduler.tick(4)
            f.looks.watching(f.actor.id) shouldBe false
            f.turns.last() shouldBe (37f to 5f)
            f.looks.watch(f.actor, f.partner, token, 32)
            f.looks.watching(f.actor.id) shouldBe false
            f.eyes.world = f.world
            f.looks.watch(f.actor, f.partner, token, 32)
            f.latest = null
            f.eyes.x += 1
            f.scheduler.tick(4)
            f.looks.watching(f.actor.id) shouldBe false
            f.turns.size shouldBe 3
        }
    }
})

private class DiningLookFixture {
    val world = mockk<World>(relaxed = true)
    val eyes = Location(world, 0.0, 71.62, 2.0)
    val scheduler = TestTaskScheduler()
    val turns = mutableListOf<Pair<Float, Float>>()
    var latest: NpcRouteRotation? = null
    val actor = mockk<NPC>()
    val partner = mockk<LivingEntity>()
    val looks = OriginDiningLooks(LifecycleTaskScope(scheduler), ::resources)

    init {
        val body = mockk<LivingEntity>()
        val navigator = mockk<Navigator>()
        every { actor.id } returns 433
        every { actor.isSpawned } returns true
        every { actor.entity } returns body
        every { actor.navigator } returns navigator
        every { actor.hasTrait(LookClose::class.java) } returns false
        every { navigator.isNavigating } returns false
        every { body.world } returns world
        every { body.eyeLocation } answers { Location(world, 0.0, 71.12, 0.0) }
        every { body.bodyYaw } returns 37f
        every { body.pitch } returns 5f
        every { partner.world } answers { checkNotNull(eyes.world) }
        every { partner.isValid } returns true
        every { partner.isDead } returns false
        every { partner.eyeLocation } answers { eyes.clone() }
    }

    fun resources() = OriginSceneResources(smoothRotation = { _, yaw, pitch ->
        turns += yaw to pitch
        mockk<NpcRouteRotation>(relaxed = true).also { lease ->
            latest = lease
            every { lease.isLatestOwner } answers { latest === lease }
        }
    })
}
