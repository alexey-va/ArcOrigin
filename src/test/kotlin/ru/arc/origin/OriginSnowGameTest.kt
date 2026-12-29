package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.MainHand
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class OriginSnowGameTest : StringSpec({
    beforeSpec { Tasks.install(TestTaskScheduler()) }
    afterSpec { Tasks.reset() }

    "both buttons take only owned drifts, one gesture makes one prop, switching slots keeps the snow" {
        failOnUnsupportedMockBukkitOperation {
          MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val player = object : PlayerMock(paper.server, "Visitor") {
                override fun getBodyYaw() = location.yaw
                override fun getPitch() = location.pitch
                override fun getHeight() = 1.8
                override fun getMainHand() = MainHand.RIGHT
            }.also(paper.server::addPlayer)
            player.teleport(Location(world, -22.0, 67.0, 4.0))
            val block = world.getBlockAt(-24, 67, 6)
            block.type = Material.SNOW
            val other = world.getBlockAt(-24, 67, 5)
            other.type = Material.SNOW
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            val models = mutableListOf<PacketBlockDisplay>()
            every { renderer.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also { models.add(it) }
            }
            OriginSnowGame(world, renderer, { if (it == block) 1 else null }) { null }.use { game ->
                for ((mode, action) in listOf(GameMode.SURVIVAL to Action.RIGHT_CLICK_BLOCK,
                        GameMode.CREATIVE to Action.LEFT_CLICK_BLOCK)) {
                    player.gameMode = mode
                    game.protect(player, other) shouldBe false
                    game.input(player.uniqueId) shouldBe false
                    val click = PlayerInteractEvent(player, action, null, block, BlockFace.UP, EquipmentSlot.HAND)
                    game.onBlock(click)
                    click.useInteractedBlock() shouldBe org.bukkit.event.Event.Result.DENY
                    game.protect(player, block) shouldBe true
                    game.onBlock(click)
                    models.size shouldBe OriginSnowEffect.ball().size * 2
                    game.input(player.uniqueId) shouldBe true
                    repeat(4) { game.tick() }
                    game.onSlot(PlayerItemHeldEvent(player, 0, 1))
                    game.input(player.uniqueId) shouldBe false
                    models.forEach { model -> verify(exactly = 1) { model.remove() } }
                    models.clear()
                    block.type shouldBe Material.SNOW
                    player.inventory.itemInMainHand.type.isAir shouldBe true
                }
                player.gameMode = GameMode.SPECTATOR
                game.protect(player, block) shouldBe false
            }
          }
        }
    }

    "received hits refresh one label, the fifth caps harmless vanilla frost, leaving releases it" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val renderer = mockk<PaperPacketDisplays>()
            val label = mockk<PacketTextDisplay>(relaxed = true)
            every { renderer.spawnText(any(), any()) } returns label
            val player = mockk<Player>()
            val id = UUID.randomUUID()
            var frost = 0
            every { player.maxFreezeTicks } returns 140
            every { player.freezeTicks } answers { frost }
            every { player.freezeTicks = any() } answers { frost = firstArg() }
            every { player.isOnline } returns true
            val at = Location(world, .0, 70.0, .0)
            val target = SnowTarget(id, player, player) { at }
            val scores = OriginSnowScores(renderer)
            val strength = (1..7).map { count ->
                scores.hit(target, count * 1000L)
                frost
            }
            strength shouldBe listOf(27, 54, 81, 108, 136, 136, 136)
            PlainTextComponentSerializer.plainText().serialize(snowHitsLabel(3)) shouldBe "3 ❄"
            verify(exactly = 1) { renderer.spawnText(any(), any()) }
            verify(exactly = 1) { label.text(snowHitsLabel(7)) }
            scores.tick(36_999)
            verify(exactly = 0) { label.remove() }
            scores.tick(37_000)
            verify(exactly = 1) { label.remove() }
            scores.hit(target, 37_010)
            frost shouldBe 27
            scores.leave(id)
            frost shouldBe 0
            frost = 20
            scores.hit(target, 40_000)
            frost shouldBe 27
            scores.leave(id)
            frost shouldBe 20
            scores.close()
            verify(exactly = 3) { label.remove() }
        }
    }

    "a flight reaches Santa once after turning away, a wall or an unsent chunk prevents it" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = OddJobWorld().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                var known = true
                val player = object : PlayerMock(paper.server, "Pitcher") {
                    override fun getBodyYaw() = location.yaw
                    override fun getHeight() = 1.8
                    override fun getMainHand() = MainHand.RIGHT
                    override fun isChunkSent(chunkKey: Long) = known
                }.also(paper.server::addPlayer)
                val feet = Location(world, 4.0, 67.0, 2.0)
                val actor = OriginPlazaProp("arc_frost:ded_moroz", 4.0, 67.53125, 10.74, 180f, 1.0625f, 1.0625f, false)
                val santa = mockk<OriginSantaScene>(relaxUnitFun = true)
                every { santa.near(any(), any()) } returns true
                every { santa.crown() } returns Location(world, actor.x, actor.y + 1.7, actor.z)
                every { santa.hitDistance(any(), any(), any()) } answers {
                    OriginSantaPose.REST.hitDistance(actor, firstArg(), secondArg(), thirdArg())
                }
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val scores = OriginSnowScores(renderer)
                OriginSnowFlights(world, renderer, scores) { santa }.use { flights ->
                    player.teleport(feet)
                    flights.launch(player)
                    player.teleport(feet.clone().apply { yaw = 180f })
                    repeat(5) { flights.tick(0) }
                    verify(exactly = 0) { santa.onHit(any(), any()) }
                    repeat(20) { flights.tick(0) }
                    verify(exactly = 1) { santa.onHit(null, player) }
                    player.teleport(feet)
                    flights.launch(player)
                    world.obstruction = RayTraceResult(Vector(4.0, 68.3, 2.7))
                    repeat(15) { flights.tick(0) }
                    world.obstruction = null
                    known = false
                    flights.launch(player)
                    repeat(15) { flights.tick(0) }
                    verify(exactly = 1) { santa.onHit(null, player) }
                    verify(exactly = 1) { renderer.spawnText(any(), any()) }
                }
                scores.close()
            }
        }
    }

    "a flying snowball crosses the crosshair, falls and cannot follow a moving target" {
        val hand = JobPoint(-.35, 1.15, .55)
        val eye = JobPoint(.0, 1.62, .0)
        val outbound = SnowArc.thrown(hand, eye, JobPoint(.0, .0, 1.0))
        outbound.point(0).near(hand, .000001) shouldBe true
        outbound.point(2).x shouldBe .0
        outbound.point(9).y shouldBe eye.y
        (outbound.point(18).y < eye.y) shouldBe true
        val target = JobPoint(.2, 1.2, 8.0)
        val reply = SnowArc.reply(hand, target)
        reply.point(0).near(hand, .000001) shouldBe true
        reply.point(reply.ticks - 4).near(target, .000001) shouldBe true
        (0..reply.ticks).none { reply.point(it).near(target.offset(dx = 1.5), .55) } shouldBe true
    }

    "Santa lets go once during the gesture and a departing thrower gets no delayed shot" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val player = paper.server.addPlayer("Thrower")
            player.teleport(Location(world, -22.0, 67.0, 4.0))
            val actor = OriginPlazaProp("arc_frost:ded_moroz", -25.1, 67.53125, 8.74, 60f, 1.0625f, 1.0625f, false)
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            val releases = mutableListOf<Pair<Player, JobPoint>>()
            OriginSantaReturn(world, actor, renderer) { who, from -> releases.add(who to from) }.use { pose ->
                pose.challenge(player)
                repeat(9) { pose.frame(OriginSantaPose.REST) }
                releases.size shouldBe 0
                val release = pose.frame(OriginSantaPose.REST)
                releases.single() shouldBe (player to release.snowballCenter(actor))
                repeat(14) { pose.frame(OriginSantaPose.REST) }
                releases.size shouldBe 1
                pose.challenge(player)
                repeat(6) { pose.frame(OriginSantaPose.REST) }
                pose.leave(player.uniqueId)
                repeat(14) { pose.frame(OriginSantaPose.REST) }
                releases.size shouldBe 1
            }
        }
    }

    "a real snowball hits the nearest face and a sidestep or spectator mode avoids the impact" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld(GUILD_WORLD)
            val player = paper.server.addPlayer("Target")
            val at = Location(world, -22.0, 67.0, 4.0)
            player.teleport(at)
            val ray = Vector(.0, .0, 1.0)
            val from = Vector(-22.0, 68.3, 3.0)
            fun contact() = snowPlayerContact(world, player, from, ray, 1.08)
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                player.gameMode = mode
                contact()?.target?.key shouldBe player.uniqueId
            }
            player.gameMode = GameMode.SPECTATOR
            contact() shouldBe null
            player.gameMode = GameMode.SURVIVAL
            player.teleport(at.clone().add(1.0, .0, .0))
            contact() shouldBe null
        }
    }
})
