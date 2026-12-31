package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

private val snowMaterials = SnowPiece.entries.mapTo(mutableSetOf()) { it.material }

internal fun snowHint(ru: String, en: String, player: Player, click: Boolean = false): Component {
    val english = player.locale().language == "en"
    val label = Component.text(if (english) en else ru, TextColor.color(0xFFF0B7))
    if (!click) return label
    return originControl("lmb", if (english) "LMB" else "ЛКМ", '\uE53B').appendSpace()
        .append(originControl("rmb", if (english) "RMB" else "ПКМ", '\uE53C')).appendSpace().append(label)
}

private fun snowRightHint(ru: String, en: String, player: Player) =
    originControl("rmb", if (player.locale().language == "en") "RMB" else "ПКМ", '\uE53C')
        .appendSpace().append(snowHint(ru, en, player))

internal fun snowShovelHint(player: Player, wall: Boolean) =
    originControl("lmb", if (player.locale().language == "en") "LMB" else "ЛКМ", '\uE53B').appendSpace()
        .append(if (wall) snowHint("Лопатой по стене — бойница", "Dig a firing slit with the shovel", player)
            else snowHint("Лопатой по кому — стенка", "Hit the ball with a shovel to build a wall", player))

internal fun snowPatchHint(player: Player) = snowRightHint(
    "Снежком из сугроба — заделать брешь", "Patch a gap with snow from a drift", player)

private class SnowGuide(val build: SnowBuild, val scene: OriginJobScene) {
    val glint = OriginJobGlint()
    var prompt: Component? = null
    var repeatAt = 0L
    var view: Location? = null
    var diameter = .0
    var readyLabel: PacketTextDisplay? = null
    var labelAt: JobPoint? = null
}

