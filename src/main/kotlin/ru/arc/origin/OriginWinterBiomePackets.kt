package ru.arc.origin

import org.bukkit.World
import org.bukkit.block.Biome
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.info

/** One viewer's client-side biome data. All calls are on the server thread in the spawn world. */
internal interface OriginWinterBiomes {
    fun snow(player: Player, keys: List<Long>)
    fun restore(player: Player, keys: Collection<Long>)
}

/**
 * Paper has no viewer-only biome API. Keep the biome update ordered with the native chunk, respawn
 * and weather packets on the same connection. Never edit a section or request an unloaded chunk.
 * Resolve all server hooks at scene start so an incompatible server keeps the clock without rain.
 */
internal class OriginWinterBiomePackets(world: World) : OriginWinterBiomes {
    private val level = world.javaClass.getMethod("getHandle").invoke(world)
    private val loadedChunk = level.javaClass.getMethod("getChunkIfLoaded", Int::class.java, Int::class.java)
    private val handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle")
    private val connection = handle.returnType.getField("connection")
    private val send = connection.type.getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"))
    private val position = Class.forName("net.minecraft.world.level.ChunkPos")
        .getConstructor(Int::class.java, Int::class.java)
    private val packetType = Class.forName("net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket")
    private val packet = packetType.getConstructor(List::class.java)
    private val originals = packetType.getMethod("forChunks", List::class.java)
    private val data = Class.forName("${packetType.name}\$ChunkBiomeData")
        .getConstructor(position.declaringClass, ByteArray::class.java)
    private val snow = encodeSnow(world)

    override fun snow(player: Player, keys: List<Long>) {
        val chunks = keys.map { key -> data.newInstance(position.newInstance(key.toInt(), (key shr 32).toInt()), snow) }
        send.invoke(connection.get(handle.invoke(player)), packet.newInstance(chunks))
    }

    override fun restore(player: Player, keys: Collection<Long>) {
        // Read today's actual palettes, including any custom biomes or changes during the visit.
        for (batch in keys.chunked(32)) {
            val chunks = batch.mapNotNull { key ->
                if (player.isChunkSent(key)) loadedChunk.invoke(level, key.toInt(), (key shr 32).toInt()) else null
            }
            if (chunks.isNotEmpty()) send.invoke(connection.get(handle.invoke(player)), originals.invoke(null, chunks))
        }
    }

    private fun encodeSnow(world: World): ByteArray {
        val sections = (world.maxHeight - world.minHeight) / 16
        require(sections > 0 && world.minHeight % 16 == 0 && world.maxHeight % 16 == 0)
        // The level's own strategy has the live registry ID map, including datapack-provided biomes.
        val holder = Class.forName("org.bukkit.craftbukkit.block.CraftBiome")
            .getMethod("bukkitToMinecraftHolder", Biome::class.java).invoke(null, Biome.SNOWY_PLAINS)
        val factory = level.javaClass.getMethod("palettedContainerFactory").invoke(level)
        val strategy = factory.javaClass.getMethod("biomeStrategy")
        val palette = Class.forName("net.minecraft.world.level.chunk.PalettedContainer")
            .getConstructor(Any::class.java, strategy.returnType).newInstance(holder, strategy.invoke(factory))
        val size = palette.javaClass.getMethod("getSerializedSize").invoke(palette) as Int
        val buffer = Class.forName("io.netty.buffer.ByteBuf")
        val bytes = Class.forName("io.netty.buffer.Unpooled").getMethod("buffer", Int::class.java).invoke(null, size)
        val section = ByteArray(size)
        try {
            val friendly = Class.forName("net.minecraft.network.FriendlyByteBuf").getConstructor(buffer).newInstance(bytes)
            palette.javaClass.getMethod("write", friendly.javaClass).invoke(palette, friendly)
            check(buffer.getMethod("readableBytes").invoke(bytes) == size)
            buffer.getMethod("readBytes", ByteArray::class.java).invoke(bytes, section)
        } finally {
            buffer.getMethod("release").invoke(bytes)
        }
        val payload = ByteArray(sections * size)
        repeat(sections) { section.copyInto(payload, destinationOffset = it * size) }
        info("ORIGIN_WINTER phase=BIOME_READY world={} biome=minecraft:snowy_plains sections={} bytes={}",
            world.name, sections, payload.size)
        return payload
    }
}
