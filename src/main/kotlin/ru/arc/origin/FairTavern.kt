package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.block.BlockFace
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
import ru.arc.paper.display.PaperPacketDisplays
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

internal class FairTavern(
    fair: FairPlay, at: Location, flights: PaperPacketDisplays = fair.renderer,
    private val diners: (Location) -> List<FairMugDiner> = ::fairMugDiners,
) : FairAct(fair, at) {
    private class Toss(
        val owner: UUID, val victim: UUID?, val motion: FairTavernFlight, val start: Int, val atKeeper: Boolean,
        val diners: List<FairMugDiner>, var diner: FairMugDiner?,
    ) {
        var departed = false
    }
    private class Reply(val culprit: UUID, val start: Int)
    // A spectator outside the articulated audience still sees the native passenger and its foam.
    private inner class GuestFoam(val diner: FairMugDiner) : AutoCloseable {
        val native = renderer.createAudienceGroup { OriginDiningModule.guestHead(diner, it) == null }
        private val posed = renderer.createAudienceGroup { OriginDiningModule.guestHead(diner, it) != null }
        private val cap = OriginJobScene(renderer, world, 2, displayRange = 24f / 64f, audienceAt = { posed })
        private var last: JobPart? = null

        fun follow() {
            val head = OriginDiningModule.guestHead(diner)
            if (head == last) return
            last = head
            cap.show(if (head == null) emptyList() else FairTavernModel.seatedFoam(head))
        }

        override fun close() {
            cap.close()
            posed.close()
            native.close()
        }
    }

    private class Head(val prop: OriginWorkshopProp, val scale: Double, var expires: Int, val diner: FairMugDiner?,
                       val attached: GuestFoam?) {
        var pose: OriginWorkshopCarryPose? = null
        var height = .0
    }

    private val home = local(-1.5, -1.0, .93).apply { yaw = normalizedNpcYaw(yaw) }
    private val feet = home.clone()
    private val counter = scenery(local(.0, .22, .0), 1.0)
    private val innkeeper = moving(1.6) { feet.clone().add(.0, 1.0, .0) }
    private val tray = scene(2) { counter }
    private val keeper = scene(2) { innkeeper }
    val snowParts get() = keeper.parts
    private val projectiles = OriginJobScene(flights, world, frameTicks = 1, displayRange = PILLORY_VIEW_RANGE)
    // The open brewery yard ends before the kitchen, staff counter and the public street.
    private val room = NpcRouteProfile("tavern", home.blockY,
        NpcRouteBounds(at.blockX - 9, at.blockX + 6, at.blockZ - 12, at.blockZ), maxVisited = 160)
    // The paved floor includes the outer tables, the south row and the waiter's
    // aisle. The public path starts at x=3 and the kitchen behind the counter at z=56.
    private val hall = NpcRouteBounds(at.blockX - 17, at.blockX + 7, at.blockZ - 16, at.blockZ + 3)
    private val air = with(hall) {
        BoundingBox(minX.toDouble(), home.y, minZ.toDouble(), maxX + 1.0, home.y + 24, maxZ + 1.0)
    }
    private val spots = listOf(-1, 1).map { side ->
        FairTarget("mug$side", local(side * (FairTavernModel.MUG_X + .056), FairTavernModel.MUG_Y + .036, .0),
            .259, .228, .19)
    }
    private val pour = FairTavernPour(at, home, feet, tray, keeper)
    private val stock = FairMugStock(at) { center ->
        val group = scenery(center, .45)
        scene(0) { group }
    }
    private val held = mutableSetOf<UUID>()
    private var reply: Reply? = null
    // At most one follow-up during a wind-up. A crowd cannot build an endless queue.
    private var nextReply: UUID? = null
    private val tosses = mutableListOf<Toss>()
    private val heads = mutableMapOf<UUID, Head>()
    private val brawl = FairTavernBrawl()
    private val warnings = OriginJobDeck(listOf("Эй, мои кружки!", "Посуду побереги!", "Это тебе не тир!"))
    private val guests = OriginJobDeck(listOf("Мне без пены!", "Мне бы салфетку!", "Ну и тост!"))
    private val waiters = OriginJobDeck(listOf("Посуду я заберу!", "У меня руки заняты!", "Чаевые так не дают!"))
    private val voice = "fair-mug:${UUID.randomUUID()}"
    private var now = 0
    private var shout = -100
    private var chaseShout = -1
    private var swing = -100
    private var stride = .0
    private var idle = true
    private var waypoint: NpcRouteCell? = null
    private val floor = mutableMapOf<NpcRouteCell, Boolean>()

    init {
        keeper.show(FairTavernModel.keeper(feet))
    }

    private val mugHit = FairMugHit()

    private fun inHall(pos: Location) = pos.world == world && pos.y - home.y in -.25..2.35 &&
        NpcRouteCell(pos.blockX, pos.blockZ) in hall

    private fun inYard(p: Player) = p.location.let { inHall(it) && room.allows(NpcRouteCell(it.blockX, it.blockZ)) }

    override fun inRange(id: UUID, position: Location) = inHall(position) || super.inRange(id, position)
    override fun owns(id: UUID) = id in held
    override fun freeAim(id: UUID) = owns(id)

    override fun targets(player: Player): List<FairTarget> =
        if (owns(player.uniqueId) || !inHall(player.location)) emptyList()
        else spots.filterIndexed { i, _ -> pour.ready(i) } + stock.targets()

    override fun click(player: Player, key: String) {
        val id = player.uniqueId
        if (!inHall(player.location) || player.isInsideVehicle) return leave(id)
        if (owns(id)) {
            leave(id)
            launch(player)
            return
        }
        val index = spots.indexOfFirst { it.key == key }
        if (!fair.free(player)) return
        val target = if (index >= 0) spots[index].takeIf { pour.ready(index) } ?: return
            else stock.available(key) ?: return
        held += id
        try {
            fair.carry(player, FairTavernModel.mug())
        } catch (failure: Exception) {
            leave(id)
            throw failure
        }
        if (index >= 0) pour.take(index, now) else stock.take(target, now)
        player.playSound(target.center, Sound.BLOCK_DECORATED_POT_INSERT, .42f, 1.36f)
        player.sendActionBar(waiterText("ЛКМ или ПКМ — брось кружку  ·  Смени слот, чтобы убрать"))
    }

    override fun leave(id: UUID) {
        if (held.remove(id)) fair.drop(id)
    }

    private fun launch(player: Player) {
        val eye = player.eyeLocation
        val ray = eye.direction
        val origin = eye.toVector()
        val edge = air.rayTrace(origin, ray, 22.0)
        val range = edge?.hitPosition?.distance(origin)?.minus(.04)?.coerceIn(.0, 22.0) ?: 22.0
        val wall = world.rayTraceBlocks(eye, ray, range, FluidCollisionMode.NEVER, true)
        val reach = wall?.hitPosition?.distance(origin) ?: range
        val keeperHit = FairTavernModel.hit(keeper.parts, eye, reach)
        val candidates = world.players.filter {
            it != player && inYard(it) && !it.isInsideVehicle && (owns(it.uniqueId) || fair.free(it))
        }
        val victim = fairVictim(player, candidates, keeperHit ?: reach)
        val playerHit = victim?.boundingBox?.expand(.12)?.rayTrace(origin, ray, keeperHit ?: reach)
        var distance = playerHit?.hitPosition?.distance(origin) ?: keeperHit ?: reach
        val actors = diners(home).filter { it.present(world) && player.canSee(it.actor) }
        var diner: FairMugDiner? = null
        for (actor in actors) {
            val contact = actor.trace(player, origin, ray, distance) ?: continue
            distance = contact.hitPosition.distance(origin)
            diner = actor
        }
        val miss = diner == null && victim == null && keeperHit == null
        val aim = eye.clone().add(ray.clone().multiply(distance)).jobPoint()
        // A clear sightline ends in a descending arc to the floor, never a burst
        // against the invisible bounds of the play area.
        val floor = miss && wall == null
        val end = if (floor) aim.copy(y = home.y) else aim
        val face = if (floor) BlockFace.UP else if (miss) wall?.hitBlockFace else null
        val loft = if (floor) (aim.y - eye.y).coerceIn(.0, 5.0) else .0
        var from = FairTavernModel.release(eye, player.mainHand == MainHand.RIGHT, distance)
        val hand = from.inWorld(world).toVector().subtract(origin)
        if (!air.contains(from.x, from.y, from.z) || hand.lengthSquared() > 1e-8 &&
            world.rayTraceBlocks(eye, hand, hand.length(), FluidCollisionMode.NEVER, true) != null) {
            from = eye.clone().add(ray.multiply(minOf(.45, distance * .5))).jobPoint()
        }
        val flight = FairTavernFlight(from, end, surface = face, loft = loft)
        toss(player.uniqueId, victim?.uniqueId?.takeIf { diner == null }, flight,
            keeperHit != null && victim == null && diner == null, actors, diner)
    }

    private fun toss(owner: UUID, victim: UUID?, motion: FairTavernFlight, atKeeper: Boolean = false,
                     actors: List<FairMugDiner> = emptyList(), diner: FairMugDiner? = null) {
        tosses += Toss(owner, victim, motion, now, atKeeper, actors, diner)
        world.playSound(motion.center(0).inWorld(world), Sound.ENTITY_SNOWBALL_THROW, .46f, .73f)
        showTosses()
    }

    // Trace the actual arc, including the low first segment over a table. A
    // passing waiter can intercept it without moving the endpoint after release.
    private fun advance(f: Toss, age: Int, viewer: Player?) {
        val a = f.motion.center(age - 1)
        val d = f.motion.center(age) - a
        val ray = Vector(d.x, d.y, d.z)
        if (ray.lengthSquared() < 1e-8) return
        val start = a.inWorld(world)
        val origin = start.toVector()
        var hit = world.rayTraceBlocks(start, ray, ray.length(), FluidCollisionMode.NEVER, true)
        var nearest = hit?.hitPosition?.distance(origin) ?: ray.length()
        var diner: FairMugDiner? = null
        for (candidate in f.diners) {
            if (!candidate.present(world)) continue
            val contact = candidate.trace(viewer, origin, ray, nearest) ?: continue
            nearest = contact.hitPosition.distance(origin)
            hit = contact
            diner = candidate
        }
        val impact = hit ?: return
        f.diner = diner
        f.motion.stop(age, impact.hitPosition.toLocation(world).jobPoint(), if (diner == null) impact.hitBlockFace else null)
    }

    private fun showTosses() = projectiles.show(buildList {
        for (f in tosses) for (p in f.motion.frame(now - f.start)) add(p.copy(key = "${f.owner}-${f.motion.returning}-${f.start}-${p.key}"))
    })

    override fun tick(t: Int, viewers: List<Player>) {
        now = t
        stock.tick(t, viewers.isNotEmpty())
        val quiet = held.isEmpty() && heads.isEmpty() && tosses.isEmpty() && brawl.target(t) == null && reply == null && idle
        if (pour.tick(t, quiet && viewers.any { inHall(it.location) }, !idle || reply != null || brawl.broom(t) > .0 || t - shout < 32)) {
            idle = false
        }
        if (quiet) return
        fun guest(id: UUID) = viewers.firstOrNull { it.uniqueId == id && inHall(it.location) &&
            !it.isInsideVehicle && (owns(id) || fair.free(it)) }
        held.removeIf { id ->
            val drop = guest(id) == null
            if (drop) fair.drop(id)
            drop
        }
        brawl.tick(t) { guest(it)?.let(::inYard) == true }
        if (t == chaseShout && brawl.broom(t) > .0) scold(true)
        if (tosses.isNotEmpty()) {
            tosses.removeIf { f ->
                val age = t - f.start
                val owner = if (age <= f.motion.hitTick) guest(f.owner) else null
                if (age <= f.motion.hitTick && owner == null) f.departed = true
                if (age in 1 until f.motion.hitTick) advance(f, age, owner)
                if (age == f.motion.hitTick) smash(f, f.victim?.let(::guest), owner)
                age >= f.motion.hitTick + 10
            }
            showTosses()
        }
        heads.entries.removeIf { (id, head) ->
            val player = when {
                t >= head.expires -> null
                head.diner != null -> head.diner.takeIf { it.present(world) }?.actor
                else -> guest(id)
            }
            if (player == null || player.pose != Pose.STANDING && player.pose != Pose.SNEAKING) {
                clearHead(head)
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
                if (next != null) animate(guest(next.culprit), 0)
                else animate(brawl.target(t)?.let(::guest))
            } else {
                if (age % 2 == 0) animate(player, age)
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
            animate(brawl.target(t)?.let(::guest))
        }
    }

    private fun smash(f: Toss, victim: Player?, owner: Player?) {
        val contact = f.motion.impact
        fun touches(player: Player) = player.boundingBox.expand(.16).contains(contact.x, contact.y, contact.z)
        val diner = f.diner?.takeIf { it.present(world) && (f.motion.blocked || it.touches(owner, contact)) }
        val direct = !f.motion.blocked && f.atKeeper && FairTavernModel.touches(keeper.parts, contact)
        val hitPlayer = !f.motion.blocked && victim != null && touches(victim)
        if (!direct && !hitPlayer && diner == null && (f.atKeeper || f.victim != null || f.diner != null) &&
            f.motion.fall(home.y, air)) {
            f.diner = null
            advance(f, now - f.start, owner)
            return
        }
        world.playSound(contact.inWorld(world), Sound.BLOCK_DECORATED_POT_SHATTER, .63f, 1.26f)
        // The airborne prop still lands for bystanders after a disconnect. An
        // abandoned throw cannot recruit a culprit, start a reply or mark anyone.
        if (f.departed) return
        if (!f.motion.returning && owner != null && (direct || hitPlayer || diner != null)) mugHit.show(owner)
        if (diner != null) {
            if (owner != null) OriginDiningModule.mugReaction(diner, owner)
            splash(diner, contact)
        }
        if (hitPlayer) {
            val head = heads.getOrPut(victim.uniqueId) { foam(victim) }
            head.expires = now + 200
            victim.showFoamSplash()
            world.playSound(contact.inWorld(world), Sound.ENTITY_PLAYER_SPLASH, .34f, 1.65f)
        }
        if (f.motion.returning) return
        if (direct && reply != null) nextReply = f.owner
        else if (direct) {
            reply = Reply(f.owner, now)
            if (now - shout >= PILLORY_REPLY_TICKS) {
                shout = now
                fun bubble() = feet.clone().add(.0, 2.035, .0)
                fair.say(bubble(), "Лови сдачу!", follow = ::bubble)
            }
        }
        if (owner != null && inYard(owner) && brawl.smash(f.owner, now)) {
            // Let the first bubble finish before the broom gets its own line.
            if (now - shout < PILLORY_REPLY_TICKS) chaseShout = shout + PILLORY_REPLY_TICKS + 1
            else scold(true)
        } else if (diner == null && now - shout >= 52) scold(false)
    }

    private fun splash(diner: FairMugDiner, contact: JobPoint) {
        val actor = diner.actor
        // The dining service keeps its seat, route, items and dialogue.
        actor.playHurtAnimation(npcRouteYaw(actor.x, actor.z, contact.x, contact.z))
        world.playSound(contact.inWorld(world), Sound.ENTITY_PLAYER_SPLASH, .34f, 1.65f)
        val head = heads.getOrPut(actor.uniqueId) { foam(actor, diner) }
        head.expires = now + 60
        if (OriginNpcHolograms.hasTemporaryBubble(diner.id)) return
        val line = if (diner.waiter) waiters.draw() else guests.draw()
        if (!OriginNpcHolograms.showTemporaryBubble(diner.id, listOf(line), PILLORY_REPLY_TICKS, voice)) {
            fun bubble() = actor.eyeLocation.add(.0, .58, .0)
            fair.say(bubble(), line, follow = { if (diner.present(world)) bubble() else null })
        }
    }

    private fun clearHead(head: Head) {
        head.prop.remove()
        head.attached?.close()
        head.diner?.let { OriginNpcHolograms.clearTemporaryBubble(it.id, voice) }
    }

    private fun scold(chase: Boolean) {
        shout = now
        fun bubble() = feet.clone().add(.0, 2.035, .0)
        fair.say(bubble(), if (chase) "А ну, марш отсюда!" else warnings.draw(), follow = ::bubble)
    }

    private fun foam(player: Player, diner: FairMugDiner? = null): Head {
        val scale = player.getAttribute(Attribute.SCALE)?.value ?: 1.0
        val parts = FairTavernModel.foam.map { p ->
            OriginWorkshopWorkpiecePiece(OriginWorkshopPoint(p.at.x * scale, p.at.y * scale, p.at.z * scale),
                OriginWorkshopGamePartSize((p.width * scale).toFloat(), (p.height * scale).toFloat(),
                    (p.depth * scale).toFloat()), p.material)
        }
        val pending = mutableListOf<PacketDisplay>()
        val attached = diner?.takeUnless { it.waiter }?.let { GuestFoam(it) }
        try {
            val prop = OriginWorkshopProp(renderer, player.location, parts, onSpawn = { pending.add(it) })
            for (d in pending) {
                if (attached != null) d.audienceGroup = attached.native
                d.displayWidth = 0f
                d.displayHeight = 0f
                d.viewRange = (if (diner == null) 20f else 24f) / 64f
                d.brightness = Display.Brightness(15, 15)
                d.pauseWhenNotObserved = false
            }
            return Head(prop, scale, now + 200, diner, attached)
        } catch (failure: Exception) {
            pending.forEach(PacketDisplay::remove)
            attached?.close()
            throw failure
        }
    }

    private fun follow(head: Head, player: Player) {
        head.attached?.follow()
        val pose = PilloryPose(player.bodyYaw, player.yaw, player.pitch, player.pose == Pose.SNEAKING, false)
            .on(PillorySurface.HAIR)
        if (head.pose == pose && head.height == player.height) return
        // The entire cap is above the eye in head space, even with the head tilted.
        head.prop.carry(player, pose.copy(center = pose.center.copy(y = pose.center.y * head.scale)),
            pose.wornInterpolation(head.pose))
        head.pose = pose
        head.height = player.height
    }

    private fun animate(guest: Player?, replyAge: Int = -1) {
        val target = guest?.location
        val previous = keeper.parts.first { it.key == "head" }
        if (replyAge >= 0 && target != null) {
            idle = false
            feet.yaw = turnNpcYawToward(feet.yaw, npcRouteYaw(feet.x, feet.z, target.x, target.z), 39f)
            keeper.show(FairTavernModel.keeper(feet, anger = .75, replyAge = replyAge,
                eyes = guest.eyeLocation.jobPoint(), previousHead = previous))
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
        val watching = pursuing || now - shout < 32
        val face = walk ?: target?.takeIf { watching }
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
        val anger = if (shoutAge in 0..30) abs(sin(PI * shoutAge / 9)) * (1 - shoutAge / 38.0) else .0
        val frame = FairTavernModel.keeper(feet, stride, maxOf(anger, .42 * broom), broom, sweep,
            eyes = if (watching) guest?.eyeLocation?.jobPoint() else null, previousHead = previous)
        val head = frame.first { it.key == "head" }
        idle = !pursuing && shoutAge >= 32 && feet == home && waypoint == null &&
            head.pitch == .0 && head.yaw == frame.first().yaw
        keeper.show(frame)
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
            heads.values.forEach(::clearHead)
            heads.clear()
            tosses.clear()
        } finally {
            try { mugHit.close() } finally {
                try { projectiles.close() } finally { super.close() }
            }
        }
    }
}
