package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.MainHand
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.npc.NpcRouteBounds
import ru.arc.npc.NpcRouteCell
import ru.arc.npc.NpcRouteProfile
import ru.arc.npc.findNpcGridPath
import ru.arc.npc.normalizedNpcYaw
import ru.arc.npc.npcRouteHorizontalVelocity
import ru.arc.npc.npcRouteYaw
import ru.arc.npc.resolveSurfaceY
import ru.arc.npc.turnNpcYawToward
import ru.arc.paper.display.PacketDisplay
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/** Only throwers count. A single persistent vandal cannot start the chase or nominate a bystander. */
internal class FairTavernBrawl {
    private val culprits = linkedMapOf<UUID, Int>()
    private var start: Int? = null
    private var restUntil = 0

    fun smash(id: UUID, t: Int): Boolean {
        if (t < restUntil) return false
        culprits[id] = t
        if (start != null || culprits.size < 2) return false
        start = t
        return true
    }

    fun tick(t: Int, present: (UUID) -> Boolean) {
        val chase = start
        culprits.entries.removeIf { (id, last) -> !present(id) || (chase == null && t - last >= 160) }
        if (chase != null && (t - chase >= DURATION || culprits.isEmpty())) {
            culprits.clear()
            restUntil = t + 60
            start = null
        }
    }

    fun target(t: Int): UUID? {
        if (culprits.isEmpty()) return null
        val chase = start ?: return culprits.keys.last()
        return culprits.keys.elementAt((t - chase) / 36 % culprits.size)
    }

    fun broom(t: Int): Double {
        val age = t - (start ?: return .0)
        return minOf(1.0, age / 8.0, (DURATION - age) / 8.0).coerceAtLeast(.0)
    }

    private companion object { const val DURATION = 140 }
}

internal class FairTavern(fair: FairPlay, at: Location) : FairAct(fair, at) {
    private class Toss(
        val owner: UUID, val victim: UUID?, val motion: FairTavernFlight, val start: Int, val atKeeper: Boolean,
    )
    private class Reply(val culprit: UUID, val start: Int)
    private class Head(val prop: OriginWorkshopProp, val scale: Double, var expires: Int) {
        var pose: OriginWorkshopCarryPose? = null
        var height = .0
    }

    private val home = local(-1.5, -1.0, .93).apply { yaw = normalizedNpcYaw(yaw) }
    private val feet = home.clone()
    private val counter = scenery(local(.0, .22, .0), 1.0)
    private val innkeeper = moving(1.6) { feet.clone().add(.0, 1.0, .0) }
    private val tray = scene(0) { counter }
    private val keeper = scene(2) { innkeeper }
    private val projectiles = scene()
    // The open brewery yard ends before the kitchen, staff counter and the public street.
    private val room = NpcRouteProfile("tavern", home.blockY,
        NpcRouteBounds(at.blockX - 9, at.blockX + 6, at.blockZ - 12, at.blockZ), maxVisited = 160)
    private val air = with(room.bounds) {
        BoundingBox(minX.toDouble(), home.y, minZ.toDouble(), maxX + 1.0, home.y + 4.5, maxZ + 1.0)
    }
    private val spots = listOf(-1, 1).map { side ->
        FairTarget("mug$side", local(side * (FairTavernModel.MUG_X + .056), FairTavernModel.MUG_Y + .036, .0),
            .259, .228, .19)
    }
    private val refill = IntArray(2)
    private val held = mutableSetOf<UUID>()
    private var reply: Reply? = null
    // At most one follow-up during a wind-up. A crowd cannot build an endless queue.
    private var nextReply: UUID? = null
    private val tosses = mutableListOf<Toss>()
    private val heads = mutableMapOf<UUID, Head>()
    private val brawl = FairTavernBrawl()
    private val warnings = OriginJobDeck(listOf("Эй, мои кружки!", "Посуду побереги!", "Это тебе не тир!"))
    private var now = 0
    private var shout = -100
    private var chaseShout = -1
    private var swing = -100
    private var stride = .0
    private var idle = true
    private var waypoint: NpcRouteCell? = null
    private val floor = mutableMapOf<NpcRouteCell, Boolean>()

    init {
        showTray()
        keeper.show(FairTavernModel.keeper(feet))
    }

    private fun showTray() = tray.show(FairTavernModel.tray(at, refill[0] == 0, refill[1] == 0))

    private fun inside(p: Player): Boolean {
        val pos = p.location
        return pos.world == world && pos.y - home.y in -.25..2.35 && room.allows(NpcRouteCell(pos.blockX, pos.blockZ))
    }

