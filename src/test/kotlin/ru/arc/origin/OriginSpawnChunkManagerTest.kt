package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.World
import ru.arc.origin.api.ArcOriginChunkLeases
import java.util.UUID
import java.util.concurrent.CompletableFuture

class OriginSpawnChunkManagerTest : StringSpec({
    beforeTest { mockkStatic(Bukkit::class) }
    afterTest { unmockkStatic(Bukkit::class) }

    "already loaded chunks finish one plan without a nested pump per completion" {
        val fixture = ChunkPlanFixture(64)
        val chunk = mockk<Chunk>()
        every { fixture.world.getChunkAtAsync(any<Int>(), any<Int>(), false) } returns
            CompletableFuture.completedFuture(chunk)
        fixture.manager.apply(fixture.config)
        fixture.acquired.toSet().size shouldBe 64
        verify(atMost = 4) { Bukkit.getWorld("origin") }

        fixture.manager.apply(fixture.config)
        fixture.acquired.size shouldBe 64
        fixture.closed.size shouldBe 0
        fixture.manager.shutdown()
        fixture.closed.toSet() shouldBe fixture.acquired.toSet()
        fixture.closed.size shouldBe 64
    }

    "pending chunks respect the limit, retry failures and ignore late completions after shutdown" {
        val fixture = ChunkPlanFixture(3)
        val chunk = mockk<Chunk>()
        val loads = mutableListOf<CompletableFuture<Chunk>>()
        every { fixture.world.getChunkAtAsync(any<Int>(), any<Int>(), false) } answers {
            CompletableFuture<Chunk>().also { loads.add(it) }
        }
        fixture.manager.apply(fixture.config)
        loads.size shouldBe 2
        loads[0].completeExceptionally(IllegalStateException("chunk unavailable"))
        loads.size shouldBe 3
        loads[1].complete(chunk)
        loads.size shouldBe 4
        loads[3].complete(chunk)
        fixture.acquired.toSet().size shouldBe 2
        fixture.manager.shutdown()
        loads[2].complete(chunk)
        fixture.acquired.size shouldBe 2
        fixture.closed shouldBe fixture.acquired
        loads.size shouldBe 4
    }
})

private class ChunkPlanFixture(size: Int) {
    val world = mockk<World>()
    val config = mockk<OriginSpawnConfig>()
    val acquired = mutableListOf<OriginChunkKey>()
    val closed = mutableListOf<OriginChunkKey>()
    val manager = OriginSpawnChunkManager { _, x, z ->
        val key = OriginChunkKey(x, z)
        acquired.add(key)
        ArcOriginChunkLeases.AcquireResult.acquired { closed.add(key) }
    }

    init {
        every { Bukkit.getWorld("origin") } returns world
        every { world.uid } returns UUID.randomUUID()
        every { world.name } returns "origin"
        every { config.enabled } returns true
        every { config.worldName } returns "origin"
        every { config.chunkRegion } returns OriginChunkRegion(0, size - 1, 0, 0, maxInFlight = 2)
    }
}
