package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.Interaction
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.paper.display.PacketBlockDisplay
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
                bar.advance(35)
                verify(exactly = 1) { bar.actor.playHurtAnimation(any()) }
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
