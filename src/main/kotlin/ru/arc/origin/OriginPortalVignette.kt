package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.config.Config
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import java.util.concurrent.CancellationException
import kotlin.math.cos
import kotlin.math.sin

internal data class PortalVignetteSettings(val guild: Act?, val casino: Act?) {
    data class Act(val range: Double, val cooldown: Int, val height: Double, val front: Double, val home: JobPoint? = null)

    companion object {
        fun read(source: Config): PortalVignetteSettings {
            fun act(id: OriginPortalId): Act? {
                val path = "origin-portals.anchors.${id.key}.vignette"
                if (!source.bool("$path.enabled", false)) return null
                val range = source.real("$path.range", 18.0)
                val guild = id == OriginPortalId.ADVENTURE_GUILD
                val cooldown = source.int("$path.cooldown-ticks", if (guild) 90 else 52)
                val height = if (guild) source.real("$path.emergence-height", 3.15) else source.real("$path.height", 3.33)
                val front = if (guild) .0 else source.real("$path.front", .82)
                val home = if (guild && source.int("$path.actor", -1) == Artisan.GARRETT.id) {
                    val xyz = source.string("$path.home", "").split(',').map { it.trim().toDoubleOrNull() }
                    if (xyz.size == 3 && xyz.all { it?.isFinite() == true })
                        JobPoint(checkNotNull(xyz[0]), checkNotNull(xyz[1]), checkNotNull(xyz[2])) else null
                } else null
                if (range !in 5.0..22.0 || cooldown !in 20..2400 || height !in 2.8..3.7 ||
                    guild && home == null || !guild && front !in .50..1.35) {
                    warn("Origin portal vignette disabled: check {}", path)
                    return null
                }
                return Act(range, cooldown, height, front, home)
            }
            return PortalVignetteSettings(act(OriginPortalId.ADVENTURE_GUILD), act(OriginPortalId.CASINO))
        }
    }
}

/** Borrow the active gate's tick and the plugin's packet owner. No task, chunk ticket or interaction of its own. */
internal class OriginPortalVignette private constructor(
    private val stage: PortalStage, private val act: PortalVignetteSettings.Act,
) : AutoCloseable {
    private val defense = act.home?.let { OriginGarrettDefense(stage, it, act.height) }
    private val cards = if (defense == null) OriginCasinoCards(stage, act.height, act.front) else null
    private val center = if (defense == null) stage.point(.0, act.height, act.front)
        else stage.point(-1.35, act.height - .62, .68)
    private val radius = if (defense == null) 1.95 else 2.56
    private val sight = PaperVisualAudience(minOf(11.0, act.range), act.range, act.range)
    private var current: World? = null
    private var actor: OriginArtisan? = null
    private var deck: OriginJobScene? = null
    private var audience: PacketDisplayAudienceGroup? = null
    private var age = 0
    private var delay = 0
    private var failed = false
    val displayCount get() = actor?.displayCount ?: deck?.parts?.size ?: 0

    companion object {
        fun create(anchor: OriginPortalAnchor, settings: PortalVignetteSettings): OriginPortalVignette? {
            if (!anchor.enabled || anchor.worldName != GUILD_WORLD) return null
            val stage = PortalStage(anchor)
            val act = when (anchor.id) {
                OriginPortalId.ADVENTURE_GUILD -> settings.guild
                OriginPortalId.CASINO -> settings.casino
                else -> null
            } ?: return null
            // Moving a portal must not pull a service NPC away from his own station.
            if (act.home != null) {
                val delta = act.home - stage.feet
                val side = delta.x * cos(stage.heading) - delta.z * sin(stage.heading)
                val front = delta.x * sin(stage.heading) + delta.z * cos(stage.heading)
                if (side !in -3.75..-2.25 || front !in -.35..1.25 || delta.y !in -.10..1.25) {
                    warn("Origin guild portal is out of Garrett's reach, skipping the defence")
                    return null
                }
            }
            return OriginPortalVignette(stage, act)
        }
    }

    private fun eligible(viewer: Player) =
        !viewer.isDead && viewer.gameMode != GameMode.SPECTATOR && !viewer.hasMetadata("NPC")

    private fun watched(world: World): Boolean {
        val at = center.inWorld(world)
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        if (act.home != null) {
            val stand = act.home.inWorld(world)
            if (OriginSpawnModule.scribes == null || !world.isChunkLoaded(stand.blockX shr 4, stand.blockZ shr 4)) return false
        }
        return world.getNearbyPlayers(at, act.range) { eligible(it) && sight.detail(it, at, radius) != VisualDetail.HIDDEN }
            .isNotEmpty()
    }

    fun tick(world: World, tick: Int, active: Boolean) {
        if (current != null && (current !== world || !active)) close()
        if (!active || tick % OriginArtisan.FRAME != 0) return
        if (delay > 0) {
            delay -= OriginArtisan.FRAME
            if (delay > 0) return
        }
        try {
            if (age % 10 == 0 && !watched(world)) return stop(10)
            if (current == null) {
                current = world
                val renderer = ArcOriginPlugin.instance.propDisplays()
                if (act.home != null) {
                    val guard = OriginArtisan(world, renderer, Artisan.GARRETT, act.home)
                    actor = guard
                    if (!guard.start()) return stop(60)
                } else {
                    deck = deck(renderer, world)
                }
            }
            if (defense != null) {
                if (!checkNotNull(actor).show(defense.frame(age))) return stop(60)
            } else {
                checkNotNull(deck).show(checkNotNull(cards).frame(age))
            }
            val duration = if (defense == null) OriginCasinoCards.DURATION else OriginGarrettDefense.DURATION
            if (age >= duration) {
                failed = false
                stop(act.cooldown)
            } else age += OriginArtisan.FRAME
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (!failed) warn("Origin portal vignette stopped at {}", stage.feet, failure)
            failed = true
            stop(200)
        }
    }

    private fun deck(renderer: PaperPacketDisplays, world: World): OriginJobScene {
        val group = renderer.createDetailGroup(sight, center.inWorld(world), radius, predicate = ::eligible)
        audience = group
        val poses = listOf("-1", "0", "1", "club", "heart").associateWith { renderer.createPoseGroup() }
        return OriginJobScene(renderer, world, OriginArtisan.FRAME, displayRange = ((act.range + 3) / 64).toFloat(),
            blockBounds = JobBlockBounds(center.offset(dy = -1.0), radius),
            poseAt = { key -> poses[if (key.startsWith("-1-")) "-1" else key.substringBefore('-')] },
            audienceAt = { group })
    }

    private fun stop(wait: Int) {
        current = null
        age = 0
        delay = wait
        val guard = actor
        val scene = deck
        val viewers = audience
        actor = null
        deck = null
        audience = null
        try {
            guard?.close()
            scene?.close()
        } finally {
            viewers?.close()
        }
    }

    override fun close() = stop(0)
}