/** Public shapes and private work points share one world, but no inventory or native world blocks. */
internal class OriginSnowSculptures(
    private val world: World, private val displays: PaperPacketDisplays,
    private val moving: PaperPacketDisplays = displays,
) : AutoCloseable {
    private val ground = OriginSnowGround(world)
    private val builds = linkedSetOf<SnowBuild>()
    val forts = OriginSnowForts(world, displays)
    private val sites = OriginSnowSites(world, ground, builds, forts.walls)
    val active get() = builds.isNotEmpty() || forts.walls.isNotEmpty()
    fun attached(id: UUID) = builds.firstOrNull { it.owner == id && it.attached }
    fun rolling(id: UUID) = attached(id) ?: builds.lastOrNull { it.owner == id && it.rolling }
    private val guides = mutableMapOf<UUID, SnowGuide>()
    private var clock = 0L
    private var warnAfter = 0L
    private var controls: OriginJobControls? = null

    fun begin(player: Player, at: JobPoint): Boolean {
        val id = player.uniqueId
        val loose = builds.count { it.owner == id && it.rolling }
        if (loose >= 3) {
            player.sendActionBar(snowHint("Сначала поставь один из трёх комьев", "Place one of your three snowballs first", player))
            return false
        }
        val adding = builds.any { it.owner == id && it.canAddBall && it.ready }
        if (!adding && builds.count { it.owner == id && it.placed } >= 3) {
            player.sendActionBar(snowHint("У тебя уже три снеговика", "You already have three snowmen", player))
            return false
        }
        if (builds.size + forts.walls.size >= SNOW_SITE_LIMIT && (!adding || loose > 0)) {
            player.sendActionBar(snowHint("На площади уже много снежных построек", "The square is full of snow sculptures", player))
            return false
        }
        if (!ground.fits(player, at, SNOW_START, SNOW_START) ||
            !sites.separate(at, SnowStack(listOf(SNOW_START)))) {
            player.sendActionBar(snowHint("Выбери свободный сугроб", "Choose a clear patch of snow", player))
            return false
        }
        val held = attached(id)
        if (held != null && !release(held)) return false
        attach(player, newBall(id, at))
        return true
    }

    private fun newBall(owner: UUID, at: JobPoint): SnowBuild {
        fun scene(fixed: Boolean) = if (fixed) OriginJobScene(displays, world, 1, displayRange = 1f)
            else OriginJobScene(moving, world, 2, displayRange = 1f)
        return SnowBuild(owner, at, scene(false), clock, if (moving === displays) null else ::scene)
    }

    private fun advance(ball: SnowBuild, player: Player, push: JobPoint?, fall: SnowFall?, growth: Double = .0): Boolean {
        val length = if (push == null) .0 else minOf(growth, hypot(push.x, push.z))
        val size = minOf(SNOW_ROLLED, ball.diameter + .06 * length)
        val step = ground.step(player, ball.base, push, size, fall) ?: return false
        val next = if (length == .0 || step.travel == .0 || ball.diameter == SNOW_ROLLED) ball.stack
            else SnowStack(listOf(minOf(SNOW_ROLLED, ball.diameter + .06 * minOf(length, step.travel))))
        if (!sites.separate(step.base, next, ball)) return false
        ball.advance(step, next)
        return true
    }

    private fun push(ball: SnowBuild, player: Player, motion: JobPoint, growth: Double): Boolean {
        // A snug passage may have room for the ball but not another layer of snow.
        fun along(direction: JobPoint) = advance(ball, player, direction, null, growth) ||
            (ball.diameter < SNOW_ROLLED && advance(ball, player, direction, null))
        if (along(motion)) return true
        if (abs(motion.x) < .01 || abs(motion.z) < .01) return false
        // Keep only the unblocked component of a glancing push, never its full length.
        val x = motion.copy(z = .0)
        val z = motion.copy(x = .0)
        return if (abs(motion.x) >= abs(motion.z)) along(x) || along(z) else along(z) || along(x)
    }

    /** Always anchor in front, even while stationary, reversing, crossing a wall or changing yaw
     * during a drop. Only the vertical animation depends on the paving under the display. */
    private fun follow(ball: SnowBuild, player: Player) {
        val location = player.location
        val feet = location.jobPoint()
        val before = ball.previous
        val stride = snowStride(before, feet)
        val push = ball.nudge?.next()
        if (push == null) ball.nudge = null
        val extra = if (push == null) .0 else minOf(1.0 - ball.lead, hypot(push.x, push.z))
        val unchanged = before == feet && ball.heading == location.yaw
        ball.expires = clock + SNOW_BALL_LIFE
        if (unchanged && extra == .0 && ball.descent == .0 && clock % 10L != 0L) return
        val lead = (ball.lead + extra - .5 * stride).coerceIn(.0, 1.0)
        val distance = stride + extra
        val wasReady = ball.ready
        val size = minOf(SNOW_ROLLED, ball.diameter + .06 * distance)
        val front = snowFront(feet, location.yaw, size, lead)
        val floor = ground.rollingFloor(player, front)
        val drop = ball.base.y - floor
        val speed = if (drop > .25 || ball.descent > .0) minOf(.9, ball.descent + .08) else .0
        val descending = speed > .0 && drop > speed
        val landed = ball.descent > .0 && !descending
        val next = front.copy(y = if (descending) ball.base.y - speed else floor)
        ball.previous = feet
        ball.heading = location.yaw
        ball.lead = lead
        ball.descent = if (descending) speed else .0
        if (next == ball.base && distance == .0) return
        val snap = !ball.base.near(next, maxOf(1.25, size * .5))
        ball.base = next
        if (size != ball.diameter) ball.stack = SnowStack(listOf(size))
        if (distance > .0) {
            ball.spin += 2 * distance / size
            ball.yaw = if (stride > .0 && before != null) atan2(feet.x - before.x, feet.z - before.z)
                else -Math.toRadians(location.yaw.toDouble())
        }
        ball.draw(snap)
        if (!wasReady && ball.ready) player.playSound(next.inWorld(world), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .5f, 1.35f)
        if (landed) world.playSound(next.inWorld(world), Sound.BLOCK_SNOW_FALL, .65f, .8f)
        if (landed || distance > .0 && !descending && clock % 5 == 0L) OriginSnowEffect.gather(next.inWorld(world))
    }

    private fun move(ball: SnowBuild, player: Player) {
        if (ball.repairScene) ball.draw()
        if (ball.attached) return follow(ball, player)
        // Free balls still roll over lips, bounce off obstructions and fall under gravity.
        val fall = ball.fall
        val motion = if (fall == null) ball.nudge?.next() ?: return else null
        val growth = if (motion != null) hypot(motion.x, motion.z) else .0
        val wasReady = ball.ready
        ball.expires = clock + SNOW_BALL_LIFE
        // A blocked sideways drift can still have clear ground directly below it.
        val moved = if (fall == null) push(ball, player, checkNotNull(motion), growth)
        else advance(ball, player, null, fall) ||
            ((fall.velocity.x != .0 || fall.velocity.z != .0) &&
                advance(ball, player, null, SnowFall(JobPoint(.0, fall.velocity.y, .0))))
        if (!moved || ball.fall != null) ball.nudge = null
        if (!moved) {
            if (fall != null) {
                ball.cancelFall()
                ball.draw()
            }
            return
        }
        val landed = fall != null && ball.fall == null
        ball.draw()
        if (!wasReady && ball.ready) player.playSound(ball.base.inWorld(world), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .5f, 1.35f)
        if (landed) world.playSound(ball.base.inWorld(world), Sound.BLOCK_SNOW_FALL, .65f, .8f)
        if (landed || clock % 5 == 0L && ball.fall == null) OriginSnowEffect.gather(ball.base.inWorld(world))
    }

    fun contact(from: JobPoint, ray: Vector, reach: Double): SnowContact? {
        var nearest: SnowContact? = null
        for (shape in builds) {
            if (!shape.placed || !shape.inRange(from, reach)) continue
            val d = snowFigureDistance(shape.scene.parts, from.vector(), ray, nearest?.distance ?: reach) ?: continue
            nearest = SnowContact(d, SnowTarget(shape) { null })
        }
        return forts.contact(from.vector(), ray, nearest?.distance ?: reach) ?: nearest
    }

    fun patch(player: Player, consume: () -> Unit) = forts.patch(player, sites, clock, consume)
    fun breach(hit: SnowFortHit) = forts.breach(hit, clock)
    fun shovel(player: Player, rightClick: Boolean) = player.inventory.itemInMainHand.type.isSnowShovel() &&
        forts.shovel(player, rightClick, builds, sites, clock, ::remove)

    fun grow(player: Player, shape: SnowBuild) {
        if (shape !in builds || !shape.complete) return
        val old = shape.stack
        val next = minOf(SNOW_MAXIMUM, old.widest + .045)
        if (next == old.widest) return
        val larger = SnowStack(old.sizes.map { if (it == old.widest) next else minOf(next, it * (next / old.widest)) })
        if (!sites.room(player, shape, larger, shape.yaw)) return
        shape.stack = larger
        shape.expires = clock + SNOW_FIGURE_LIFE
        show(shape)
        invalidate(shape)
        player.playSound(shape.base.inWorld(world), Sound.BLOCK_SNOW_PLACE, .8f, .8f)
    }

    private fun material(player: Player): Material? = player.inventory.itemInMainHand.type.takeUnless {
        it.isAir && player.gameMode == GameMode.CREATIVE
    }

    private data class Aim(val build: SnowBuild, val piece: SnowPiece? = null, val pickup: Boolean = false)

    /** An exact hit always wins. The centre of a sculpture is only a way to discover nearby hints. */
    private fun selected(player: Player, hints: Boolean): Aim? {
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction
        val id = player.uniqueId
        val held = material(player)
        var best = Double.POSITIVE_INFINITY
        var hint: SnowBuild? = null
        for (shape in builds) {
            val own = id == shape.owner
            if (shape.fall != null || shape.rolling && !own) continue
            val reach = shape.workReach(player)
            if (!shape.inRange(from, reach)) continue
            if (shape.canDress) {
                val piece = shape.aimed(from, ray, held, reach)
                if (piece != null && sites.clearRay(player, shape, from, shape.socket(piece))) return Aim(shape, piece)
            }
            // A missed decoration, including an empty Survival hand over the nose,
            // must never remove the head underneath that socket.
            if (own && shape.pieces.isEmpty() && (!shape.canDress ||
                    held !in snowMaterials && shape.aimed(from, ray, null, reach) == null)) {
                val distance = snowFigureDistance(shape.scene.parts, eye.toVector(), ray, player.snowReach())
                if (distance != null && sites.clearRay(player, shape, from,
                        from.offset(ray.x * distance, ray.y * distance, ray.z * distance))) return Aim(shape, pickup = true)
            }
            if (!hints || !shape.canDress) continue
            if (!own && (!shape.canDress || SnowPiece.entries.none { shape.accepts(it, held) && it !in shape.pieces })) continue
            val offset = shape.center - from
            val distance = offset.dot(offset)
            val forward = ray.dot(offset.vector())
            if (forward < .0 || (forward * forward < distance * .28 && !shape.rolling && distance > 4.0)) continue
            val weight = distance - forward * forward + distance * .05
            if (weight < best && sites.clearRay(player, shape, from, shape.center)) {
                best = weight
                hint = shape
            }
        }
        return hint?.let { Aim(it) }
    }

    private fun release(ball: SnowBuild, hint: Boolean = true): Boolean {
        // A newly selected ball is still at its checked pickup site until the first following
        // frame. Releasing it immediately must not pull it onto the next ball.
        val player = Bukkit.getPlayer(ball.owner)
        if (ball.heading != null && player != null && player.world === world) {
            val at = try {
                sites.park(player, ball)
            } catch (failure: RuntimeException) {
                if (failure is CancellationException) throw failure
                warnMotion(failure)
                null
            }
            if (at == null) {
                if (hint) player.sendActionBar(snowHint("Негде оставить ком. Выйди на свободное место",
                    "No room to drop the ball. Move into the open", player))
                return false
            }
            if (at != ball.base) {
                ball.base = at
                show(ball)
            }
        }
        ball.phase = SnowPhase.RESTING
        ball.nudge = null
        ball.previous = null
        ball.heading = null
        ball.lead = .0
        ball.descent = .0
        ball.expires = clock + SNOW_BALL_LIFE
        invalidate(ball)
        return true
    }

    private fun attach(player: Player, ball: SnowBuild) {
        hide(ball.owner)
        invalidate(ball)
        ball.phase = SnowPhase.ROLLING
        ball.heading = null
        ball.lead = .0
        ball.descent = .0
        ball.previous = player.location.jobPoint()
        ball.expires = clock + SNOW_BALL_LIFE
        ball.nudge = null
        builds += ball
        show(ball)
        snowAttachedTitle(player)
        player.playSound(player.location, Sound.BLOCK_SNOW_BREAK, .65f, 1.2f)
    }

    private fun reconnect(player: Player, shape: SnowBuild) {
        if (shape.stack.sizes.size == 1 && !shape.withinTether(player.location.jobPoint())) return
        if (shape.placed && builds.count { it.owner == shape.owner && it.rolling } >= 3) {
            player.sendActionBar(snowHint("Сначала поставь один из трёх комьев", "Place one of your three snowballs first", player))
            return
        }
        if (shape.stack.sizes.size == 1) return attach(player, shape)
        val size = shape.stack.head
        val lower = SnowStack(shape.stack.sizes.dropLast(1))
        val top = SnowStack(listOf(size))
        val at = sites.beside(player, shape, lower, top)
        if (at == null) {
            player.sendActionBar(snowHint("Отойди на свободное место", "Step into an open space", player))
            return
        }
        shape.stack = lower
        shape.expires = clock + SNOW_EMPTY_LIFE
        invalidate(shape)
        show(shape)
        attach(player, newBall(shape.owner, at).apply { stack = top })
    }

    private fun nudge(player: Player, ball: SnowBuild) {
        val feet = player.location
        val x = ball.base.x - feet.x
        val z = ball.base.z - feet.z
        val distance = hypot(x, z)
        val direction = if (distance > .02) JobPoint(x / distance, .0, z / distance)
            else feet.apply { pitch = 0f }.direction.let { JobPoint(it.x, .0, it.z) }
        ball.nudge = SnowNudge(direction)
        player.playSound(ball.base.inWorld(world), Sound.BLOCK_SNOW_STEP, .7f, .9f)
    }

    private fun place(player: Player, ball: SnowBuild) {
        when (val target = sites.aim(player, ball)) {
            is SnowPlacement.Blocked -> {
                player.sendActionBar(snowHint(target.reason.ru, target.reason.en, player))
            }
            is SnowPlacement.Site -> {
                val shape = target.onto ?: ball
                shape.base = target.at
                shape.phase = SnowPhase.PLACED
                shape.stack = target.stack
                shape.yaw = target.yaw
                shape.expires = clock + SNOW_EMPTY_LIFE
                shape.previous = null
                shape.nudge = null
                shape.spin = .0
                if (shape !== ball) remove(ball)
                invalidate(shape)
                show(shape)
                val point = target.marker.inWorld(world)
                OriginSnowEffect.gather(point)
                world.playSound(point, Sound.BLOCK_SNOW_PLACE, .75f, 1.15f)
                player.sendActionBar(nextHint(player, shape))
            }
        }
    }

    /** The same pose and size can reuse the preview briefly. Commit always traces again. */
    private fun preview(player: Player, ball: SnowBuild) {
        val id = player.uniqueId
        val eye = player.eyeLocation
        if (guides[id]?.build !== ball) hide(id)
        val guide = guides.getOrPut(id) { SnowGuide(ball, OriginJobScene(moving, world, 1, id, displayRange = 1f)) }
        controls?.let {
            if (!it.current(player)) it.showBoxes(player, id, mapOf("place" to fairAimBox(eye)), player.snowReach())
        }
        if (ball.fall != null) {
            guide.scene.show(emptyList())
            guide.view = null
            return
        }
        if (guide.view == eye && guide.diameter == ball.diameter && clock < guide.repeatAt) return
        val site = sites.aim(player, ball)
        val marker = site.marker
        val frame = if (marker == null) emptyList()
            else snowPlacementGuide(marker, ball.diameter, site is SnowPlacement.Site, eye.jobPoint())
        guide.scene.show(frame)
        guide.view = eye
        guide.diameter = ball.diameter
        guide.repeatAt = clock + 10
    }

    fun click(player: Player, rightClick: Boolean, mainHand: Boolean = true): Boolean {
        val ball = attached(player.uniqueId)
        if (ball != null && rightClick) {
            place(player, ball)
            return true
        }
        if (mainHand && shovel(player, rightClick)) return true
        val aim = selected(player, hints = false) ?: return false
        val shape = aim.build
        if (aim.piece == null) {
            if (rightClick && shape.owner == player.uniqueId && shape.pieces.isEmpty()) reconnect(player, shape)
            else if (!rightClick && shape.rolling) nudge(player, shape)
            else return false
            return true
        }
        // A second-hand packet may move a ball but never spend an item from the main hand.
        if (!mainHand) return false
        val piece = aim.piece
        val item = player.inventory.itemInMainHand
        if (piece in shape.pieces || !shape.accepts(piece, material(player))) return false
        val creative = player.gameMode == GameMode.CREATIVE
        if (!creative && (item.amount <= 0 || !item.isSimilar(ItemStack(piece.material)))) {
            player.sendActionBar(snowHint("Возьми обычный предмет", "Use a plain item", player))
            return true
        }
        val finished = shape.complete
        shape.pieces.add(piece)
        shape.expires = clock + SNOW_FIGURE_LIFE
        show(shape)
        if (!creative) {
            player.inventory.setItemInMainHand(if (item.amount == 1) null else item.asQuantity(item.amount - 1))
        }
        invalidate(shape)
        val at = shape.socket(piece).inWorld(world)
        OriginSnowEffect.gather(at)
        if (!finished && shape.complete) {
            world.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .8f, 1.3f)
            player.sendActionBar(snowHint("Снеговик готов! Брось в него снежок", "Snowman complete! Throw a snowball at it", player))
        }
        return true
    }

    private fun invalidate(shape: SnowBuild) {
        guides.filterValues { it.build === shape }.keys.forEach(::hide)
    }

    private fun hide(id: UUID) {
        guides.remove(id)?.let {
            controls?.clear(id)
            it.readyLabel?.remove()
            it.scene.close()
        }
    }

    private fun remove(shape: SnowBuild) {
        builds.remove(shape)
        invalidate(shape)
        shape.scene.close()
    }

    private fun nextHint(player: Player, shape: SnowBuild) = when (shape.stack.sizes.size) {
        1 -> (if (shape.ready) snowHint("Принеси второй ком", "Bring the second ball", player)
            else snowRightHint("Взять и докатать", "Roll further", player))
            .append(snowHint(" · ", " · ", player)).append(snowShovelHint(player, wall = false))
        2 -> snowHint("Принеси третий ком", "Bring the third ball", player)
        else -> snowHint("Морковь для носа · Камни для глаз · Палки для рук",
            "Carrot nose · Stone eyes · Stick arms", player)
    }

    private fun markReady(guide: SnowGuide, player: Player) {
        val shape = guide.build
        if (shape.owner != player.uniqueId || shape.attached || shape.fall != null) {
            guide.readyLabel?.remove()
            guide.readyLabel = null
            guide.labelAt = null
            return
        }
        val point = shape.base.offset(dy = shape.stack.height + .16)
        if (guide.labelAt == point) return
        val location = point.inWorld(world)
        val label = guide.readyLabel
        if (label != null) label.teleport(location)
        else {
            val prompt = displays.spawnText(location, snowRightHint("Взять ком", "Pick up the ball", player))
            guide.readyLabel = prompt
            prompt.isVisibleByDefault = false
            prompt.billboard = Display.Billboard.CENTER
            prompt.brightness = ORIGIN_TEXT_LIGHT
            prompt.backgroundColor = Color.fromARGB(148, 14, 42, 63)
            prompt.teleportDuration = 3
            prompt.showTo(player.uniqueId)
        }
        guide.labelAt = point
    }

    private fun update(player: Player, aim: Aim) {
        val id = player.uniqueId
        val shape = aim.build
        if (guides[id]?.build !== shape) hide(id)
        val guide = guides.getOrPut(id) { SnowGuide(shape, OriginJobScene(displays, world, 1, id, displayRange = 1f)) }
        val reach = shape.workReach(player)
        val hint: Component?
        if (shape.rolling || shape.canAddBall) {
            if (aim.pickup) controls?.showBoxes(player, id, mapOf("take" to shape.ballBox()), player.snowReach())
            markReady(guide, player)
            hint = when {
                shape.stack.sizes.size == 1 && player.inventory.itemInMainHand.type.isSnowShovel() ->
                    snowShovelHint(player, wall = false)
                shape.canAddBall && shape.ready -> nextHint(player, shape)
                else -> null
            }
        } else {
            val held = material(player)
            val from = player.eyeLocation.jobPoint()
            val missing = SnowPiece.entries.filter { it !in shape.pieces }
            val matching = missing.filter { shape.accepts(it, held) }
            val show = matching.ifEmpty { missing.filter { it.material != Material.RED_WOOL } }
                .filterTo(mutableSetOf()) { piece ->
                    shape.visible(piece, from) && sites.clearRay(player, shape, from, shape.socket(piece))
                }
            guide.scene.show(OriginSnowFigure.markers(shape.base, shape.stack, shape.yaw, show))
            val focus = aim.piece?.takeIf { it in show }
            guide.scene.focus(focus?.ordinal)
            val controlsFor = show.filter { shape.accepts(it, held) }
                .associateTo(mutableMapOf()) { it.name to shape.socketBox(it, held == null) }
            if (aim.pickup) controlsFor["take"] = shape.ballBox()
            controls?.showBoxes(player, id, controlsFor, reach)
            (focus ?: show.firstOrNull())?.let { guide.glint.guide(player, shape.socket(it).inWorld(world)) }
            hint = when {
                matching.isNotEmpty() && show.isEmpty() && !shape.faces(from) ->
                    snowHint("Обойди снеговика к лицу", "Walk around to the front", player)
                held == null && show.isNotEmpty() -> when (focus) {
                    SnowPiece.HAT -> snowHint("Надеть шапку", "Add a hat", player, true)
                    SnowPiece.SCARF -> snowHint("Повязать шарф", "Add a scarf", player, true)
                    else -> snowHint("Поставить деталь по метке", "Click a marker to add a detail", player, true)
                }
                matching.isNotEmpty() && show.isNotEmpty() -> when (held) {
                    Material.CARROT -> snowHint("Вставить морковку", "Add the carrot nose", player, true)
                    Material.STONE -> snowHint("Вставить глаз", "Add a stone eye", player, true)
                    Material.STICK -> snowHint("Прикрепить руку", "Attach a stick arm", player, true)
                    else -> when {
                        SnowPiece.HAT !in missing -> snowHint("Повязать шарф", "Add a scarf", player, true)
                        SnowPiece.SCARF !in missing -> snowHint("Надеть шапку", "Add a hat", player, true)
                        else -> snowHint("Шапка на голову, шарф на шею", "Hat on top, scarf around the neck", player, true)
                    }
                }
                !shape.complete -> nextHint(player, shape)
                missing.size == 2 -> snowHint("Красная шерсть для шапки и шарфа", "Red wool for a hat and scarf", player)
                SnowPiece.HAT in missing -> snowHint("Красная шерсть для шапки", "Red wool for a hat", player)
                SnowPiece.SCARF in missing -> snowHint("Красная шерсть для шарфа", "Red wool for a scarf", player)
                else -> null
            }
        }
        if (hint != null && (hint != guide.prompt || clock >= guide.repeatAt)) {
            player.sendActionBar(hint)
            guide.prompt = hint
            guide.repeatAt = clock + 35
        }
    }

    // Keep an accepted placement and its materials together even if a packet display failed halfway.
    private fun show(shape: SnowBuild) {
        try {
            shape.draw()
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            shape.repairScene = true
            warnMotion(failure)
        }
    }

    private fun warnMotion(failure: RuntimeException) {
        if (clock >= warnAfter) {
            warnAfter = clock + 1_200
            warn("Origin will retry a snowball update: {}", failure.javaClass.simpleName)
        }
    }

    fun tick(input: OriginJobControls?, available: (Player) -> Boolean) {
        controls = input
        clock++
        forts.tick(clock)
        if (builds.isEmpty()) return
        for (shape in builds.toList()) {
            if (clock >= shape.expires) {
                remove(shape)
                continue
            }
            if (shape.placed) {
                if (shape.repairScene) show(shape)
                continue
            }
            val player = Bukkit.getPlayer(shape.owner)
            val playing = player != null && available(player)
            if (!playing && shape.attached && (shape.previous != null || clock % 20L == 0L))
                release(shape, hint = false)
            if (player != null && (playing || shape.fall != null && player.world === world)) {
                try {
                    move(shape, player)
                } catch (failure: RuntimeException) {
                    if (failure is CancellationException) throw failure
                    shape.cancelFall()
                    shape.nudge = null
                    shape.previous = null
                    shape.repairScene = true
                    warnMotion(failure)
                }
                if (shape.attached && clock % 2 == 0L) {
                    try {
                        preview(player, shape)
                    } catch (failure: RuntimeException) {
                        if (failure is CancellationException) throw failure
                        hide(shape.owner)
                        warnMotion(failure)
                    }
                }
            } else shape.previous = null
        }
        if (clock % 3 != 0L) return
        val active = mutableSetOf<UUID>()
        for (player in world.players) {
            if (!available(player)) continue
            if (attached(player.uniqueId) != null) {
                active += player.uniqueId
                continue
            }
            try {
                val aim = selected(player, hints = true) ?: continue
                update(player, aim)
                active += player.uniqueId
            } catch (failure: RuntimeException) {
                if (failure is CancellationException) throw failure
                hide(player.uniqueId)
                if (clock >= warnAfter) {
                    warnAfter = clock + 1_200
                    warn("Origin skipped a snowman prompt: {}", failure.javaClass.simpleName)
                }
            }
        }
        (guides.keys - active).forEach(::hide)
    }

    fun letGo(id: UUID): Boolean {
        val ball = attached(id) ?: return false
        release(ball)
        return true
    }

    fun holding(id: UUID) {
        letGo(id)
        hide(id)
    }

    fun leave(id: UUID) {
        hide(id)
        forts.leave(id)
        builds.filter { it.owner == id && it.rolling }.forEach(::remove)
    }

    override fun close() {
        guides.keys.toList().forEach(::hide)
        forts.close()
        builds.forEach { it.scene.close() }
        builds.clear()
        controls = null
    }
}
