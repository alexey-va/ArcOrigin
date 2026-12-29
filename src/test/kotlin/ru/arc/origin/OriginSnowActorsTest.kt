package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import kotlin.math.PI

class OriginSnowActorsTest {
    private val forward = Vector(.0, .0, 1.0)

    @Test
    fun `a raised glove is hit only in its current pose and before the wall`() {
        val feet = JobPoint(.0, 70.0, .0)
        val pose = ScribePose(feet, .0, feet.offset(.0, 1.65, 1.0))
        val raised = pose.copy(right = feet.offset(-.89, 1.71, .0))
        val from = Vector(-.89, 71.71, -2.0)
        val wave = scribeActorFrame(399, raised)
        val d = checkNotNull(snowFigureDistance(wave, from, forward, 3.0))
        assertNull(snowFigureDistance(wave, from, forward, d - .001))
        assertNull(snowFigureDistance(scribeActorFrame(399, pose), from, forward, 3.0))
        assertNull(snowFigureDistance(emptyList(), from, forward, 3.0))
    }

    @Test
    fun `fixed skins have volume and the nearest rotated box wins in either order`() {
        val head = JobPart("head", JobPoint(.0, 1.0, 3.0), Material.PLAYER_HEAD, 1.0, fixed = true)
        val hand = JobPart("hand", JobPoint(.0, 1.0, 2.0), Material.BONE_BLOCK, .6, .2, .08, PI / 2)
        val from = Vector(.0, 1.0, .0)
        val r = OriginSantaPose.SNOWBALL_RADIUS
        assertEquals(2.75 - r, checkNotNull(snowFigureDistance(listOf(head), from, forward, 4.0)), 1e-5)
        for (frame in listOf(listOf(head, hand), listOf(hand, head))) {
            assertEquals(1.7 - r, checkNotNull(snowFigureDistance(frame, from, forward, 4.0)), 1e-5)
            assertNull(snowFigureDistance(frame, Vector(.39, 1.0, .0), forward, 4.0))
            assertEquals(.0, checkNotNull(snowFigureDistance(frame, Vector(.0, 1.0, 2.0), forward, .04)), 1e-6)
        }
        val world = mockk<World>()
        assertEquals(1.25, checkNotNull(snowCrown(listOf(head), world)).y, 1e-5)
        assertNull(snowCrown(emptyList(), world))
    }

    @Test
    fun `a carried mug or a mask still in flight cannot be hit in place of its owner`() {
        val from = Vector(.0, 1.0, .0)
        val mask = JobPart("mask", JobPoint(.0, 1.0, 2.0), Material.PLAYER_HEAD, 1.0, fixed = true)
        val head = JobPart("head", JobPoint(2.0, 1.0, 2.0), Material.BONE_BLOCK, .45, .45, .45)
        val mug = JobPart("return-clay", mask.at, Material.TERRACOTTA, .3, .3, .3)
        assertNull(snowFigureDistance(listOf(head, mask, mug), from, forward, 3.0))
        assertNotNull(snowFigureDistance(listOf(mask), from, forward, 3.0))
    }

    @Test
    fun `fair characters use their moving head and keep the label above the cap or mask`() {
        val feet = Location(null, 3.0, 67.0, -2.0, 43f, 0f)
        val world = mockk<World>()
        val frames = listOf(FairTavernModel.keeper(feet), FairGoosePose(feet, 84).frame(),
            fairGoblinFrame(feet, 0), fairGoblinFrame(feet, 0, masked = true))
        for (frame in frames) {
            val head = frame.first { it.key == "head" || it.key == "crown" || it.key == "mask" }
            val from = Vector(head.at.x, head.at.y, head.at.z - 2)
            assertNotNull(snowFigureDistance(frame, from, forward, 2.0))
            val crown = checkNotNull(snowCrown(frame, world))
            assertEquals(head.at.x, crown.x, 1e-6)
            assertEquals(head.at.z, crown.z, 1e-6)
            for (part in frame) if (part === head || part.key == "cap" || part.key == "fold") {
                check(crown.y > part.at.y)
            }
        }
    }

