package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.verify
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.Block
import org.bukkit.entity.Interaction
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.worldcontent.BreweryTableDialogs
import java.nio.file.Files
import java.util.UUID
import kotlin.math.abs

class FairMugTest : StringSpec({
    beforeSpec { OriginDiningLayout.load(Files.createTempDirectory("fair-mug")) }

    "the brewery includes seated guests without a meal and only its own service staff" {
        val venue = checkNotNull(OriginDiningLayout.routeProfile(Location(null, -3.5, 70.0, 51.5)))
        OriginDiningLayout.guestIds(venue).toSet() shouldBe setOf(407, 408, 416, 417, 418, 419, 420)
        OriginDiningLayout.waitersFor(BreweryTableDialogs.Menu.FOOD) shouldBe setOf(410)
    }

    "each supported mug is shared, independent of the counter and unavailable until refilled" {
        MockBukkitTestRuntime.open().use {
            MugBar().use { bar ->
                val supports = bar.furniture()
                val player = bar.thrower
                val rival = tavernGuest(UUID(5, 1), Location(bar.world, .5, 70.0, 44.5))
                fun available() = bar.act.targets(rival).map { it.key }.toSet()
                bar.walk(.5, 44.5)
                bar.advance(1)
                val all = available()
                all.size shouldBe 10
                all.count { it.startsWith("rail-") } shouldBe 3
                all.count { it.startsWith("table-") } shouldBe 3
                all.count { it.startsWith("stage-") } shouldBe 2
                bar.act.click(player, "stage-west")
                bar.act.owns(player.uniqueId) shouldBe true
                bar.act.click(rival, "stage-west")
                bar.act.owns(rival.uniqueId) shouldBe false
                available() shouldBe all - "stage-west"
                bar.act.click(rival, "stage-south")
                bar.act.owns(rival.uniqueId) shouldBe true
                bar.act.leave(rival.uniqueId)
                bar.act.leave(player.uniqueId)
                bar.advance(99)
                available() shouldBe all - "stage-west" - "stage-south"
                bar.advance(1)
                available() shouldBe all
                supports.remove(Triple(1, 70, 44))
                bar.act.click(player, "stage-west")
                bar.act.owns(player.uniqueId) shouldBe false
                supports[Triple(-16, 71, 40)] = Material.LANTERN
                bar.advance(10)
                available() shouldBe all - "stage-west" - "table-north"
                every { bar.world.isChunkLoaded(-2, any()) } returns false
                bar.advance(10)
                available() shouldBe all - "stage-west" - "table-north" - "rail-west" - "rail-north"
                bar.viewers = emptyList()
                bar.advance(10)
                available().size shouldBe 2
            }
        }
    }

    "an east table click keeps its native target when the stage comes into view" {
        MockBukkitTestRuntime.open().use {
            MugBar().use { bar ->
                bar.furniture()
                val player = bar.thrower
                bar.walk(-5.31, 46.5)
                bar.advance(1)
                val mugs = bar.act.targets(player)
                val east = mugs.single { it.key == "table-east" }
                val stage = mugs.single { it.key == "stage-west" }
                var available = listOf(mugs.first(), east, stage)
                every { bar.fair.targets(player) } answers {
                    available.filter { it.center.distanceSquared(player.eyeLocation) < 7 * 7 }.map { bar.act to it }
                }
                val frames = mutableListOf<SpatialControlFrame<UUID, String>>()
                mockkConstructor(PaperSpatialControls::class) {
                    every { anyConstructed<PaperSpatialControls<UUID, String>>().apply(any(), capture(frames)) } returns Unit
                    FairInput(mockk(relaxed = true), bar.fair).use { input ->
                        fun update(t: Int) = input.tick(t, listOf(player))
                        update(2)
                        fun SpatialControlFrame<UUID, String>.table() =
                            controls.filter { "table-east" in it.key }.map { it.key to it.nativeTarget }
                        val table = frames.last().table()
                        table.size shouldBe 2
                        bar.walk(-4.5, 46.5)
                        bar.aim(east.center)
                        update(4)
                        available = listOf(east, stage)
                        update(6)
                        verify(exactly = 0) { anyConstructed<PaperSpatialControls<UUID, String>>().clear(any()) }
                        frames.size shouldBe 3
                        frames.map { f -> f.controls.any { "stage-west" in it.key } } shouldBe listOf(false, true, true)
                        for (frame in frames) {
                            frame.context shouldBe player.uniqueId
                            frame.table() shouldBe table
                        }
                        bar.act.click(player, east.key)
                        update(8)
                        frames.last().controls.single().key shouldBe "aim"
                        verify(exactly = 1) { anyConstructed<PaperSpatialControls<UUID, String>>().clear(any()) }
                    }
                }
            }
        }
    }

    "a plate only yields to a direct unobstructed aim at its own mug from a free player" {
        MockBukkitTestRuntime.open().use {
            MugBar().use { bar ->
                bar.furniture()
                bar.walk(-15.5, 43.5)
                val player = bar.thrower
                bar.advance(1)
                val mug = bar.act.targets(player).single { it.key == "table-north" }
                val plate = BoundingBox(-16.4, 70.85, 39.6, -14.6, 72.65, 41.4)
                every { bar.fair.targets(player) } answers {
                    if (bar.fair.free(player)) listOf(bar.act to mug) else emptyList()
                }
                FairInput(mockk(relaxed = true), bar.fair).use { input ->
                    bar.aim(Location(bar.world, -15.5, 71.06, 40.5))
                    input.takeAtPlate(player, plate) shouldBe false
                    bar.aim(mug.center)
                    input.takeAtPlate(player, plate.clone().shift(.0, .0, 7.0)) shouldBe false
                    bar.wall = BoundingBox(-17.0, 70.0, 41.5, -14.0, 73.0, 42.0)
                    input.takeAtPlate(player, plate) shouldBe false
                    bar.wall = null
                    every { bar.fair.free(player) } returns false
                    input.takeAtPlate(player, plate) shouldBe false
                    every { bar.fair.free(player) } returns true
                    input.takeAtPlate(player, plate) shouldBe true
                    input.mugInput(player.uniqueId) shouldBe true
                    bar.act.owns(player.uniqueId) shouldBe true
                    verify(exactly = 1) { bar.fair.carry(player, any()) }
                }
            }
        }
    }

    "a direct Citizens click and its duplicate packets launch once and never open service" {
        MockBukkitTestRuntime.open().use {
            for (button in listOf("attack", "use", "use-at", "plate")) {
                MugBar().use { bar ->
                    val player = bar.thrower
                    val actor = if (button == "plate") mockk<Interaction>(relaxed = true) else bar.actor
                    val id = player.uniqueId
                    val input = FairInput(mockk(relaxed = true), bar.fair)
                    input.use {
                        bar.take()
                        input.mugInput(id) shouldBe true
                        val use = PlayerInteractEntityEvent(player, actor, EquipmentSlot.HAND)
                        val at = PlayerInteractAtEntityEvent(player, actor, Vector(), EquipmentSlot.HAND)
                        val attack = mockk<PrePlayerAttackEntityEvent>(relaxUnitFun = true)
                        every { attack.player } returns player
                        every { attack.attacked } returns actor
                        input.onUse(PlayerInteractEntityEvent(player, actor, EquipmentSlot.OFF_HAND))
                        bar.act.owns(id) shouldBe true
                        when (button) {
                            "attack" -> input.onAttack(attack)
                            "use" -> input.onUse(use)
                            else -> input.onUseAt(at)
                        }
                        bar.act.owns(id) shouldBe false
                        input.onUseAt(at)
                        input.onUse(use)
                        use.isCancelled shouldBe true
                        at.isCancelled shouldBe true
                        if (button == "attack") verify(exactly = 1) { attack.isCancelled = true }
                        verify(exactly = 1) { bar.world.playSound(any<Location>(), Sound.ENTITY_SNOWBALL_THROW, any(), any()) }
                        verify(exactly = 0) { bar.fair.leave(id) }
                        input.mugInput(id) shouldBe true
                        input.tick(4, emptyList())
                        input.mugInput(id) shouldBe false
                        val ordinary = PlayerInteractEntityEvent(player, actor, EquipmentSlot.HAND)
                        input.onUse(ordinary)
                        ordinary.isCancelled shouldBe false
                    }
                }
            }
        }
    }

    "a waiter crossing the arc after release intercepts it before it reaches the floor" {
        MockBukkitTestRuntime.open().use {
            MugBar(waiter = true).use { bar ->
                bar.faceNorth()
                bar.pos.set(-3.0, 70.0, 39.5)
                bar.launch()
                bar.advance(4)
                bar.pos.x = -5.0
                bar.advance(28)
                verify(exactly = 1) { bar.actor.playHurtAnimation(any()) }
                (bar.hits.single().distance(bar.pos.clone().add(.0, 1.5, .0)) < .8) shouldBe true
            }
        }
    }

    "the outer guest and the waiter at home both react only after contact, keeping their seat and route" {
        MockBukkitTestRuntime.open().use {
            for (waiter in listOf(false, true)) MugBar(waiter).use { bar ->
                bar.launch()
                bar.advance(5)
                verify(exactly = 0) { bar.actor.playHurtAnimation(any()) }
                verify(exactly = 0) { bar.thrower.playSound(any<Location>(), Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, any(), any()) }
                bar.advance(35)
                verify(exactly = 1) { bar.actor.playHurtAnimation(any()) }
                verify(exactly = 1) { bar.thrower.playSound(any<Location>(), Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, .64f, 1.65f) }
                verify(exactly = FairTavernModel.foam.size) { bar.block.attachTo(bar.actor) }
                verify(exactly = 1) { bar.fair.say(match { it.distanceSquared(bar.pos) < 6 }, any(), false, any()) }
                verify(exactly = 0) {
                    bar.actor.damage(any<Double>())
                    bar.actor.leaveVehicle()
                    bar.actor.teleport(any<Location>())
                    bar.actor.setRotation(any<Float>(), any<Float>())
                }
                bar.hits.size shouldBe 1
                (bar.hits.single().distance(bar.pos.clone().add(.0, 1.48, .0)) < .8) shouldBe true
                bar.advance(50)
                bar.hits.size shouldBe 1
            }
        }
    }

    "a mug survives the walk between tables and can be thrown beside either end of the hall" {
        MockBukkitTestRuntime.open().use {
            for (waiter in listOf(false, true)) MugBar(waiter).use { bar ->
                bar.take()
                val id = bar.thrower.uniqueId
                val aisle = if (waiter) listOf(.5 to 50.5, 2.5 to 53.0)
                    else listOf(-15.5 to 48.5, -21.5 to 36.5, -16.5 to 43.5)
                for ((x, z) in aisle) {
                    bar.walk(x, z)
                    bar.act.inRange(id, bar.thrower.location) shouldBe true
                    bar.advance(2)
                    bar.act.owns(id) shouldBe true
                }
                bar.act.click(bar.thrower, "")
                bar.advance(12)
                verify(exactly = 1) { bar.actor.playHurtAnimation(any()) }
                verify(exactly = 1) { bar.fair.drop(id) }
            }
        }
    }

    "the public street, kitchen and other restaurant all end carrying before the next click" {
        MockBukkitTestRuntime.open().use {
            for ((x, z) in listOf(3.0 to 50.5, .5 to 56.0, -54.5 to 44.5)) MugBar().use { bar ->
                bar.take()
                val id = bar.thrower.uniqueId
                bar.walk(x, z)
                bar.advance(1)
                bar.act.owns(id) shouldBe false
                bar.act.click(bar.thrower, "")
                verify(exactly = 1) { bar.fair.drop(id) }
                verify(exactly = 0) { bar.world.playSound(any<Location>(), Sound.ENTITY_SNOWBALL_THROW, any(), any()) }
            }
        }
    }

    "a wall wins over a diner, a dodged throw falls to the floor, and leaving only cancels reactions" {
        MockBukkitTestRuntime.open().use {
            for (outcome in listOf("wall", "dodge", "leave")) MugBar().use { bar ->
                if (outcome == "wall") bar.wall = BoundingBox(-10.0, 69.0, 35.0, -9.75, 76.0, 55.0)
                bar.launch()
                if (outcome == "dodge") bar.pos.z += 4
                if (outcome == "leave") bar.viewers = emptyList()
                bar.advance(2)
                bar.viewers = listOf(bar.thrower)
                bar.advance(48)
                verify(exactly = 0) { bar.thrower.playSound(any<Location>(), Sound.BLOCK_NOTE_BLOCK_SNARE, SoundCategory.PLAYERS, any(), any()) }
                verify(exactly = 0) { bar.actor.playHurtAnimation(any()) }
                verify(exactly = 0) { bar.block.attachTo(bar.actor) }
                val hit = bar.hits.single()
                when (outcome) {
                    "wall" -> (abs(hit.x - (-9.75 + .17)) < 1e-6) shouldBe true
                    "dodge" -> (abs(hit.y - 70.17) < 1e-6) shouldBe true
                    else -> verify(exactly = 0) { bar.fair.say(any(), any(), false, any()) }
                }
            }
        }
    }

    "each face keeps the last mug and every shard on the visible side of the impact" {
        for (face in listOf(BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            val contact = JobPoint(.0, .0, .0)
            val normal = JobPoint(face.modX.toDouble(), face.modY.toDouble(), face.modZ.toDouble())
            val flight = FairTavernFlight(normal * 4.0, contact, surface = face)
            (flight.center(flight.hitTick - 1).dot(normal) > .14) shouldBe true
            for (age in flight.hitTick until flight.hitTick + 10) {
                flight.frame(age).all { it.at.dot(normal) >= .16 } shouldBe true
            }
            flight.frame(flight.hitTick + 10).isEmpty() shouldBe true
        }
    }
})

private class MugBar(waiter: Boolean = false) : AutoCloseable {
    val world = mockk<World>(relaxed = true)
    val fair = mockk<FairPlay>(relaxUnitFun = true)
    val block = mockk<PacketBlockDisplay>(relaxed = true)
    val pos = if (waiter) Location(world, 2.5, 70.0, 54.5) else Location(world, -16.5, 70.4, 40.5)
    val actor = tavernGuest(UUID(3, 3), pos)
    private val from = Location(world, -5.0, 70.0, 48.5)
    val thrower = tavernGuest(UUID(1, 1), from)
    var viewers = listOf(thrower)
    val hits = mutableListOf<Location>()
    var wall: BoundingBox? = null
    val act: FairTavern
    private var now = 0

    init {
        walk(from.x, from.z)
        every { actor.isValid } returns true
        every { actor.isOnline } returns false
        every { actor.isInsideVehicle } returns !waiter
        every { actor.hasMetadata("NPC") } returns true
        every { world.players } answers { viewers }
        every { world.rayTraceBlocks(any(), any(), any(), any(), any()) } answers {
            wall?.rayTrace(firstArg<Location>().toVector(), secondArg(), thirdArg())
        }
        every { world.playSound(any<Location>(), Sound.BLOCK_DECORATED_POT_SHATTER, any(), any()) } answers {
            hits.add(firstArg())
            Unit
        }
        val renderer = tavernRenderer()
        every { renderer.spawnBlock(any(), any()) } returns block
        every { fair.renderer } returns renderer
        every { fair.free(any()) } returns true
        every { fair.eligible(thrower) } returns true
        every { fair.targets(thrower) } returns emptyList()
        every { fair.blocksInput(any()) } returns false
        every { fair.occupied(any()) } returns false
        act = FairTavern(fair, Location(world, -5.0, 71.0, 52.43, 180f, 0f)) {
            listOf(FairMugDiner(if (waiter) 410 else 416, actor, waiter))
        }
        every { fair.owner(any()) } answers { act.takeIf { it.owns(firstArg()) } }
    }

    fun take() = act.click(thrower, act.targets(thrower).first().key)
    fun aim(target: Location) {
        from.direction = target.toVector().subtract(thrower.eyeLocation.toVector())
    }
    fun furniture(): MutableMap<Triple<Int, Int, Int>, Material> {
        val blocks = mutableMapOf<Triple<Int, Int, Int>, Material>()
        for ((x, z) in listOf(-23 to 49, -20 to 35, 1 to 38)) blocks[Triple(x, 70, z)] = Material.ANVIL
        for ((x, z) in listOf(-16 to 40, -16 to 47, -3 to 46)) blocks[Triple(x, 70, z)] = Material.STRIPPED_SPRUCE_LOG
        for ((x, z) in listOf(1 to 44, 2 to 45)) blocks[Triple(x, 70, z)] = Material.NOTE_BLOCK
        val cache = mutableMapOf<Triple<Int, Int, Int>, Block>()
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            val point = Triple(firstArg<Int>(), secondArg<Int>(), thirdArg<Int>())
            cache.getOrPut(point) { mockk { every { type } answers { blocks[point] ?: Material.AIR } } }
        }
        return blocks
    }
    fun walk(x: Double, z: Double) {
        from.set(x, from.y, z)
        from.direction = pos.toVector().subtract(from.toVector()).add(Vector(.0, -.14, .0))
    }
    fun faceNorth() {
        from.yaw = 180f
        from.pitch = 0f
    }
    fun launch() {
        take()
        act.click(thrower, "")
    }
    fun advance(ticks: Int) = repeat(ticks) { act.tick(++now, viewers) }
    override fun close() = act.close()
}
