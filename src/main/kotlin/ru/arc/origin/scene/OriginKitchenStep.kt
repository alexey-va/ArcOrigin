package ru.arc.origin.scene

import net.citizensnpcs.api.npc.NPC
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.LivingEntity
import org.bukkit.inventory.ItemStack
import ru.arc.config.Config
import ru.arc.origin.Artisan
import ru.arc.origin.JobPoint
import ru.arc.origin.artisanAudience
import ru.arc.origin.inWorld
import ru.arc.origin.jobPoint
import ru.arc.origin.near
import ru.arc.origin.offset
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/** One bounded kitchen step under the ordinary actor lease, including waiter preemption. */
internal data class OriginKitchenStep(
    override val actorId: Int,
    val uuid: UUID,
    val stand: String,
    val board: String,
    val pot: String,
    val chop: Int,
    val scrape: Int,
    val change: Int,
    val stir: Int,
    val taste: Int,
) : OriginSceneStep {
    val ticks: Long get() = 4L * chop + chop / 2 + scrape + change + stir + taste + FRAME

    private fun point(scene: OriginSceneDefinition, key: String) = scene.anchors.getValue(key).let { JobPoint(it.x, it.y, it.z) }

    fun motion(scene: OriginSceneDefinition, feet: JobPoint = point(scene, stand)) = OriginKitchenMotion(
        point(scene, board), point(scene, pot), feet, chop, scrape, change, stir, taste,
    )

    fun validate(scene: OriginSceneDefinition) {
        require(listOf(stand, board, pot).all(scene.anchors::containsKey)) { "Kitchen requires a stand, board and pot" }
        val prep = point(scene, board)
        val stove = point(scene, pot)
        val cook = point(scene, stand)
        require(prep.y == stove.y && prep.y % 1.0 == .0 && prep.z == stove.z &&
            prep.x - stove.x in 0.671..0.686 && prep.z - cook.z in 0.82..0.88 &&
            cook.x - prep.x in 0.06..0.15 && prep.y - cook.y == 1.0) {
            "Kitchen requires adjacent level surfaces with the board lip above the pot and a reachable north stand"
        }
    }

    private fun supported(world: World, spot: JobPoint, type: Material): Boolean {
        val at = spot.inWorld(world)
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        return world.getBlockAt(at.blockX, at.blockY - 1, at.blockZ).type == type && at.block.type.isAir
    }

    fun play(actor: NPC?, scene: OriginSceneDefinition, resources: OriginSceneResources,
             execution: OriginSceneExecution, index: Int, hasAudience: () -> Boolean) {
        if (actor == null || actor.uniqueId != uuid || !actor.isSpawned) {
            execution.interrupt("kitchen-actor-changed", OriginSceneRecoveryPolicy.KEEP_CURRENT_POSITION)
            return
        }
        val body = actor.entity as? LivingEntity
        if (body == null || body.hasActiveItem() || !body.location.jobPoint().near(point(scene, stand), .16)) {
            execution.finish("kitchen-stand-unavailable")
            return
        }
        val world = body.world
        val motion = motion(scene, body.location.jobPoint())
        fun ready() = hasAudience() && supported(world, motion.board, Material.POLISHED_ANDESITE) &&
            supported(world, motion.pot, Material.SMOKER)
        if (!ready()) {
            execution.finish("kitchen-unavailable")
            return
        }
        val chef = if (world.artisanAudience(motion.feet, scene.audienceRange.coerceAtMost(18.0)))
            resources.borrow(actor, Artisan.JASPER) else null
        val props = if (chef == null) {
            // Same utensils and contacts if Citizens has not resolved the skin yet.
            val pose = ItemStack(Material.SPYGLASS)
            pose.editMeta { it.setItemModel(NamespacedKey.minecraft("air")) }
            resources.equip(actor, pose)
            resources.useItem(actor)
            resources.kitchen(world, FRAME)
        } else null
        fun show(age: Int) {
            if (!actor.isSpawned || actor.entity !== body || body.world != world ||
                !body.location.jobPoint().near(motion.feet, .08) || (chef == null && !body.hasActiveItem())) {
                execution.interrupt("kitchen-actor-unavailable", OriginSceneRecoveryPolicy.KEEP_CURRENT_POSITION)
                return
            }
            if (age % 10 == 0 && !ready()) {
                execution.finish("kitchen-unavailable")
                return
            }
            val frame = motion.frame(age)
            if (chef == null) {
                val yaw = Math.toRadians(frame.yaw)
                resources.faceHorizontal(actor, body.location.add(-sin(yaw), .0, cos(yaw)), frame.pitch.toFloat())
                props?.show(frame.parts)
            } else if (!chef.show(motion.cook(age, frame))) {
                execution.interrupt("kitchen-actor-changed", OriginSceneRecoveryPolicy.KEEP_CURRENT_POSITION)
                return
            }
            val contact = age - FRAME
            val hit = motion.cuts.indexOf(contact)
            val cue = when {
                hit >= 0 -> Sound.BLOCK_WOOD_HIT
                contact == motion.push -> Sound.BLOCK_WOOD_STEP
                contact == motion.swept - 4 || contact == motion.swept -> Sound.ENTITY_FISHING_BOBBER_SPLASH
                contact == motion.sip -> Sound.ENTITY_GENERIC_DRINK
                else -> null
            }
            val steam = contact in motion.pickedUp..motion.scoop && (contact - motion.pickedUp) % 24 == 0
            if (cue != null || steam) {
                val at = when {
                    hit >= 0 -> motion.board.offset(-.111 + .111 * hit, .19, .0)
                    contact == motion.sip -> frame.parts.first { it.key == "spoon" }.at
                    else -> motion.pot.offset(dy = .20)
                }.inWorld(world)
                for (viewer in world.getNearbyPlayers(at, 9.0)) {
                    if (cue != null) viewer.playSound(at, cue, .23f, 1.12f + hit * .065f)
                    if (steam) viewer.spawnParticle(Particle.CLOUD, at, 1, .035, .02, .035, .008)
                }
            }
            if (age == motion.end) execution.after(FRAME.toLong()) { execution.advance(index + 1) }
            else execution.after(FRAME.toLong()) { show(age + FRAME) }
        }
        show(0)
    }

    companion object {
        private const val FRAME = 2

        fun parse(source: Config, root: String): OriginKitchenStep {
            fun duration(name: String, range: IntRange, quantum: Int = FRAME) =
                source.integer("$root.$name-ticks").also {
                    require(it in range && it % quantum == 0) { "$root.$name-ticks must be in $range, divisible by $quantum" }
                }
            return OriginKitchenStep(
                source.integer("$root.actor-id"), UUID.fromString(source.string("$root.uuid")),
                source.string("$root.stand"), source.string("$root.board"), source.string("$root.pot"),
                duration("chop", 12..28, 4), duration("scrape", 20..60), duration("change", 24..60),
                duration("stir", 48..160), duration("taste", 40..100, 4),
            )
        }
    }
}