    @Test
    fun `only the tracked seated citizen counts and a replacement cannot inherit its score`() = withCitizen {
        val result = checkNotNull(hit())
        assertSame(actor, result.target.carrier)
        assertNull(result.target.player)
        assertEquals(1.8, checkNotNull(result.target.crown()).y, 1e-6)
        assertNull(hit(result.distance - .01))
        every { actor.isTrackedBy(viewer) } returns false
        assertNull(hit())
        every { actor.isTrackedBy(viewer) } returns true
        every { viewer.canSee(actor as Entity) } returns false
        assertNull(hit())
        every { viewer.canSee(actor as Entity) } returns true
        every { actor.isInvisible } returns true
        assertNull(hit())
        every { actor.isInvisible } returns false
        every { npc.entity } returns mockk<Player>()
        assertNull(hit())
        assertNull(result.target.crown())
    }

    @Test
    fun `an animated proxy replaces the native box even on a miss and expires with its pose`() = withCitizen {
        val body = mockk<OriginScribeBody>()
        val pose = listOf(JobPart("head", JobPoint(.0, 1.0, 3.0), Material.PLAYER_HEAD, 1.0, fixed = true))
        every { body.snowEntity } returns actor
        every { body.replaces(viewer, actor) } returns true
        every { body.snowFigure(proxy, viewer) } returns pose
        every { body.snowFigure(proxy) } returns pose
        val id = npc.id
        check(OriginScribeCast.active.putIfAbsent(id, body) == null)
        try {
            val result = checkNotNull(hit())
            assertSame(actor, result.target.key)
            assertNull(result.target.carrier)
            assertNotNull(result.target.crown())
            assertNull(hit(2.0))
            every { body.snowFigure(proxy, viewer) } returns null
            every { body.snowFigure(proxy) } returns null
            assertNull(hit())
            assertNull(result.target.crown())
        } finally {
            OriginScribeCast.active.remove(id, body)
        }
    }

    @Test
    fun `a seated guest leaning outside the chair is hit only where that viewer sees the face`() = withCitizen {
        val face = JobPart("head", JobPoint(.42, 1.5, 1.5), Material.PLAYER_HEAD, 1.0, fixed = true)
        val start = Location(level, .65, 1.5, .0)
        fun shot() = snowActorHit(viewer, start, forward, 2.0)
        mockkObject(OriginDiningModule)
        try {
            every { OriginDiningModule.guestHead(any(), viewer) } returns face
            every { OriginDiningModule.guestHead(any()) } returns face
            val contact = checkNotNull(shot())
            assertSame(actor, contact.target.key)
            assertNull(contact.target.carrier)
            assertEquals(1.75, checkNotNull(contact.target.crown()).y, 1e-5)
            every { OriginDiningModule.guestHead(any(), viewer) } returns null
            assertNull(shot())
        } finally {
            unmockkObject(OriginDiningModule)
        }
    }

    private inner class CitizensFixture {
        val level = mockk<World>()
        val viewer = mockk<Player>()
        val actor = mockk<Player>()
        val npc = mockk<NPC>()
        val proxy = mockk<Interaction>()
        val registry = mockk<NPCRegistry>()

        init {
            every { viewer.world } returns level
            every { viewer.canSee(actor as Entity) } returns true
            every { actor.world } returns level
            every { actor.boundingBox } answers { BoundingBox(-.3, .0, 1.2, .3, 1.8, 1.8) }
            every { actor.isTrackedBy(viewer) } returns true
            every { actor.isValid } returns true
            every { actor.isDead } returns false
            every { actor.isInvisible } returns false
            every { actor.isVisibleByDefault } returns true
            every { actor.isOnline } returns false
            every { actor.isInsideVehicle } returns true
            every { registry.getNPC(actor) } returns npc
            every { npc.id } returns 910012
            every { npc.entity } returns actor
            every { npc.isSpawned } returns true
            val marker = mockk<ArmorStand>()
            every { marker.isMarker } returns true
            val candidates = listOf<Entity>(marker, proxy, actor, viewer)
            every { level.getNearbyEntities(any<BoundingBox>()) } returns candidates
        }

        fun hit(reach: Double = 4.0) = snowActorHit(viewer, Location(level, .0, 1.0, .0), forward, reach)
    }

    private fun withCitizen(test: CitizensFixture.() -> Unit) {
        val fixture = CitizensFixture()
        mockkStatic(::diningRegistry)
        try {
            every { diningRegistry() } returns fixture.registry
            fixture.test()
        } finally {
            unmockkStatic(::diningRegistry)
        }
    }
}