    override fun owns(id: UUID) = id in held
    override fun freeAim(id: UUID) = owns(id)

    override fun targets(player: Player): List<FairTarget> =
        if (owns(player.uniqueId) || !inside(player)) emptyList()
        else spots.filterIndexed { i, _ -> refill[i] == 0 }

    override fun click(player: Player, key: String) {
        val id = player.uniqueId
        if (!inside(player) || player.isInsideVehicle) return leave(id)
        if (owns(id)) {
            leave(id)
            launch(player)
            return
        }
        val index = spots.indexOfFirst { it.key == key }
        if (index < 0 || refill[index] != 0 || !fair.free(player)) return
        held += id
        try {
            fair.carry(player, FairTavernModel.mug())
        } catch (failure: Exception) {
            leave(id)
            throw failure
        }
        refill[index] = now + 24
        showTray()
        player.playSound(spots[index].center, Sound.BLOCK_DECORATED_POT_INSERT, .42f, 1.36f)
        player.sendActionBar(waiterText("ЛКМ или ПКМ — брось в бармена  ·  Смени слот, чтобы убрать"))
    }

    override fun leave(id: UUID) {
        if (held.remove(id)) fair.drop(id)
    }

    private fun launch(player: Player) {
        val eye = player.eyeLocation
        val ray = eye.direction
        val origin = eye.toVector()
        // Clip the length along the sightline. Clamping individual axes turns a diagonal miss sideways.
        val edge = air.rayTrace(origin, ray, 11.0)?.hitPosition?.distance(origin)
        val range = if (edge == null) 11.0 else (edge - .04).coerceIn(.0, 11.0)
        val reach = eye.distance(fairAim(player, range))
        val keeperHit = FairTavernModel.hit(keeper.parts, eye, reach)
        val candidates = world.players.filter {
            it != player && inside(it) && !it.isInsideVehicle && (owns(it.uniqueId) || fair.free(it))
        }
        val victim = fairVictim(player, candidates, keeperHit ?: reach)
        val playerHit = victim?.boundingBox?.expand(.12)?.rayTrace(origin, ray, keeperHit ?: reach)
        val distance = playerHit?.hitPosition?.distance(origin) ?: keeperHit ?: reach
        val end = eye.clone().add(ray.clone().multiply(distance)).jobPoint()
        var from = FairTavernModel.release(eye, player.mainHand == MainHand.RIGHT, distance)
        val hand = from.inWorld(world).toVector().subtract(origin)
        if (!air.contains(from.x, from.y, from.z) || hand.lengthSquared() > 1e-8 &&
            world.rayTraceBlocks(eye, hand, hand.length(), FluidCollisionMode.NEVER, true) != null) {
            from = eye.clone().add(ray.multiply(minOf(.45, distance * .5))).jobPoint()
        }
        toss(player.uniqueId, victim?.uniqueId, FairTavernFlight(from, end), keeperHit != null && victim == null)
    }

    private fun toss(owner: UUID, victim: UUID?, motion: FairTavernFlight, atKeeper: Boolean = false) {
        // The eye ray can clear a table even when the lower arc from the palm cannot.
        for (i in 1 until motion.hitTick) {
            val a = motion.center(i - 1)
            val next = motion.center(i)
            val d = next - a
            val vector = Vector(d.x, d.y, d.z)
            if (vector.lengthSquared() < 1e-8) continue
            val point = a.inWorld(world)
            val edge = if (air.contains(next.x, next.y, next.z)) null
                else air.rayTrace(point.toVector(), vector, vector.length())
            val hit = world.rayTraceBlocks(point, vector, vector.length(), FluidCollisionMode.NEVER, true) ?: edge ?: continue
            motion.stop(i, hit.hitPosition.toLocation(world).jobPoint())
            break
        }
        tosses += Toss(owner, victim?.takeUnless { motion.blocked }, motion, now, atKeeper && !motion.blocked)
        world.playSound(motion.center(0).inWorld(world), Sound.ENTITY_SNOWBALL_THROW, .46f, .73f)
        showTosses()
    }

    private fun showTosses() = projectiles.show(buildList {
        for (f in tosses) for (p in f.motion.frame(now - f.start)) add(p.copy(key = "${f.owner}-${f.motion.returning}-${f.start}-${p.key}"))
    })

