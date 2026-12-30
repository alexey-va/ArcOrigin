package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.origin.scene.OriginAmbientScenesModule
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginDeskGreetingTest {
    private val feet = JobPoint(42.5, 72.0, -37.5)
    private val desks = mapOf(350 to Material.WRITABLE_BOOK, 367 to Material.WRITABLE_BOOK,
        390 to Material.COMPASS, 439 to null, 447 to null)

    @Test
    fun `a recognisable two beat wave keeps the skin, off duty tools, feet and part identities`() {
        assertEquals(desks.keys, Artisan.entries.filter { it.greetsVisitors }.map { it.id }.toSet())
        val skin: () -> ItemStack = { error("the pose must not resolve the profile") }
        val stances = mutableSetOf<JobPoint?>()
        for ((id, item) in desks) for (yaw in listOf(.0, 60.9, -90.0, 88.28, -179.7)) {
            val a = Math.toRadians(yaw)
            val direction = JobPoint(-sin(a), .0, cos(a))
            val eyes = feet.offset(4 * direction.x, 1.62, 4 * direction.z)
            val rest = deskStance(id, scribeWalkingPose(feet, yaw, direction, .0, .0, item), item)
            if (yaw == .0) stances += rest.right
            val side = if (item == null) "right" else "left"
            val hand = "$side-hand"
            val frames = (0..GREETING_TICKS step 2).associateWith { t ->
                val pose = deskGreeting(rest, eyes, item == null, t)
                if (t == 0 || t == GREETING_TICKS) assertEquals(rest, pose)
                if (item != null) assertEquals(rest.right, pose.right)
                assertEquals(feet, pose.feet)
                val parts = scribeActorFrame(id, pose, skin)
                val indexed = parts.associateBy { it.key }
                assertEquals(parts.size, indexed.size)
                assertTrue(parts.size <= 32)
                if (id == 439) assertTrue("nose" in indexed) else assertSame(skin, indexed.getValue("head").item)
                indexed
            }
            val first = frames.getValue(0)
            for ((tick, parts) in frames) {
                assertEquals(first.keys, parts.keys)
                for (boot in listOf("left-boot", "right-boot")) assertEquals(first[boot], parts[boot])
                val grip = parts.getValue(hand).at
                if (tick in 12..34) {
                    assertTrue(grip.y - feet.y in 1.68..1.9)
                    val lateral = -(grip.x - feet.x) * cos(a) - (grip.z - feet.z) * sin(a)
                    assertTrue((if (item == null) lateral else -lateral) > .40)
                    assertTrue(!grip.near(parts.getValue("head").at, .36))
                }
            }
            for (turn in listOf(12, 24)) {
                val inner = frames.getValue(turn).getValue(hand).at
                val outer = frames.getValue(turn + 6).getValue(hand).at
                assertFalse(inner.near(outer, .28))
            }
            for ((previous, next) in frames.values.zipWithNext()) {
                assertTrue(previous.getValue(hand).at.near(next.getValue(hand).at, .35))
                for (key in listOf("$side-sleeve", "$side-cuff", "$side-forearm")) {
                    assertTrue(abs(previous.getValue(key).rotation().dot(next.getValue(key).rotation())) > .83f, key)
                }
            }
            assertEquals(first, frames.getValue(GREETING_TICKS))
        }
        assertEquals(4, stances.size)
    }

    @Test
    fun `only a visible tracked arrival can start a wave and a crowd never queues replies`() {
        val actor = mockk<LivingEntity>()
        val world = mockk<World>()
        every { actor.world } returns world
        val at = feet.inWorld(world)
        val idle = ScribePose(feet, .0, feet.offset(dy = 1.65, dz = 1.0))
        var line = false
        var spectator = true
        var tracked = false
        var distance = -3.0
        fun viewer(): Player = mockk<Player> {
            every { isOnline } returns true
            every { isDead } returns false
            every { gameMode } answers { if (spectator) GameMode.SPECTATOR else GameMode.SURVIVAL }
            every { this@mockk.world } returns world
            every { location } answers { at.clone().add(.0, .0, distance) }
            every { eyeLocation } answers { at.clone().add(.0, 1.62, distance) }
            every { hasLineOfSight(actor) } answers { line }
        }
        every { actor.isTrackedBy(any()) } answers { tracked }
        val first = viewer()
        val second = viewer()
        val wave = OriginDeskGreeting()
        val settings = DeskGreetingSettings()
        var audience = setOf(first)
        fun advance(available: Boolean = true, mainFree: Boolean = true, offFree: Boolean = true) {
            wave.sample(actor, at, audience, true, available, mainFree, offFree, settings)
            if (wave.playing) wave.next(idle)
        }
        repeat(5) { advance() }
        spectator = false
        advance()
        distance = 6.7
        advance()
        tracked = true
        advance()
        assertFalse(wave.playing)
        line = true
        advance()
        assertTrue(wave.playing)
        repeat(21) { advance(); assertTrue(wave.playing) }
        advance()
        assertFalse(wave.playing)
        distance = 7.4
        audience = setOf(first, second)
        repeat(3) { advance() }
        distance = 6.5
        repeat(150) { advance(); assertFalse(wave.playing) }
        verify(exactly = 1) { second.hasLineOfSight(actor) }
        distance = 8.6
        advance()
        distance = 5.0
        advance(mainFree = false)
        assertTrue(wave.playing)
        advance(mainFree = false, offFree = false)
        assertFalse(wave.playing)
        audience = emptySet()
        repeat(110) { advance() }
        audience = setOf(first)
        advance()
        assertTrue(wave.playing)
        advance(available = false)
        assertFalse(wave.playing)
    }

    @Test
    fun `the plaza guide reaches the arrival point and gives only one silent reminder before resting`() {
        val guide = Artisan.GUIDE
        assertEquals(447, guide.id)
        assertEquals("fb8f3d0e-2e02-420f-bcff-4ea6696a8dcb", OriginScribeCast.identities[447].toString())
        assertTrue(guide.id in OriginScribeCast.greetingOnly)
        val world = mockk<World>()
        val actor = mockk<LivingEntity>()
        val viewer = mockk<Player>()
        val at = Location(world, 9.3, 70.0, -4.2, 61f, 0f)
        var distance = 14.0
        every { actor.world } returns world
        every { actor.location } answers { at.clone() }
        every { actor.equipment } returns null
        every { actor.isTrackedBy(viewer) } returns true
        every { viewer.world } returns world
        every { viewer.isOnline } returns true
        every { viewer.isDead } returns false
        every { viewer.gameMode } returns GameMode.SURVIVAL
        every { viewer.isInvisible } returns false
        every { viewer.isSleeping } returns false
        every { viewer.getMetadata("vanished") } returns emptyList()
        every { viewer.hasPermission("group.newbie") } returns true
        every { viewer.hasPermission("group.admin") } returns false
        every { viewer.hasLineOfSight(actor) } returns true
        every { viewer.location } answers { at.clone().add(at.direction.multiply(distance)) }
        every { viewer.eyeLocation } answers { viewer.location.add(.0, 1.62, .0) }
        mockkObject(OriginAmbientScenesModule)
        try {
            every { OriginAmbientScenesModule.busy(guide.id) } returns false
            val motion = OriginScribeFollow(guide.id)
            fun step(scan: Boolean) = motion.sample(actor, scan, false, setOf(viewer))
            val idle = checkNotNull(step(false))
            assertNull(step(true))
            distance = 10.0
            val wave = List(GREETING_TICKS / 2) { checkNotNull(step(it % 4 == 0)) }
            assertTrue(wave.all { it.feet == idle.feet })
            assertTrue(wave.any { it.right!!.y > at.y + 1.68 })
            assertEquals(idle, wave.last())
            repeat(120 - GREETING_TICKS / 2) { assertNull(step(it % 4 == 1)) }
            assertNotNull(step(true))
            assertTrue(motion.waving)
            repeat(GREETING_TICKS / 2 - 1) { assertNotNull(step(it % 4 == 3)) }
            repeat(180) { assertNull(step(it % 4 == 0)) }
            distance = 14.0
            assertNull(step(true))
            distance = 4.0
            assertNotNull(step(true))
            assertTrue(motion.waving)
            motion.pause()
            assertFalse(motion.waving)
            assertEquals(idle, step(false))
        } finally {
            unmockkObject(OriginAmbientScenesModule)
        }
    }

    @Test
    fun `Mateo faces the east aisle while waiting, greeting and returning to waiter duty`() {
        val world = mockk<World>()
        val actor = mockk<LivingEntity>()
        val viewer = mockk<Player>()
        val counter = Location(world, -53.5, 72.0, 57.5, -179.69f, .0f)
        var distance = 12.0
        var free = true
        every { actor.world } returns world
        every { actor.location } answers { counter.clone() }
        every { actor.equipment } returns null
        every { actor.isTrackedBy(viewer) } returns true
        every { viewer.world } returns world
        every { viewer.isOnline } returns true
        every { viewer.isDead } returns false
        every { viewer.gameMode } returns GameMode.SURVIVAL
        every { viewer.hasLineOfSight(actor) } returns true
        every { viewer.location } answers { counter.clone().add(distance, .0, .0) }
        every { viewer.eyeLocation } answers { counter.clone().add(distance, 1.62, .0) }
        mockkObject(OriginAmbientScenesModule, OriginDiningModule, OriginDiningLayout)
        try {
            every { OriginDiningLayout.lifeConfig } returns OriginDiningLifeConfig(
                bars = listOf(DiningBar(439, OriginDiningPoint(-52.5, 73.0625, 56.5))))
            every { OriginAmbientScenesModule.busy(439) } returns false
            every { OriginDiningModule.freeForGesture(439) } answers { free }
            val motion = OriginScribeFollow(439)
            fun step(scan: Boolean) = motion.sample(actor, scan, false, setOf(viewer))
            val rest = checkNotNull(step(false))
            assertEquals(-90.0, rest.yaw)
            assertTrue(rest.look.x > counter.x + .99)
            assertNull(step(true))
            distance = 7.0
            var pose = rest
            repeat(9) { frame ->
                val next = checkNotNull(step(frame % 4 == 0))
                assertTrue(abs(next.yaw - pose.yaw) < 20.0)
                pose = next
            }
            val parts = scribeActorFrame(439, pose).associateBy { it.key }
            val head = parts.getValue("head").rotation().transform(Vector3f(0f, 0f, 1f))
            assertTrue(head.x > .99f)
            assertTrue(abs(pose.yaw + 90) < 13.0)
            assertTrue(pose.right!!.y > counter.y + 1.68)
            assertEquals(rest.feet, pose.feet)
            counter.yaw = 90f
            counter.pitch = 26f
            repeat(GREETING_TICKS / 2 - 9) { pose = checkNotNull(step(false)) }
            assertEquals(rest, pose)
            assertFalse(motion.waving)
            assertNull(step(true))
            motion.reset()
            free = false
            assertEquals(rest, step(false))
            counter.add(.15, .0, .0)
            assertEquals(90.0, checkNotNull(step(false)).yaw)
            assertEquals(-90.0, checkNotNull(step(false)).yaw)
            counter.add(1.0, .0, .0)
            step(false)
            assertEquals(90.0, checkNotNull(step(false)).yaw)
            verify(exactly = 0) { actor.setRotation(any<Float>(), any<Float>()) }
        } finally { unmockkObject(OriginAmbientScenesModule, OriginDiningModule, OriginDiningLayout) }
    }

    @Test
    fun `all three counter interludes keep Mateo's face and chest on the hall side after a look or work lease`() {
        val actor = mockk<LivingEntity>()
        val at = Location(null, -53.5, 72.0, 57.5)
        every { actor.location } answers { at.clone() }
        every { actor.equipment } returns null
        mockkObject(OriginDiningLayout)
        try {
            every { OriginDiningLayout.lifeConfig } returns OriginDiningLifeConfig(
                bars = listOf(DiningBar(439, OriginDiningPoint(-52.5, 73.0625, 56.5))))
            val motion = OriginScribeFollow(439)
            for (native in listOf(-179.69f, 90f, -90f, 5f)) {
                at.yaw = native
                at.pitch = 38f
                motion.reset()
                val idle = checkNotNull(motion.sample(actor, false, false, emptySet()))
                at.yaw += 37f
                assertNull(motion.sample(actor, false, false, emptySet()))
                for (variant in 0..2) {
                    val action = ScribeInterlude(439, variant, idle)
                    while (!action.done) {
                        val frame = action.next()
                        val parts = scribeActorFrame(439, frame.pose).associateBy { it.key }
                        // Folding a napkin pitches the head down. Compare the horizontal facing of the mesh.
                        val face = parts.getValue("head").rotation().transform(Vector3f(0f, 0f, 1f))
                        assertTrue(abs(face.z) < .35 * face.x, "native=$native variant=$variant face=$face")
                        assertTrue(parts.getValue("shirtfront").at.x > parts.getValue("coat").at.x + .10)
                        if (action.done) assertEquals(ArtisanFrame(idle, emptyList()), frame)
                    }
                }
            }
        } finally { unmockkObject(OriginDiningLayout) }
    }

    @Test
    fun `the torso and the original grip turn together for side and rear entrances`() {
        for ((id, item) in desks) for (heading in listOf(90.0, -90.0, 179.0, -179.0)) {
            val idle = deskStance(id, scribeWalkingPose(feet, .0, JobPoint(.0, .0, 1.0), .0, .0, item), item)
            val angle = Math.toRadians(heading)
            val eyes = feet.offset(-sin(angle) * 5, 1.62, cos(angle) * 5)
            val pose = deskGreeting(idle, eyes, item == null, 18)
            assertTrue(abs(pose.yaw - heading) <= 12.01)
            if (item != null) assertTrue(pose.turnedBy(-pose.yaw).right!!.near(idle.right!!, .0001))
            assertEquals(idle, deskGreeting(idle, eyes, item == null, GREETING_TICKS))
        }
    }

    @Test
    fun `the real book stays visible and a working ledger or click interrupts without an idle redraw loop`() {
        MockBukkitTestRuntime.open().use { platform ->
            val world = platform.addSimpleWorld(GUILD_WORLD)
            val actor = mockk<Player>(relaxed = true)
            val reader = mockk<Player>(relaxed = true)
            val book = ItemStack(Material.WRITABLE_BOOK)
            every { actor.world } returns world
            every { actor.location } answers { feet.inWorld(world) }
            every { actor.isTrackedBy(reader) } returns true
            every { actor.equipment.itemInMainHand } returns book
            every { actor.equipment.itemInOffHand } returns ItemStack.empty()
            every { reader.world } returns world
            every { reader.isOnline } returns true
            every { reader.gameMode } returns GameMode.SURVIVAL
            every { reader.location } answers { feet.offset(dz = 3.0).inWorld(world) }
            every { reader.eyeLocation } answers { feet.offset(dy = 1.62, dz = 3.0).inWorld(world) }
            every { reader.hasLineOfSight(actor) } returns true
            var busy = false
            mockkObject(OriginAmbientScenesModule)
            try {
                every { OriginAmbientScenesModule.busy(350) } answers { busy }
                for (interrupt in listOf("work", "click", "disable")) {
                    busy = false
                    val motion = OriginScribeFollow(350)
                    var config = DeskGreetingSettings()
                    fun step(scan: Boolean = true) = motion.sample(actor, scan, false, setOf(reader), config)
                    val idle = checkNotNull(step(false))
                    repeat(5) { assertNotNull(step()) }
                    val raised = checkNotNull(step())
                    assertTrue(raised.left!!.y > feet.y + 1.7)
                    assertEquals(idle.right, raised.right)
                    assertSame(book, motion.held(raised).single().stack())
                    when (interrupt) {
                        "work" -> busy = true
                        "click" -> motion.pause()
                        else -> config = config.copy(enabled = false)
                    }
                    assertEquals(idle, step(false))
                    busy = false
                    repeat(140) { assertNull(step()) }
                }
            } finally { unmockkObject(OriginAmbientScenesModule) }
        }
    }
}
