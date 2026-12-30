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

private class SnowGuide(val build: SnowBuild, val scene: OriginJobScene) {
    val glint = OriginJobGlint()
    var prompt: Component? = null
    var repeatAt = 0L
    var readyLabel: PacketTextDisplay? = null
    var labelAt: JobPoint? = null
    var labelTier = 0
}

/** Public shapes and private work points share one world, but no inventory or native world blocks. */
internal class OriginSnowSculptures(
    private val world: World, private val displays: PaperPacketDisplays,
) : AutoCloseable {
    private val ground = OriginSnowGround(world)
    private val space = PaperSpatialSpace()
    private val builds = mutableListOf<SnowBuild>()
    val active get() = builds.isNotEmpty()
    fun rolling(id: UUID) = builds.firstOrNull { it.rolling && it.owner == id }
    private val guides = mutableMapOf<UUID, SnowGuide>()
    private var clock = 0L
    private var warnAfter = 0L
    private var controls: OriginJobControls? = null

    private val SnowStack.radius get() = if (sizes.size == 1) widest / 2 else maxOf(widest / 2, armReach, head * .97)

    // Keep room for future decorations while allowing a loose ball to reach its own bare base.
    private fun separate(at: JobPoint, stack: SnowStack, except: SnowBuild? = null, joining: SnowBuild? = null): Boolean {
        val reach = stack.radius
        fun overlaps(base: JobPoint, other: SnowStack) = at.y < base.y + other.heightWithHat &&
            base.y < at.y + stack.heightWithHat && hypot(at.x - base.x, at.z - base.z) < reach + other.radius + .05
        return builds.none { other ->
            // Keep the take-off spot free until the landing is confirmed.
            other !== except && other !== joining && (overlaps(other.base, other.stack) ||
                other.takeoff?.let { overlaps(it.base, it.stack) } == true)
        }
    }

    // At capacity each unfinished project can still have a ball on its way to the stack.
    // One loose ball per owner bounds this extra work even when all 24 bases are occupied.
    private fun full(owner: UUID) = builds.count { it.owner == owner && !it.rolling } >= 3 ||
        builds.count { !it.rolling } >= 24

    private fun continueNearby(ball: SnowBuild) = builds.any {
        it.owner == ball.owner && it.canAddBall && it.base.near(ball.base, 12.0)
    }

    fun begin(player: Player, at: JobPoint): Boolean {
        val id = player.uniqueId
        val previous = rolling(id)
        if (previous != null && previous.base.near(at, 6.0)) {
            player.sendActionBar(snowHint("Подойди к своему кому и толкай его", "Walk into your snowball to push it", player))
            return false
        }
        if (builds.none { it.owner == id && it.canAddBall }) {
            if (builds.count { it.owner == id && !it.rolling } >= 3) {
                player.sendActionBar(snowHint("У тебя уже три снеговика", "You already have three snowmen", player))
                return false
            }
            if (previous == null && builds.size >= 24) {
                player.sendActionBar(snowHint("На площади уже много снеговиков", "The square is full of snowmen", player))
                return false
            }
        }
        if (!ground.fits(player, at, SNOW_START, SNOW_START) ||
            !separate(at, SnowStack(listOf(SNOW_START)), previous)) {
            player.sendActionBar(snowHint("Выбери свободный сугроб", "Choose a clear patch of snow", player))
            return false
        }
        if (previous != null) remove(previous)
        val ball = SnowBuild(id, at, OriginJobScene(displays, world, 1), clock)
        ball.previous = player.location.jobPoint()
        builds += ball
        ball.draw()
        player.sendActionBar(snowHint("Толкай ком перед собой", "Walk into the snowball to roll it", player))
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
        val motion = if (fall == null) snowPush(ball.base, ball.diameter, before ?: return, feet) ?: return else null
        val wasReady = ball.ready
        ball.expires = clock + SNOW_BALL_LIFE
        // A blocked sideways drift can still have clear ground directly below it.
        val moved = if (fall == null) push(ball, player, checkNotNull(motion))
        else advance(ball, player, null, fall) ||
            ((fall.velocity.x != .0 || fall.velocity.z != .0) &&
                advance(ball, player, null, SnowFall(JobPoint(.0, fall.velocity.y, .0))))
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
    private fun room(player: Player, shape: SnowBuild, stack: SnowStack, yaw: Double, loose: SnowBuild? = null): Boolean {
        val base = shape.base
        val bottom = stack.sizes.first()
        if (!separate(base, stack, shape, loose) || !ground.fits(player, base, bottom, bottom)) return false
        for (i in 1..stack.sizes.lastIndex) {
            val size = stack.sizes[i]
            val foot = base.offset(dy = stack.centers[i] - size / 2)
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
            if (shape.rolling || !shape.center.near(from, reach + 4.0)) continue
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
        shape.draw()
        invalidate(shape)
        player.playSound(shape.base.inWorld(world), Sound.BLOCK_SNOW_PLACE, .8f, .8f)
    }

    private fun clearRay(player: Player, shape: SnowBuild, from: JobPoint, to: JobPoint, ignore: SnowBuild? = null): Boolean {
        val delta = to - from
        val length = sqrt(delta.dot(delta))
        if (!space.known(world, BoundingBox.of(from.vector(), to.vector()).expand(.001), player)) return false
        if (length < .001) return true
        val ray = delta.vector().multiply(1.0 / length)
        if (world.rayTraceBlocks(from.inWorld(world), ray, length, FluidCollisionMode.NEVER, true) != null) return false
        return builds.none { other ->
            other !== shape && other !== ignore && other.center.near(from, length + 4.0) &&
                snowFigureDistance(other.scene.parts, from.vector(), ray, length) != null
        }
    }

    private fun site(ball: SnowBuild): SnowBuild? = builds.asSequence().filter { ball.canJoin(it) }
        .minByOrNull { (ball.base - it.base).let { gap -> gap.dot(gap) } }

    private fun material(player: Player): Material? = player.inventory.itemInMainHand.type.takeUnless {
        it.isAir && player.gameMode == GameMode.CREATIVE
    }

    private data class Aim(val build: SnowBuild, val piece: SnowPiece? = null, val onto: SnowBuild? = null)

    /** An exact hit always wins. The centre of a sculpture is only a way to discover nearby hints. */
    private fun selected(player: Player, hints: Boolean): Aim? {
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction
        val id = player.uniqueId
        val reach = player.snowReach()
        val held = material(player)
        val loose = rolling(id)?.takeIf { it.fall == null }
        var best = Double.POSITIVE_INFINITY
        var hint: SnowBuild? = null
        for (shape in builds) {
            val own = id == shape.owner
            if (shape.fall != null || shape.rolling && !own || !shape.center.near(from, reach + 3.5)) continue
            val joining = loose?.canJoin(shape) == true
            if (shape.canDress && !(joining && held == null)) {
                val piece = shape.aimed(from, ray, held, reach)
                if (piece != null && clearRay(player, shape, from, shape.socket(piece))) return Aim(shape, piece)
            }
            if (loose != null && (shape === loose || joining)) {
                val distance = snowFigureDistance(shape.scene.parts, eye.toVector(), ray, reach)
                if (distance != null && clearRay(player, shape, from, from.offset(ray.x * distance, ray.y * distance, ray.z * distance))) {
                    return Aim(loose, onto = if (shape === loose) site(loose) else shape)
                }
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
        val shape = hint ?: return null
        if (loose != null && loose.canJoin(shape)) return Aim(loose, onto = shape)
        return Aim(shape, onto = if (shape.rolling) site(shape) else null)
    }

    private fun place(player: Player, ball: SnowBuild, onto: SnowBuild?) {
        if (onto == null && !ball.ready) {
            player.sendActionBar(rollingHint(player, ball))
            return
        }
        if (onto == null && (full(player.uniqueId) || continueNearby(ball))) {
            player.sendActionBar(snowHint("Подкати ком к своему снеговику", "Roll this ball up to your snowman", player))
            return
        }
        val shape = onto ?: ball
        val from = player.eyeLocation.jobPoint()
        val yaw = atan2(from.x - shape.base.x, from.z - shape.base.z)
        val stack = if (onto == null) ball.stack else SnowStack(onto.stack.sizes + ball.diameter)
        if (onto != null && (!clearRay(player, shape, ball.center, shape.center, ball) ||
                !clearRay(player, shape, from, shape.center, ball))) {
            player.sendActionBar(snowHint("Между комьями преграда", "Something blocks the way", player))
            return
        }
        if (!room(player, shape, stack, yaw, ball)) {
            val hint = if (onto == null) snowHint("Подкати ком на свободное место", "Roll the snowball into an open space", player)
                else snowHint("Мало места для этого кома", "Not enough space for this ball", player)
            player.sendActionBar(hint)
            return
        }
        if (onto != null) remove(ball)
        shape.rolling = false
        shape.stack = stack
        shape.yaw = yaw
        shape.previous = null
        shape.expires = clock + SNOW_EMPTY_LIFE
        shape.draw()
        invalidate(shape)
        val at = shape.base.offset(dy = stack.centers.last()).inWorld(world)
        OriginSnowEffect.gather(at)
        world.playSound(at, Sound.BLOCK_SNOW_PLACE, .75f, 1.15f)
        player.sendActionBar(nextHint(player, shape))
    }

    fun click(player: Player): Boolean {
        val aim = selected(player, hints = false) ?: return false
        val shape = aim.build
        if (shape.rolling) {
            place(player, shape, aim.onto)
            return true
        }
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
        shape.draw()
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

    private fun nextHint(player: Player, shape: SnowBuild) = when {
        shape.stack.sizes.size == 1 ->
            snowHint("Скатай второй ком и подкати сюда", "Roll a second ball up to this one", player)
        material(player) == null && shape.canAddBall ->
            snowHint("Добавь третий ком или нажми на метку", "Add a third ball or click a marker", player)
        shape.canAddBall ->
            snowHint("Добавь третий ком или возьми морковь, камень, палки", "Add a third ball or bring a carrot, stone and sticks", player)
        else -> snowHint("Морковь для носа · Камни для глаз · Палки для рук",
            "Carrot nose · Stone eyes · Stick arms", player)
    }

    private fun rollingHint(player: Player, ball: SnowBuild): Component {
        return if (continueNearby(ball) || full(ball.owner)) snowHint("Подкати ком к основанию", "Roll the ball to the base", player)
            else snowHint("Толкай ком перед собой", "Walk into the snowball to roll it", player)
    }

    private fun markReady(guide: SnowGuide, player: Player, tier: Int) {
        if (tier == 0) {
            guide.readyLabel?.remove()
            guide.readyLabel = null
            guide.labelAt = null
            guide.labelTier = 0
            return
        }
        val shape = guide.build
        val point = shape.base.offset(dy = shape.diameter + .16)
        if (guide.labelAt == point && guide.labelTier == tier) return
        val location = point.inWorld(world)
        val label = guide.readyLabel
        if (label != null && guide.labelAt != point) label.teleport(location)
        if (tier != guide.labelTier) {
            val text = when (tier) {
                1 -> snowHint("Поставить основание", "Set down the base", player, true)
                2 -> snowHint("Поставить второй ком", "Stack the second ball", player, true)
                else -> snowHint("Поставить третий ком", "Stack the third ball", player, true)
            }
            if (label != null) label.text(text)
            else {
                val prompt = displays.spawnText(location, text)
                guide.readyLabel = prompt
                prompt.isVisibleByDefault = false
                prompt.billboard = Display.Billboard.CENTER
                prompt.brightness = ORIGIN_TEXT_LIGHT
                prompt.backgroundColor = Color.fromARGB(148, 14, 42, 63)
                prompt.teleportDuration = 3
                prompt.showTo(player.uniqueId)
            }
            guide.labelTier = tier
        }
        guide.labelAt = point
    }

    private fun update(player: Player, aim: Aim) {
        val id = player.uniqueId
        val shape = aim.build
        if (guides[id]?.build !== shape) hide(id)
        val guide = guides.getOrPut(id) { SnowGuide(shape, OriginJobScene(displays, world, 1, id)) }
        val reach = player.snowReach()
        val hint: Component?
        if (shape.rolling) {
            val boxes = mutableMapOf("roll" to shape.ballBox())
            val base = aim.onto
            if (base != null) {
                for (tier in base.stack.sizes.indices) boxes["stack-$tier"] = base.ballBox(tier)
            }
            controls?.showBoxes(player, id, boxes, reach)
            val tier = when {
                base != null -> base.stack.sizes.size + 1
                shape.ready && !full(id) && !continueNearby(shape) -> 1
                else -> 0
            }
            markReady(guide, player, tier)
            hint = when {
                base == null && clock < shape.blockedUntil ->
                    snowHint("Толкни ком с другой стороны", "Push the snowball from another side", player)
                tier == 0 -> rollingHint(player, shape)
                else -> null
            }
            val top = base ?: shape
            guide.glint.guide(player, top.base.offset(dy = top.stack.height).inWorld(world))
        } else if (shape.stack.sizes.size == 1) {
            hint = nextHint(player, shape)
            guide.glint.guide(player, shape.base.offset(dy = shape.diameter).inWorld(world))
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
                held == null && shape.canAddBall && focus == null -> nextHint(player, shape)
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

    fun tick(input: OriginJobControls?, available: (Player) -> Boolean) {
        controls = input
        clock++
        if (builds.isEmpty()) return
        for (shape in builds.toList()) {
            if (clock >= shape.expires) {
                remove(shape)
                continue
            }
            if (!shape.rolling) continue
            val player = Bukkit.getPlayer(shape.owner)
            if (player != null && (available(player) || shape.fall != null && player.world === world)) {
                try {
                    move(shape, player)
                } catch (failure: RuntimeException) {
                    if (failure is CancellationException) throw failure
                    shape.cancelFall()
                    shape.previous = null
                    shape.repairScene = true
                    if (clock >= warnAfter) {
                        warnAfter = clock + 1_200
                        warn("Origin stopped a rolling snowball: {}", failure.javaClass.simpleName)
                    }
                }
            } else shape.previous = null
        }
        if (clock % 3 != 0L) return
        val active = mutableSetOf<UUID>()
        for (player in world.players) {
            if (!available(player)) continue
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
        rolling(id)?.let(::remove)
    }

    override fun close() {
        guides.keys.toList().forEach(::hide)
        builds.forEach { it.scene.close() }
        builds.clear()
        controls = null
    }
}
