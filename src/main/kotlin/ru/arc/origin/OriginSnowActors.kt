package ru.arc.origin

import net.citizensnpcs.api.npc.NPC
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Interaction
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.sqrt

private const val BALL = OriginSantaPose.SNOWBALL_RADIUS

/** The caller already clipped this tick's segment to known chunks and the first solid obstacle. */
internal fun snowActorHit(viewer: Player, at: Location, direction: Vector, reach: Double): SnowContact? {
    val world = at.world ?: return null
    if (viewer.world !== world || !reach.isFinite() || reach <= .0) return null
    val start = at.toVector()
    val sweep = BoundingBox.of(start, start.clone().add(direction.clone().multiply(reach))).expand(BALL)
    var closest: SnowContact? = null
    fun limit() = closest?.distance ?: reach

    fun figure(key: Any, parts: List<JobPart>, current: () -> List<JobPart>?) {
        val distance = snowFigureDistance(parts, start, direction, limit()) ?: return
        closest = SnowContact(distance, SnowTarget(key) { current()?.let { snowCrown(it, world) } })
    }

    val registry = diningRegistry()
    // The wrist can reach beyond the interaction proxy. Only an exact, owned proxy represents a person.
    if (registry != null) for (entity in world.getNearbyEntities(sweep.clone().expand(1.25))) {
        if (entity is Interaction) {
            for (body in OriginScribeCast.active.values) {
                val parts = body.snowFigure(entity, viewer) ?: continue
                // A second viewer can still see the native mesh. Both presentations share a score key.
                figure(body.snowEntity ?: continue, parts) { body.snowFigure(entity) }
                break
            }
            continue
        }
        if (entity !is LivingEntity || entity === viewer || entity is ArmorStand && entity.isMarker) continue
        val bounds = entity.boundingBox
        // A seated guest can lean far enough to clear the native box beside the chair back.
        if (!bounds.overlaps(sweep) && !(entity is Player && entity.isInsideVehicle)) continue
        val npc = registry.getNPC(entity) ?: continue
        if (!nativePresent(world, entity, npc) || !entity.isTrackedBy(viewer) ||
            OriginScribeCast.active[npc.id]?.replaces(viewer, entity) == true) continue
        if (!viewer.canSee(entity)) continue
        val diner = if (entity is Player && entity.isInsideVehicle) FairMugDiner(npc.id, entity, false) else null
        val head = diner?.let { OriginDiningModule.guestHead(it, viewer) }
        val face = head?.let { snowFigureDistance(listOf(it), start, direction, limit()) }
        val distance = bounds.expand(BALL).contact(start, direction, face ?: limit()) ?: face ?: continue
        closest = SnowContact(distance, SnowTarget(entity, carrier = if (head == null) entity else null) {
            if (diningRegistry()?.getNPC(entity) !== npc || !nativePresent(world, entity, npc)) null
            else diner?.let { OriginDiningModule.guestHead(it) }?.let { snowCrown(listOf(it), world) }
                ?: entity.boundingBox.let { it.center.setY(it.maxY).toLocation(world) }
        })
    }

    val stage = OriginPilloryModule.snowStage?.takeIf { it.world === world } ?: return closest
    for (act in stage.fair?.snowActors.orEmpty()) {
        when (act) {
            is FairTavern -> figure(act, act.snowParts) { act.snowParts }
            is FairGoose -> figure(act, act.snowParts) { act.snowParts }
            is FairGoblin -> {
                val run = act.snowRun ?: continue
                figure(run, act.snowParts) { act.snowParts.takeIf { act.snowRun === run } }
            }
        }
    }
    val from = at.jobPoint()
    val ray = JobPoint(direction.x, direction.y, direction.z)
    val settings = stage.settings
    val relic = stage.snowRelic
    val feet = settings.relic
    if (relic != null && feet != null && feet.jobPoint().near(from, reach + 2.0)) {
        PilloryRelic.hit(feet, from, ray, limit(), withSkull = !relic.headAway)?.let { distance ->
            closest = SnowContact(distance, SnowTarget(relic) {
                if (OriginPilloryModule.snowStage?.snowRelic !== relic) null
                else if (relic.headAway) feet.clone().add(.0, .75, .0)
                else PilloryRelic.pivot(feet).add(.0, .359, .0)
            })
        }
    }
    if (stage.snowStocksVisible) {
        val stocks = settings.feet.getValue(PilloryKind.STOCKS)
        val winter = settings.winterAccessories
        if (stocks.jobPoint().near(from, reach + 3.0)) {
            PilloryRelic.hitStocks(stocks, from, ray, limit(), winter)?.let { distance ->
                closest = SnowContact(distance, SnowTarget(stage) {
                    if (OriginPilloryModule.snowStage !== stage || !stage.snowStocksVisible) null
                    else stocks.clone().add(stocks.direction.multiply(.135)).add(.0, if (winter) 2.498 else 2.102, .0)
                })
            }
        }
    }
    return closest
}

