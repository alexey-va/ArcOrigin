package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Snow
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialSpace
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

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

private class SnowGuide(val build: SnowBuild, val scene: OriginJobScene) {
    val glint = OriginJobGlint()
    var prompt: Component? = null
    var repeatAt = 0L
    var readyLabel: PacketTextDisplay? = null
    var labelAt: JobPoint? = null
}

/** Public shapes and private work points share one world, but no inventory or native world blocks. */
internal class OriginSnowSculptures(
    private val world: World, private val displays: PaperPacketDisplays,
    private val moving: PaperPacketDisplays = displays,
) : AutoCloseable {
    private val ground = OriginSnowGround(world)
    private val space = PaperSpatialSpace()
    private val builds = linkedSetOf<SnowBuild>()
    val active get() = builds.isNotEmpty()
    fun rolling(id: UUID) = builds.lastOrNull { it.rolling && it.owner == id }
    fun carried(id: UUID) = builds.firstOrNull { it.carried && it.owner == id }
    private val guides = mutableMapOf<UUID, SnowGuide>()
    private var clock = 0L
    private var warnAfter = 0L
    private var controls: OriginJobControls? = null

    private val SnowStack.radius get() = if (sizes.size == 1) widest / 2 else
        maxOf(widest / 2, armReach, if (sizes.size == 3) head * .97 else .0) + forward.last()

    // Keep room for future decorations while allowing a loose ball to reach its own bare base.
    private fun separate(at: JobPoint, stack: SnowStack, except: SnowBuild? = null, joining: SnowBuild? = null): Boolean {
        val reach = stack.radius
        fun overlaps(base: JobPoint, other: SnowStack) = at.y < base.y + other.heightWithHat &&
            base.y < at.y + stack.heightWithHat && hypot(at.x - base.x, at.z - base.z) < reach + other.radius + .05
        return builds.none { other ->
            // Keep the take-off spot free until the landing is confirmed.
            !other.carried && other !== except && other !== joining && (overlaps(other.base, other.stack) ||
                other.takeoff?.let { overlaps(it.base, it.stack) } == true)
        }
    }

    // At capacity each builder with an unfinished stack can still bring it one ball at a time.
    private fun full(owner: UUID) = builds.count { it.owner == owner && it.placed } >= 3 ||
        builds.count { it.placed } >= 24

    fun begin(player: Player, at: JobPoint): Boolean {
        val id = player.uniqueId
        if (carried(id) != null) return false
        val loose = builds.count { it.owner == id && it.rolling }
        if (loose >= 3) {
            player.sendActionBar(snowHint("Сначала поставь один из трёх комьев", "Place one of your three snowballs first", player))
            return false
        }
        val adding = builds.any { it.owner == id && it.canAddBall }
        if (!adding && builds.count { it.owner == id && it.placed } >= 3) {
            player.sendActionBar(snowHint("У тебя уже три снеговика", "You already have three snowmen", player))
            return false
        }
        if (builds.size >= 24 && (!adding || loose > 0)) {
            player.sendActionBar(snowHint("На площади уже много снеговиков", "The square is full of snowmen", player))
            return false
        }
        if (!ground.fits(player, at, SNOW_START, SNOW_START) ||
            !separate(at, SnowStack(listOf(SNOW_START)))) {
            player.sendActionBar(snowHint("Выбери свободный сугроб", "Choose a clear patch of snow", player))
            return false
        }
        // Moving parts share the flight budget. Parked bases join the square's static displays.
        fun planted() = OriginJobScene(displays, world, 1, displayRange = 1f)
        val ball = SnowBuild(id, at, OriginJobScene(moving, world, 2, displayRange = 1f), clock,
            placedScene = if (moving === displays) null else ::planted)
        ball.previous = player.location.jobPoint()
        builds += ball
        show(ball)
        return true
    }

    private fun advance(ball: SnowBuild, player: Player, push: JobPoint?, fall: SnowFall?, grow: Boolean = true): Boolean {
        val length = if (push == null || !grow) .0 else hypot(push.x, push.z)
        val size = minOf(SNOW_ROLLED, ball.diameter + .06 * length)
        val step = ground.step(player, ball.base, push, size, fall) ?: return false
        val next = if (!grow || step.travel == .0 || ball.diameter == SNOW_ROLLED) ball.stack
            else SnowStack(listOf(minOf(SNOW_ROLLED, ball.diameter + .06 * step.travel)))
        if (!separate(step.base, next, ball)) return false
        ball.advance(step, next)
        return true
    }

    private fun push(ball: SnowBuild, player: Player, motion: JobPoint): Boolean {
        // A snug passage may have room for the ball but not another layer of snow.
        fun along(direction: JobPoint) = advance(ball, player, direction, null) ||
            (ball.diameter < SNOW_ROLLED && advance(ball, player, direction, null, grow = false))
        if (along(motion)) return true
        if (abs(motion.x) < .01 || abs(motion.z) < .01) return false
        // Keep only the unblocked component of a glancing push, never its full length.
        val x = motion.copy(z = .0)
        val z = motion.copy(x = .0)
        return if (abs(motion.x) >= abs(motion.z)) along(x) || along(z) else along(z) || along(x)
    }

    private fun move(ball: SnowBuild, player: Player) {
        if (ball.repairScene) ball.draw()
        val feet = player.location.jobPoint()
        val before = ball.previous
        ball.previous = feet
        val fall = ball.fall
        val motion = if (fall != null) null else ball.nudge?.next()
            ?: snowPush(ball.base, ball.diameter, before ?: return, feet) ?: return
        val wasReady = ball.ready
        ball.expires = clock + SNOW_BALL_LIFE
        // A blocked sideways drift can still have clear ground directly below it.
        val moved = if (fall == null) push(ball, player, checkNotNull(motion))
        else advance(ball, player, null, fall) ||
            ((fall.velocity.x != .0 || fall.velocity.z != .0) &&
                advance(ball, player, null, SnowFall(JobPoint(.0, fall.velocity.y, .0))))
        if (!moved || ball.fall != null) ball.nudge = null
        if (!moved) {
            if (fall != null) {
                ball.cancelFall()
                ball.draw()
            }
            ball.blockedUntil = clock + 30
            return
        }
        val landed = fall != null && ball.fall == null
        ball.draw()
        if (!wasReady && ball.ready) player.playSound(ball.base.inWorld(world), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .5f, 1.35f)
        if (landed) world.playSound(ball.base.inWorld(world), Sound.BLOCK_SNOW_FALL, .65f, .8f)
        if (landed || clock % 5 == 0L && ball.fall == null) OriginSnowEffect.gather(ball.base.inWorld(world))
    }

    /** Test each actual tier. A large head can overhang the smaller ball supporting it. */
    private fun room(player: Player, shape: SnowBuild, stack: SnowStack, yaw: Double,
        loose: SnowBuild? = null, base: JobPoint = shape.base): Boolean {
        val bottom = stack.sizes.first()
        if (!separate(base, stack, shape, loose) || !ground.fits(player, base, bottom, bottom)) return false
        for (i in 1..stack.sizes.lastIndex) {
            val size = stack.sizes[i]
            val foot = stack.centerAt(base, yaw, i).offset(dy = -size / 2)
            if (!ground.clear(player, foot, size, size)) return false
        }
        // A turned shell can overhang the nominal diameter. Reserve the branches,
        // face and clothes too, before anyone contributes an item.
        return OriginSnowFigure.body(base, stack, yaw, SnowPiece.entries.toSet()).all { part ->
            space.clearBounds(world, part.snowBounds(), player)
        }
    }

    fun contact(from: JobPoint, ray: Vector, reach: Double): SnowContact? {
        var nearest: SnowContact? = null
        for (shape in builds) {
            if (!shape.placed || !shape.inRange(from, reach)) continue
            val d = snowFigureDistance(shape.scene.parts, from.vector(), ray, nearest?.distance ?: reach) ?: continue
            nearest = SnowContact(d, SnowTarget(shape) { null })
        }
        return nearest
    }

    fun grow(player: Player, shape: SnowBuild) {
        if (shape !in builds || !shape.complete) return
        val old = shape.stack
        val next = minOf(SNOW_MAXIMUM, old.widest + .045)
        if (next == old.widest) return
        val larger = SnowStack(old.sizes.map { if (it == old.widest) next else minOf(next, it * (next / old.widest)) })
        if (!room(player, shape, larger, shape.yaw)) return
        shape.stack = larger
        shape.expires = clock + SNOW_FIGURE_LIFE
        show(shape)
        invalidate(shape)
        player.playSound(shape.base.inWorld(world), Sound.BLOCK_SNOW_PLACE, .8f, .8f)
    }

    private fun clearRay(player: Player, shape: SnowBuild, from: JobPoint, to: JobPoint): Boolean {
        val delta = to - from
        val length = sqrt(delta.dot(delta))
        if (!space.known(world, BoundingBox.of(from.vector(), to.vector()).expand(.001), player)) return false
        if (length < .001) return true
        val ray = delta.vector().multiply(1.0 / length)
        if (world.rayTraceBlocks(from.inWorld(world), ray, length, FluidCollisionMode.NEVER, true) != null) return false
        return builds.none { other ->
            !other.carried && other !== shape && other.inRange(from, length) &&
                snowFigureDistance(other.scene.parts, from.vector(), ray, length) != null
        }
    }

    private fun material(player: Player): Material? = player.inventory.itemInMainHand.type.takeUnless {
        it.isAir && player.gameMode == GameMode.CREATIVE
    }

    // A snowman can be over twenty blocks tall. Test the whole silhouette, including its outstretched arms.
    private fun SnowBuild.inRange(from: JobPoint, reach: Double): Boolean =
        center.near(from, reach + hypot(stack.heightWithHat - stack.height / 2, stack.radius) + .25)

    private fun SnowBuild.workReach(player: Player): Double {
        val normal = player.snowReach()
        if (!placed || stack.height <= 3.0) return normal
        // Allow working from a viewpoint on the ground, without extending block interaction distance.
        return maxOf(normal, hypot(stack.heightWithHat, stack.height * 1.65))
    }

    private data class Aim(val build: SnowBuild, val piece: SnowPiece? = null)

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
            if (shape.carried || shape.fall != null || shape.rolling && !own) continue
            val reach = shape.workReach(player)
            if (!shape.inRange(from, reach)) continue
            if (shape.rolling) {
                val distance = snowFigureDistance(shape.scene.parts, eye.toVector(), ray, reach)
                if (distance != null && clearRay(player, shape, from,
                        from.offset(ray.x * distance, ray.y * distance, ray.z * distance))) return Aim(shape)
            } else if (shape.canDress) {
                val piece = shape.aimed(from, ray, held, reach)
                if (piece != null && clearRay(player, shape, from, shape.socket(piece))) return Aim(shape, piece)
            }
            if (!hints || !shape.canDress && !shape.canAddBall && !shape.rolling) continue
            if (!own && (!shape.canDress || SnowPiece.entries.none { shape.accepts(it, held) && it !in shape.pieces })) continue
            val offset = shape.center - from
            val distance = offset.dot(offset)
            val forward = ray.dot(offset.vector())
            if (forward < .0 || (forward * forward < distance * .28 && !shape.rolling && distance > 4.0)) continue
            val weight = distance - forward * forward + distance * .05
            if (weight < best && clearRay(player, shape, from, shape.center)) {
                best = weight
                hint = shape
            }
        }
        return hint?.let { Aim(it) }
    }

    private fun take(player: Player, ball: SnowBuild) {
        try {
            ball.scene.carryOnHead(player, ball.base.offset(dy = -.18))
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            ball.repairScene = true
            warnMotion(failure)
            return
        }
        ball.phase = SnowPhase.CARRIED
        ball.nudge = null
        ball.previous = null
        invalidate(ball)
        projectCarry(player)
        player.playSound(player.location, Sound.BLOCK_SNOW_BREAK, .65f, 1.2f)
        player.sendActionBar(snowRightHint("На землю или на основание", "Place on the ground or a base", player))
    }

    private fun projectCarry(player: Player) {
        val input = controls ?: return
        try {
            if (!input.current(player)) input.showBoxes(player, player.uniqueId,
                mapOf("place" to fairAimBox(player.eyeLocation)), player.snowReach())
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            warnMotion(failure)
        }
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

    /** Recast at the second press. Clicking between two bases must never select the nearest one. */
    private fun place(player: Player, ball: SnowBuild, resume: Boolean = false) {
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction
        var onto: SnowBuild? = null
        var limit = Double.POSITIVE_INFINITY
        for (shape in builds) {
            if (shape.carried) continue
            val reach = minOf(limit, shape.workReach(player))
            if (!shape.inRange(from, reach)) continue
            val d = snowFigureDistance(shape.scene.parts, eye.toVector(), ray, reach, padding = .025) ?: continue
            if (!clearRay(player, shape, from, from.offset(ray.x * d, ray.y * d, ray.z * d))) continue
            limit = d
            onto = shape
        }
        val at: JobPoint
        if (onto != null) {
            if (resume) {
                player.sendActionBar(snowHint("Выбери свободное место на земле", "Aim at open ground", player))
                return
            }
            if (onto.owner != player.uniqueId || !onto.canAddBall) {
                val hint = if (onto.owner == player.uniqueId && onto.rolling)
                    snowHint("Сначала поставь нижний ком на землю", "Place the bottom ball on the ground first", player)
                else snowHint("Выбери своё основание из одного или двух комьев", "Aim at your own one- or two-ball base", player)
                player.sendActionBar(hint)
                return
            }
            at = onto.base
        } else {
            if (!resume && full(player.uniqueId)) {
                player.sendActionBar(snowHint("На свой ком · Shift + ЛКМ по земле — катить дальше",
                    "Stack it or sneak + LMB on the ground to keep rolling", player))
                return
            }
            val spot = groundTarget(player, ball.diameter)
            if (spot == null) {
                player.sendActionBar(snowHint("Выбери свободное место на земле", "Aim at open ground", player))
                return
            }
            at = spot
        }
        val shape = onto ?: ball
        // A tiny second ball on a huge base already sits off centre. Keep its exact location.
        val yaw = if (onto != null && onto.stack.forward.last() > .0) onto.yaw
            else atan2(from.x - at.x, from.z - at.z)
        val stack = if (onto == null) ball.stack else SnowStack(onto.stack.sizes + ball.diameter)
        if (!room(player, shape, stack, yaw, ball, at)) {
            player.sendActionBar(snowHint("Мало места · Shift + ЛКМ по земле — катить дальше",
                "Not enough room · Sneak + LMB on the ground to keep rolling", player))
            return
        }
        shape.base = at
        shape.phase = if (resume) SnowPhase.ROLLING else SnowPhase.PLACED
        shape.stack = stack
        shape.yaw = yaw
        shape.expires = clock + if (resume) SNOW_BALL_LIFE else SNOW_EMPTY_LIFE
        if (resume) {
            shape.spin = .0
            shape.previous = player.location.jobPoint()
        }
        if (onto != null) remove(ball)
        controls?.clear(player.uniqueId)
        invalidate(shape)
        show(shape)
        val point = stack.centerAt(at, yaw, stack.sizes.lastIndex).inWorld(world)
        OriginSnowEffect.gather(point)
        world.playSound(point, Sound.BLOCK_SNOW_PLACE, .75f, 1.15f)
        if (!resume) player.sendActionBar(nextHint(player, shape))
    }

    private fun groundTarget(player: Player, diameter: Double): JobPoint? {
        val eye = player.eyeLocation
        val direction = eye.direction
        val reach = maxOf(player.snowReach(), diameter / 2 + 3.0)
        val end = eye.toVector().add(direction.clone().multiply(reach))
        if (!space.known(world, BoundingBox.of(eye.toVector(), end).expand(.001), player)) return null
        val hit = world.rayTraceBlocks(eye, direction, reach, FluidCollisionMode.NEVER, false) ?: return null
        if (hit.hitBlockFace != BlockFace.UP) return null
        val block = hit.hitBlock ?: return null
        val pos = hit.hitPosition
        val snow = block.blockData as? Snow
        val top = if (snow == null) pos.y else block.y + snow.layers / 8.0
        return ground.placement(player, JobPoint(pos.x, top, pos.z), diameter)
    }

    fun click(player: Player, rightClick: Boolean, mainHand: Boolean = true): Boolean {
        val carried = carried(player.uniqueId)
        if (carried != null) {
            if (rightClick) place(player, carried)
            else if (player.isSneaking) place(player, carried, resume = true)
            return true
        }
        val aim = selected(player, hints = false) ?: return false
        val shape = aim.build
        if (shape.rolling) {
            if (shape.ready && rightClick) take(player, shape) else nudge(player, shape)
            return true
        }
        // A second-hand packet may move a ball but never spend an item from the main hand.
        if (!mainHand) return false
        val piece = aim.piece ?: return false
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
        1 -> snowHint("Принеси второй ком", "Bring the second ball", player)
        2 -> snowHint("Принеси третий ком", "Bring the third ball", player)
        else -> snowHint("Морковь для носа · Камни для глаз · Палки для рук",
            "Carrot nose · Stone eyes · Stick arms", player)
    }

    private fun markReady(guide: SnowGuide, player: Player) {
        val shape = guide.build
        if (!shape.ready) {
            guide.readyLabel?.remove()
            guide.readyLabel = null
            guide.labelAt = null
            return
        }
        // The bottom of the rotating stepped shell stays on the ground, its top moves slightly.
        val point = shape.base.offset(dy = 2 * (shape.scene.parts.first().at.y - shape.base.y) + .16)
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
        if (shape.rolling) {
            controls?.showBoxes(player, id, mapOf("roll" to shape.ballBox()), reach)
            markReady(guide, player)
            hint = if (clock < shape.blockedUntil)
                snowHint("Толкни ком с другой стороны", "Push the snowball from another side", player) else null
        } else if (shape.canAddBall) {
            hint = nextHint(player, shape)
            guide.glint.guide(player, shape.base.offset(dy = shape.stack.height).inWorld(world))
        } else {
            val held = material(player)
            val from = player.eyeLocation.jobPoint()
            val missing = SnowPiece.entries.filter { it !in shape.pieces }
            val matching = missing.filter { shape.accepts(it, held) }
            val show = matching.ifEmpty { missing.filter { it.material != Material.RED_WOOL } }
                .filterTo(mutableSetOf()) { piece ->
                    shape.visible(piece, from) && clearRay(player, shape, from, shape.socket(piece))
                }
            guide.scene.show(OriginSnowFigure.markers(shape.base, shape.stack, shape.yaw, show))
            val focus = aim.piece?.takeIf { it in show }
            guide.scene.focus(focus?.ordinal)
            val controlsFor = show.filter { shape.accepts(it, held) }.associate { it.name to shape.socketBox(it, held == null) }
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
        if (builds.isEmpty()) return
        for (shape in builds.toList()) {
            // Losing the carrier can remove its other loose balls mid-tick, including airborne ones.
            if (shape !in builds) continue
            if (shape.carried) {
                val player = Bukkit.getPlayer(shape.owner)
                if (player == null || !available(player)) leave(shape.owner)
                else if (clock % 2 == 0L) projectCarry(player)
                continue
            }
            if (clock >= shape.expires) {
                remove(shape)
                continue
            }
            if (shape.placed) {
                if (shape.repairScene) show(shape)
                continue
            }
            val player = Bukkit.getPlayer(shape.owner)
            if (player != null && (available(player) || shape.fall != null && player.world === world)) {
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
            } else shape.previous = null
        }
        if (clock % 3 != 0L) return
        val active = mutableSetOf<UUID>()
        for (player in world.players) {
            if (!available(player) || carried(player.uniqueId) != null) continue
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

    fun holding(id: UUID) = hide(id)

    fun leave(id: UUID) {
        hide(id)
        builds.filter { it.owner == id && it.rolling }.forEach(::remove)
        carried(id)?.let {
            controls?.clear(id)
            remove(it)
        }
    }

    override fun close() {
        guides.keys.toList().forEach(::hide)
        builds.forEach { it.scene.close() }
        builds.clear()
        controls = null
    }
}
