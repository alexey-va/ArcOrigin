package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Lectern
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.random.Random

internal class KasparSettings(source: Config, table: JobPoint) {
    val enabled = source.bool("kaspar.enabled", false)
    val npcId = source.int("kaspar.actor", 399)
    val uuid: UUID = UUID.fromString(source.string("kaspar.uuid", "62049fcc-626d-4551-83c4-e81d824f5822"))
    val home = point(source.string("kaspar.home", "46,78,-37.42"))
    val yaw = source.real("kaspar.yaw", -38.0)
    val edge = point(source.string("kaspar.lectern-edge", "46,78,-38"))
    val ledge = source.real("kaspar.ledge-y", 1.43).coerceIn(1.38, 1.55)
    val padZ = source.real("kaspar.pad-z", .255).coerceIn(.235, .29)
    val duration = source.int("kaspar.duration-ticks", 400).coerceIn(320, 520)
    val cooldown = source.int("kaspar.cooldown-ticks", 800).coerceIn(200, 4800)
    val arrival = source.int("kaspar.arrival-ticks", 24).coerceIn(4, 120)
    val radius = source.real("kaspar.range", 10.0).coerceIn(3.0, 14.0)

    init {
        if (enabled) {
            require(npcId == 399 && home.near(edge, 1.0) && home.y == edge.y && yaw.isFinite() && radius.isFinite() &&
                edge.near(table.offset(dy = 7.0), 2.0) && edge.x == floor(edge.x) && edge.z == floor(edge.z))
        }
    }

    private fun point(value: String): JobPoint {
        val xyz = value.split(',').map { it.trim().toDouble() }
        require(xyz.size == 3 && xyz.all(Double::isFinite))
        return JobPoint(xyz[0], xyz[1], xyz[2])
    }

    fun inGallery(p: JobPoint) = p.y in (edge.y - 1.65)..(edge.y + 2.4) &&
        p.z >= edge.z && p.near(home, radius)

    fun supported(world: World): Boolean {
        val y = edge.y.toInt()
        val z = edge.z.toInt() - 1
        for (x in edge.x.toInt() - 1..edge.x.toInt()) {
            if (!world.isChunkLoaded(x shr 4, z shr 4) || !world.isChunkLoaded(x shr 4, (z + 1) shr 4)) return false
            val lectern = world.getBlockAt(x, y, z).blockData as? Lectern ?: return false
            if (lectern.facing != BlockFace.SOUTH || lectern.hasBook() ||
                world.getBlockAt(x, y + 1, z).type != Material.BOOKSHELF ||
                !world.getBlockAt(x, y, z + 1).isPassable || !world.getBlockAt(x, y + 1, z + 1).isPassable) return false
        }
        return true
    }
}

/** No NPC movement is persisted. The two real lecterns and the bookshelf remain untouched. */
internal class OriginKasparScene(layout: OriginCharmsLayout, private val world: World, displays: PaperPacketDisplays) {
    private val settings = layout.kaspar
    private val sequence = OriginKasparSequence(settings)
    private val props = OriginJobScene(displays, world, layout.frame, displayRange = 24f / 64f)
    private val actor = OriginScribeActor(world, displays, layout.frame, settings.npcId, settings.uuid, settings.home)
    private val center = settings.home.inWorld(world)
    private var start: Long? = null
    private var next = 0L
    private var checkAt = 0L
    private var last = -1

    private fun viewers() = world.getNearbyPlayers(center, settings.radius) {
        !it.hasMetadata("NPC") && it.gameMode != GameMode.SPECTATOR && !it.isDead && settings.inGallery(it.location.jobPoint())
    }

    fun tick(now: Long) {
        if (!settings.enabled || (start == null && now < checkAt)) return
        try {
            if (now >= checkAt) {
                checkAt = now + 10
                if (viewers().isEmpty() || !settings.supported(world)) {
                    close()
                    return
                }
                if (props.parts.isEmpty()) {
                    props.show(sequence.idle)
                    next = maxOf(next, now + settings.arrival)
                }
            }
            if (start == null) {
                if (now < next) return
                next = now + 60
                if (!actor.start()) return
                start = now
            }
            val age = ((now - checkNotNull(start)) * KASPAR_TICKS.toDouble() / settings.duration)
                .roundToInt().coerceIn(0, KASPAR_TICKS)
            val frame = sequence.frame(age)
            if (!actor.show(frame.pose)) {
                close()
                return
            }
            props.show(frame.parts)
            for (cue in sequence.cues) {
                if (cue.tick in (last + 1)..age) {
                    val at = cue.at.inWorld(world)
                    for (player in viewers()) player.playSound(at, cue.sound(), .27f, cue.pitch)
                }
            }
            last = age
            if (age == KASPAR_TICKS) {
                release()
                next = now + settings.cooldown + Random.nextInt(settings.cooldown / 3)
            }
        } catch (failure: Exception) {
            checkAt = now + 200
            close()
            warn("ORIGIN_CHARMS phase=KASPAR_STOPPED tick={}", now, failure)
        }
    }

    private fun release() {
        start = null
        last = -1
        actor.close()
    }

    fun close() {
        try {
            release()
        } finally {
            props.close()
        }
    }
}

internal data class KasparCue(val tick: Int, val at: JobPoint, val pitch: Float, val sound: () -> Sound)