    override fun tick(t: Int, viewers: List<Player>) {
        now = t
        if (t in refill) {
            for (i in refill.indices) if (refill[i] == t) refill[i] = 0
            showTray()
        }
        if (held.isEmpty() && heads.isEmpty() && tosses.isEmpty() && brawl.target(t) == null && reply == null && idle) return
        fun guest(id: UUID) = viewers.firstOrNull { it.uniqueId == id && inside(it) &&
            !it.isInsideVehicle && (owns(id) || fair.free(it)) }
        held.removeIf { id ->
            val drop = guest(id) == null
            if (drop) fair.drop(id)
            drop
        }
        brawl.tick(t) { guest(it) != null }
        if (t == chaseShout && brawl.broom(t) > .0) scold(true)
        if (tosses.isNotEmpty()) {
            tosses.removeIf { f ->
                val age = t - f.start
                if (age <= f.motion.hitTick && guest(f.owner) == null) return@removeIf true
                if (age == f.motion.hitTick) smash(f, f.victim?.let(::guest))
                age >= f.motion.hitTick + 10
            }
            showTosses()
        }
        heads.entries.removeIf { (id, head) ->
            val player = if (t < head.expires) guest(id) else null
            if (player == null || player.pose != Pose.STANDING && player.pose != Pose.SNEAKING) {
                head.prop.remove()
                true
            } else {
                follow(head, player)
                false
            }
        }
        nextReply?.let { if (guest(it) == null) nextReply = null }
        val action = reply
        if (action != null) {
            val player = guest(action.culprit)
            val age = t - action.start
            if (player == null || age >= FairTavernModel.SETTLED) {
                reply = nextReply?.let { Reply(it, t) }
                nextReply = null
                val next = reply
                if (next != null) animate(guest(next.culprit)?.location, 0)
                else animate(brawl.target(t)?.let(::guest)?.location)
            } else {
                if (age % 2 == 0) animate(player.location, age)
                if (age == FairTavernModel.RELEASE) {
                    // Snapshot once. The mug neither homes in on a dodging guest nor recruits a bystander.
                    val target = player.eyeLocation.subtract(.0, .22, .0).jobPoint()
                    val from = FairTavernModel.returnFrom(feet)
                    if (air.contains(from.x, from.y, from.z) && air.contains(target.x, target.y, target.z)) {
                        toss(action.culprit, action.culprit, FairTavernFlight(from, target, returning = true))
                    }
                }
            }
        } else if (t % 2 == 0 && (!idle || t - shout <= 32 || brawl.broom(t) > .0)) {
            animate(brawl.target(t)?.let(::guest)?.location)
        }
    }

    private fun smash(f: Toss, victim: Player?) {
        val contact = f.motion.impact
        world.playSound(contact.inWorld(world), Sound.BLOCK_DECORATED_POT_SHATTER, .63f, 1.26f)
        if (victim != null && victim.boundingBox.expand(.16).contains(contact.x, contact.y, contact.z)) {
            val head = heads.getOrPut(victim.uniqueId) { foam(victim) }
            head.expires = now + 200
            val eye = victim.eyeLocation
            victim.spawnParticle(Particle.SNOWFLAKE, eye.add(eye.direction.multiply(.75)), 12, .23, .14, .08, .025)
            world.playSound(contact.inWorld(world), Sound.ENTITY_PLAYER_SPLASH, .34f, 1.65f)
        }
        if (f.motion.returning) return
        val direct = f.atKeeper && FairTavernModel.touches(keeper.parts, contact)
        if (direct && reply != null) nextReply = f.owner
        else if (direct) {
            reply = Reply(f.owner, now)
            if (now - shout >= PILLORY_REPLY_TICKS) {
                shout = now
                fun bubble() = feet.clone().add(.0, 2.035, .0)
                fair.say(bubble(), "Лови сдачу!", follow = ::bubble)
            }
        }
        if (brawl.smash(f.owner, now)) {
            // Let the first bubble finish before the broom gets its own line.
            if (now - shout < PILLORY_REPLY_TICKS) chaseShout = shout + PILLORY_REPLY_TICKS + 1
            else scold(true)
        } else if (now - shout >= 52) scold(false)
    }

    private fun scold(chase: Boolean) {
        shout = now
        fun bubble() = feet.clone().add(.0, 2.035, .0)
        fair.say(bubble(), if (chase) "А ну, марш отсюда!" else warnings.draw(), follow = ::bubble)
    }

