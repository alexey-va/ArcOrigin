package ru.arc.origin.scene

import net.citizensnpcs.api.npc.NPC
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.joml.Vector3f
import ru.arc.logging.ArcLogging.warn
import ru.arc.origin.OriginNpcHolograms
import java.util.UUID

/** A player skin sits only as a passenger. The stump and its carrier belong to the same idle interval. */
internal class OriginSavvaSeat(
    plan: OriginScenePlan,
    private val props: OriginSceneResources = OriginSceneResources(),
) : AutoCloseable {
    private val worldName = plan.world
    private val forge = plan.scenes.firstOrNull { it.id == "forge" }
    private val home = forge?.actors?.get(ID)?.home
    private val stump = forge?.anchors?.get(STUMP)
    private var marker: ArmorStand? = null
    private var seated: Player? = null

    fun reconcile(world: World, npc: (Int) -> NPC?, idle: (NPC, OriginSceneDefinition) -> Boolean) {
        if (forge == null || home == null || stump == null) return
        try {
            val actor = npc(ID)?.takeIf { it.uniqueId == UUID_SAVVA && it.isSpawned } ?: return close()
            val rider = actor.entity as? Player
            if (world.name != worldName || rider == null || rider.world !== world || !rider.isValid) return close()
            val seat = marker
            if (seat != null && seat.isValid && rider.vehicle == seat && props.hasDisplay(STUMP)) return
            if (seat != null) close()
            if (rider.isInsideVehicle || !idle(actor, forge) || OriginNpcHolograms.hasTemporaryBubble(ID)) return
            val base = home.inWorld(world)
            val height = stump.y - home.y
            if (height !in .5..1.0 || !safe(base) || !rider.teleport(base)) return
            // Same riding offset as FairPrivyModel. The cut face is 0.1 m above the carrier.
            val at = stump.inWorld(world).subtract(0.0, .1, 0.0).apply { yaw = home.yaw }
            val carrier = world.spawn(at, ArmorStand::class.java) {
                it.isMarker = true
                it.isVisible = false
                it.isPersistent = false
                it.isInvulnerable = true
                it.setGravity(false)
                it.addScoreboardTag(ORIGIN_SCENE_PROP_TAG)
            }
            marker = carrier
            seated = rider
            if (!carrier.isValid || !carrier.addPassenger(rider) || rider.vehicle != carrier) return close()
            val corner = Location(world, stump.x - height / 2, home.y, stump.z - height / 2)
            props.solid(STUMP, corner, Material.SPRUCE_LOG, Vector3f(height.toFloat()))
        } catch (failure: Exception) {
            close()
            warn("ORIGIN_SCENE phase=FAILED stage=savva-seat", failure)
        }
    }

    /** The private job cart deliberately shares this parking spot. Stand to its side for player work. */
    fun stand(actorIds: Set<Int>, forWork: ((Int) -> NPC?)? = null) {
        if (ID !in actorIds || forge == null || home == null || stump == null) return
        val passenger = seated?.takeIf { marker != null && it.vehicle == marker }
        close()
        val rider = if (forWork == null) passenger else
            forWork(ID)?.takeIf { it.uniqueId == UUID_SAVVA && it.isSpawned }?.entity as? Player
        if (rider == null || !rider.isValid || rider.world.name != worldName || rider.isInsideVehicle) return
        val point = if (forWork == null) home else {
            // An interrupted haul may be at the far end of the forge. Leave that actor where the player met him.
            val cart = forge.anchors.getValue("job-haul-cart").inWorld(rider.world)
            if (rider.location.distanceSquared(cart) > 4.0) return
            forge.anchors.getValue("savva-clear")
        }
        val destination = point.inWorld(rider.world)
        if (safe(destination)) check(rider.teleport(destination)) { "Savva could not leave his seat" }
    }

    private fun safe(at: Location): Boolean {
        if (!at.world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        val feet = at.block
        val clear = feet.type.isAir || (feet.blockData as? Snow)?.layers == 1
        return clear && feet.getRelative(0, -1, 0).type.isSolid && feet.getRelative(0, 1, 0).type.isAir
    }

    override fun close() {
        marker?.let { carrier ->
            seated?.takeIf { it.vehicle == carrier }?.leaveVehicle()
            if (carrier.isValid) carrier.remove()
            seated = null
            marker = null
        }
        props.removeDisplay(STUMP)
    }

    private companion object {
        const val ID = 351
        val UUID_SAVVA: UUID = UUID.fromString("219b2763-4beb-4999-bef0-76f1a229b918")
        const val STUMP = "savva-stump"
    }
}
