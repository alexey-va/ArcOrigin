package ru.arc.origin

import org.bukkit.Material
import org.bukkit.World
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays

/** The shared desk lends its surface only between workers. No public controls are created here. */
internal class OriginGuildPaperwork(
    source: Config, private val world: World, private val displays: PaperPacketDisplays, private val home: JobPoint,
) : AutoCloseable {
    private val range = source.real("paperwork.range", 12.0).coerceIn(4.0, 18.0)
    private val rest = source.int("paperwork.rest-ticks", 160).coerceIn(40, 2400)
    private val arrival = source.int("paperwork.arrival-ticks", 16).coerceIn(2, 120)
    private val sequence = OriginClerkSequence(home, GUILD_TABLE)
    private val folder = OriginJobScene(displays, world, GUILD_FRAME, displayRange = 24f / 64f)
    private val support = GUILD_TABLE.offset(dy = -.25).inWorld(world)
    private var actor: OriginArtisan? = null
    private var entered: Long? = null
    private var start = 0L
    private var due = 0L
    private var check = 0L

    fun tick(now: Long) {
        try {
            if (now >= check) {
                check = now + 10
                if (!world.artisanAudience(home, range) || !world.isChunkLoaded(support.blockX shr 4, support.blockZ shr 4) ||
                    support.block.type != Material.BARRIER) {
                    if (entered != null) close()
                    return
                }
                if (entered == null) {
                    entered = now
                    due = maxOf(due, now + arrival)
                }
            }
            if (entered == null || now < due) return
            val performer = actor ?: run {
                val model = OriginArtisan(world, displays, Artisan.CHRIS, home)
                if (!model.start()) {
                    due = now + 80
                    return
                }
                actor = model
                start = now
                folder.close()
                model
            }
            val age = (now - start).toInt()
            if (age > sequence.duration) {
                performer.close()
                actor = null
                folder.show(sequence.frame(0).parts)
                due = now + rest
            } else if (!performer.show(sequence, age)) interrupt(now)
        } catch (failure: Exception) {
            warn("ORIGIN_GUILD phase=PAPERWORK_STOPPED", failure)
            interrupt(now)
        }
    }

    fun interrupt(now: Long) {
        due = now + rest
        close()
    }

    override fun close() {
        entered = null
        try { actor?.close() } finally {
            actor = null
            folder.close()
        }
    }
}