    private fun foam(player: Player): Head {
        val scale = player.getAttribute(Attribute.SCALE)?.value ?: 1.0
        val parts = FairTavernModel.foam.map { p ->
            OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(p.at.x * scale, p.at.y * scale, p.at.z * scale),
                OriginWorkshopGamePartSize((p.width * scale).toFloat(), (p.height * scale).toFloat(),
                    (p.depth * scale).toFloat()), p.material)
        }
        val pending = mutableListOf<PacketDisplay>()
        try {
            val prop = OriginWorkshopProp(renderer, player.location, parts, onSpawn = { pending.add(it) })
            for (d in pending) {
                d.hideFrom(player.uniqueId)
                d.displayWidth = 0f
                d.displayHeight = 0f
                d.viewRange = 20f / 64f
                d.brightness = Display.Brightness(15, 15)
                d.pauseWhenNotObserved = false
            }
            return Head(prop, scale, now + 200)
        } catch (failure: Exception) {
            pending.forEach(PacketDisplay::remove)
            throw failure
        }
    }

    private fun follow(head: Head, player: Player) {
        val pose = PilloryPose(player.bodyYaw, player.yaw, player.pitch, player.pose == Pose.SNEAKING, false)
            .on(PillorySurface.HAIR)
        if (head.pose == pose && head.height == player.height) return
        head.prop.carry(player, pose.copy(center = pose.center.copy(y = pose.center.y * head.scale)))
        head.pose = pose
        head.height = player.height
    }

    private fun animate(target: Location?, replyAge: Int = -1) {
        if (replyAge >= 0 && target != null) {
            idle = false
            feet.yaw = turnNpcYawToward(feet.yaw, npcRouteYaw(feet.x, feet.z, target.x, target.z), 39f)
            keeper.show(FairTavernModel.keeper(feet, anger = .75, replyAge = replyAge))
            return
        }
        val broom = brawl.broom(now)
        val pursuing = broom > .0 && target != null
        val goal = if (pursuing) requireNotNull(target) else home
        val gap = hypot(goal.x - feet.x, goal.z - feet.z)
        val reached = gap <= if (pursuing) 1.49 else .001
        if (reached && pursuing && now - swing >= 26) swing = now
        val age = now - swing
        val sweeping = pursuing && age in 0..12
        val sweep = if (sweeping) sin(PI * age / 12) else .0
        if (sweeping && age == 4) world.playSound(feet, Sound.ENTITY_PLAYER_ATTACK_SWEEP, .44f, .8f)
        val walk = if (!reached && !sweeping) step(goal) else null
        val face = walk ?: target?.takeIf { pursuing || now - shout < 32 }
        val yaw = if (face == null) home.yaw else npcRouteYaw(feet.x, feet.z, face.x, face.z)
        feet.yaw = turnNpcYawToward(feet.yaw, yaw, 39f)
        if (walk != null) {
            val v = npcRouteHorizontalVelocity(feet.x, feet.z, walk.x, walk.z, .38)
            feet.add(v)
            stride += v.length() * 4.12
        } else {
            stride = .0
            if (!pursuing) {
                floor.clear()
                waypoint = null
                // A changed floor or an unloaded chunk must not strand an idle packet actor.
                if (!reached) feet.set(home.x, home.y, home.z)
            }
        }
        val shoutAge = now - shout
        idle = !pursuing && shoutAge >= 32 && feet == home && waypoint == null
        val anger = if (shoutAge in 0..30) abs(sin(PI * shoutAge / 9)) * (1 - shoutAge / 38.0) else .0
        keeper.show(FairTavernModel.keeper(feet, stride, maxOf(anger, .42 * broom), broom, sweep))
    }

    /** Replan at cell centres. The direct cardinal edges keep the actor clear of table corners. */
    private fun step(goal: Location): Location? {
        fun NpcRouteCell.center() = Location(world, x + .5, home.y, z + .5)
        waypoint?.center()?.takeIf { feet.distanceSquared(it) > 1e-6 }?.let { return it }
        val start = NpcRouteCell(feet.blockX, feet.blockZ)
        val end = NpcRouteCell(goal.blockX, goal.blockZ)
        fun clear(cell: NpcRouteCell) = floor.getOrPut(cell) {
            world.isChunkLoaded(cell.x shr 4, cell.z shr 4) && resolveSurfaceY(world, room, cell) != null
        }
        // A player can jump onto a stool. Stop beside it instead of walking through the seat.
        val goals = if (clear(end) || goal === home) listOf(end) else listOf(
            end.copy(x = end.x + 1), end.copy(x = end.x - 1), end.copy(z = end.z + 1), end.copy(z = end.z - 1),
        )
        val path = findNpcGridPath(start, goals, room, isWalkable = ::clear)
        waypoint = path?.getOrNull(1)
        return waypoint?.center()
    }

    override fun close() {
        try {
            held.toList().forEach(::leave)
            reply = null
            nextReply = null
            heads.values.forEach { it.prop.remove() }
            heads.clear()
            tosses.clear()
        } finally {
            super.close()
        }
    }
}
