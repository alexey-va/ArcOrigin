package ru.arc.origin

import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import ru.arc.origin.scene.OriginSceneResources

// Citizens is optional. Its classes may be absent, or its registry not installed yet.
internal fun diningCitizensReady(): Boolean =
    Bukkit.getPluginManager().isPluginEnabled("Citizens") && CitizensAPI.hasImplementation()

internal fun diningRegistry(): NPCRegistry? = if (diningCitizensReady()) CitizensAPI.getNPCRegistry() else null

/** Number reuse must not make a different Citizens actor sit, eat, turn or join a dispute. */
internal fun NPCRegistry.diningNpc(id: Int): NPC? = getById(id)?.takeIf { actor ->
    val style = OriginDiningLayout.lifeConfig.guests[id]
    style == null || actor.uniqueId == style.uuid
}

internal fun diningActor(id: Int): NPC? = diningRegistry()?.diningNpc(id)?.takeIf {
    it.isSpawned && it.entity.world.name == OriginDiningLayout.WORLD
}

/** A mounted guest and a standing waiter have different eye heights. A nod is relative to that sightline. */
internal fun OriginSceneResources.faceDiningPartner(actor: NPC, other: Entity, nodDegrees: Float = 0f) {
    val target = (other as? LivingEntity)?.eyeLocation ?: return
    if (!actor.isSpawned || actor.entity.world != target.world) return
    if (nodDegrees == 0f) return facePoint(actor, target)
    val eye = (actor.entity as? LivingEntity)?.eyeLocation ?: return
    facePoint(actor, diningNodTarget(eye, target, nodDegrees))
}

internal fun diningNodTarget(eye: Location, target: Location, degrees: Float): Location {
    val direction = target.toVector().subtract(eye.toVector())
    if (direction.lengthSquared() < 1e-8) return target
    val look = eye.clone().setDirection(direction)
    look.pitch = (look.pitch + degrees).coerceIn(-90f, 90f)
    return look.add(look.direction.multiply(direction.length()))
}