// Seated Citizens players have no online connection. A public score outlives the original thrower's visit.
private fun nativePresent(world: World, actor: LivingEntity, npc: NPC) =
    npc.isSpawned && npc.entity === actor && actor.isValid && !actor.isDead && !actor.isInvisible &&
        actor.isVisibleByDefault && actor.world === world

private fun BoundingBox.contact(start: Vector, direction: Vector, reach: Double): Double? {
    if (contains(start)) return .0
    return rayTrace(start, direction, reach)?.hitPosition?.distance(start)?.takeIf { it <= reach }
}

/** Use the axes of the last displayed pose. A FIXED player head is a half-block cube, not a flat item. */
internal fun snowFigureDistance(
    parts: List<JobPart>, start: Vector, direction: Vector, reach: Double, padding: Double = BALL,
): Double? {
    var nearest: Double? = null
    for (part in parts) {
        if (!part.block && !(part.fixed && part.material == Material.PLAYER_HEAD)) continue
        val dx = start.x - part.at.x
        val dy = start.y - part.at.y
        val dz = start.z - part.at.z
        val limit = nearest ?: reach
        val x = (if (part.block) part.width / 2 else part.width / 4) + padding
        val y = if (part.block) part.height / 2 + padding else x
        val z = if (part.block) part.depth / 2 + padding else x
        val range = limit + sqrt(x * x + y * y + z * z)
        if (dx * dx + dy * dy + dz * dz > range * range) continue
        // A mug, the broom and a mask travelling between faces aren't parts of the character.
        if (part.key == "mask" && parts.any { it.key == "head" }) continue
        if (part.key.startsWith("return-") || part.key == "stick" || part.key == "broom" ||
            part.key == "binding" || part.key == "bristles") continue
        val inverse = part.rotation().conjugate()
        val local = inverse.transform(Vector3f(dx.toFloat(), dy.toFloat(), dz.toFloat()))
        val ray = inverse.transform(direction.toVector3f())
        val box = BoundingBox(-x, -y, -z, x, y, z)
        nearest = box.contact(Vector.fromJOML(local), Vector.fromJOML(ray), limit) ?: continue
    }
    return nearest
}

/** Upper edge of a rotated cuboid or a FIXED half-block player head. */
internal fun JobPart.crownTop(): Double {
    val up = rotation().conjugate().transform(Vector3f(0f, 1f, 0f))
    val half = if (block) (abs(up.x) * width + abs(up.y) * height + abs(up.z) * depth) / 2
        else (abs(up.x) + abs(up.y) + abs(up.z)) * width / 4
    return at.y + half
}

internal fun snowCrown(parts: List<JobPart>, world: World): Location? {
    val head = parts.firstOrNull { it.key == "head" || it.key == "crown" || it.key == "mask" } ?: return null
    var y = head.crownTop()
    for (part in parts) if (part.key == "cap" || part.key == "fold") y = maxOf(y, part.crownTop())
    return Location(world, head.at.x, y, head.at.z)
}
