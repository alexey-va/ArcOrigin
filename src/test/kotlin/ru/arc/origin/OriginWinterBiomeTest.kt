package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Chunk
import org.bukkit.WeatherType
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.origin.OriginWinterAtmosphere.Settings
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CancellationException
import io.kotest.assertions.throwables.shouldThrow

class OriginWinterBiomeTest : FreeSpec({
    "palette precedes snowfall, stays local, coalesces chunk resends and is restored on disable" {
        MockBukkitTestRuntime.open().use {
            val fixture = WinterFixture()
            val visitor = fixture.visitor()
            val winter = fixture.start()
            winter.tick(1)
            visitor.weather shouldBe null
            fixture.updates.size shouldBe 0

            // Negative fractional positions must round down to the actual chunk.
            for (x in -5..5) for (z in -5..5) visitor.sent += Chunk.getChunkKey(x, z)
            winter.loaded(visitor.player, fixture.chunk(-1, -1))
            winter.tick(2)
            fixture.actions shouldBe listOf("snow", "downfall")
            val touched = fixture.updates.single()
            touched.size shouldBe 25
            touched.toSet() shouldBe (-3..1).flatMap { x -> (-3..1).map { z -> Chunk.getChunkKey(x, z) } }.toSet()
            repeat(80) { winter.tick(it + 3) }
            fixture.updates.size shouldBe 1
            verify(exactly = 1) { visitor.player.setPlayerWeather(WeatherType.DOWNFALL) }

            val near = fixture.chunk(0, 1)
            winter.loaded(visitor.player, near)
            winter.loaded(visitor.player, near)
            winter.loaded(visitor.player, fixture.chunk(3, 0))
            winter.tick(83)
            fixture.updates.last() shouldBe listOf(near.chunkKey)
            fixture.updates.size shouldBe 2
            winter.unloaded(visitor.player, near)
            visitor.sent -= near.chunkKey
            winter.clear()
            winter.clear()
            fixture.actions shouldBe listOf("snow", "downfall", "snow", "reset", "restore")
            fixture.restored.single().toSet() shouldBe touched.toSet() - near.chunkKey
            visitor.weather shouldBe null
            verify(exactly = 0) { fixture.world.getChunkAt(any<Int>(), any<Int>()) }
        }
    }

    "a fast teleport with a small view distance pauses precipitation until the destination is sent" {
        MockBukkitTestRuntime.open().use {
            val fixture = WinterFixture()
            val visitor = fixture.visitor()
            visitor.sent += Chunk.getChunkKey(-1, -1)
            val winter = fixture.start()
            winter.tick(1)
            visitor.weather shouldBe WeatherType.DOWNFALL
            visitor.x = 160.5
            visitor.z = -48.1
            winter.tick(2)
            visitor.weather shouldBe null
            val newChunk = fixture.chunk(10, -4)
            visitor.sent += newChunk.chunkKey
            winter.loaded(visitor.player, newChunk)
            winter.tick(3)
            visitor.weather shouldBe WeatherType.DOWNFALL
            fixture.updates.last() shouldBe listOf(newChunk.chunkKey)

            // Arriving in another world discards the old client cache. Never paint the new one.
            visitor.world = mockk()
            winter.leave(visitor.player)
            winter.loaded(visitor.player, newChunk)
            winter.update(visitor.player)
            winter.tick(4)
            winter.clear()
            visitor.weather shouldBe null
            fixture.restored.size shouldBe 0
            fixture.actions shouldBe listOf("snow", "downfall", "reset", "snow", "downfall", "reset")
        }
    }

    "weather from CMI or an incident belongs to that owner, including a change during the visit" {
        MockBukkitTestRuntime.open().use {
            val fixture = WinterFixture()
            val clear = fixture.visitor(WeatherType.CLEAR)
            val wet = fixture.visitor(WeatherType.DOWNFALL)
            val visitor = fixture.visitor()
            val npc = fixture.visitor()
            every { npc.player.hasMetadata("NPC") } returns true
            for (viewer in listOf(clear, wet, visitor, npc)) viewer.sent += Chunk.getChunkKey(-1, -1)
            val winter = fixture.start()
            winter.tick(1)
            clear.weather shouldBe WeatherType.CLEAR
            wet.weather shouldBe WeatherType.DOWNFALL
            npc.weather shouldBe null
            fixture.updates.size shouldBe 2
            visitor.weather = WeatherType.CLEAR
            clear.weather = null
            winter.tick(20)
            clear.weather shouldBe WeatherType.DOWNFALL
            winter.clear()
            clear.weather shouldBe null
            visitor.weather shouldBe WeatherType.CLEAR
            wet.weather shouldBe WeatherType.DOWNFALL
            verify(exactly = 0) { visitor.player.resetPlayerWeather() }
            verify(exactly = 0) { wet.player.resetPlayerWeather() }
            verify(exactly = 0) { wet.player.setPlayerWeather(any()) }
            verify(exactly = 0) { npc.player.isChunkSent(any<Long>()) }
        }
    }

    "a failed palette retires this player's snowfall, leaves other viewers working and recovers on re-entry" {
        MockBukkitTestRuntime.open().use {
            val fixture = WinterFixture()
            val first = fixture.visitor()
            val second = fixture.visitor()
            for (visitor in listOf(first, second)) visitor.sent += Chunk.getChunkKey(-1, -1)
            val winter = fixture.start()
            winter.tick(1)
            fixture.fail = first.player
            val next = fixture.chunk(0, -1)
            for (visitor in listOf(first, second)) {
                visitor.sent += next.chunkKey
                winter.loaded(visitor.player, next)
            }
            repeat(40) { winter.tick(it + 2) }
            first.weather shouldBe null
            second.weather shouldBe WeatherType.DOWNFALL
            fixture.failures shouldBe 1
            fixture.restored.size shouldBe 1
            fixture.fail = null
            winter.leave(first.player)
            winter.update(first.player)
            winter.tick(42)
            first.weather shouldBe WeatherType.DOWNFALL
            winter.clear()
            second.weather shouldBe null
            first.weather shouldBe null
        }
    }

    "a cancelled scene is not converted into successful startup" {
        MockBukkitTestRuntime.open().use {
            val fixture = WinterFixture()
            val winter = OriginWinterAtmosphere { throw CancellationException() }
            shouldThrow<CancellationException> { winter.start(Settings(13_000, true), fixture.world) }
        }
    }
})

private class WinterFixture : OriginWinterBiomes {
    val world = mockk<World>()
    val actions = mutableListOf<String>()
    val updates = mutableListOf<List<Long>>()
    val restored = mutableListOf<List<Long>>()
    var fail: Player? = null
    var failures = 0
    private val players = mutableListOf<Player>()

    init {
        every { world.name } returns GUILD_WORLD
        every { world.players } returns players
    }

    fun visitor(weather: WeatherType? = null) = WinterVisitor(world, weather, actions).also { players += it.player }

    fun start() = OriginWinterAtmosphere { this }.also { it.start(Settings(13_000, true), world) }

    fun chunk(cx: Int, cz: Int) = mockk<Chunk> {
        every { world } returns this@WinterFixture.world
        every { x } returns cx
        every { z } returns cz
        every { chunkKey } returns Chunk.getChunkKey(cx, cz)
    }

    override fun snow(player: Player, keys: List<Long>) {
        if (player === fail) {
            failures++
            throw IllegalStateException("send failed")
        }
        actions += "snow"
        updates += keys.toList()
    }

    override fun restore(player: Player, keys: Collection<Long>) {
        actions += "restore"
        restored += keys.toList()
    }
}

private class WinterVisitor(var world: World, var weather: WeatherType?, actions: MutableList<String>) {
    var x = -.5
    var z = -.5
    val sent = mutableSetOf<Long>()
    val player = mockk<Player>()
    init {
        every { player.world } answers { world }
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.x } answers { x }
        every { player.z } answers { z }
        every { player.isOnline } returns true
        every { player.isDead } returns false
        every { player.isPlayerTimeRelative } returns false
        every { player.hasMetadata("NPC") } returns false
        every { player.isChunkSent(any<Long>()) } answers { firstArg<Long>() in sent }
        every { player.playerWeather } answers { weather }
        every { player.setPlayerWeather(any()) } answers { weather = firstArg(); actions += "downfall" }
        every { player.resetPlayerWeather() } answers { weather = null; actions += "reset" }
    }
}
