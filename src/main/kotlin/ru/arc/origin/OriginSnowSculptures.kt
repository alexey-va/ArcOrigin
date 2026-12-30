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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val START = .70
private const val READY = 1.0
private const val ROLLED = 1.60
private const val MAXIMUM = 1.90
private const val REACH = 4.5
private const val BALL_LIFE = 20 * 120L
private const val EMPTY_LIFE = 20 * 60 * 5L
private const val FIGURE_LIFE = 20 * 60 * 30L

internal val SnowPiece.material get() = when (this) {
    SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE -> Material.STONE
    SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM -> Material.STICK
    SnowPiece.NOSE -> Material.CARROT
    SnowPiece.HAT, SnowPiece.SCARF -> Material.RED_WOOL
}

internal fun snowHint(ru: String, en: String, player: Player, click: Boolean = false): Component {
    val english = player.locale().language == "en"
    val label = Component.text(if (english) en else ru, TextColor.color(0xFFF0B7))
    if (!click) return label
    return originControl("lmb", if (english) "LMB" else "ЛКМ", '\uE53B').appendSpace()
        .append(originControl("rmb", if (english) "RMB" else "ПКМ", '\uE53C')).appendSpace().append(label)
}

/** The owner pushes the loose ball by walking into it. Turning in place, strafing and teleporting add no snow. */
internal fun snowPush(base: JobPoint, diameter: Double, before: JobPoint, feet: JobPoint): JobPoint? {
    if (abs(base.y - feet.y) > 1.05 || !before.near(feet, 1.25)) return null
    val x = base.x - before.x
    val z = base.z - before.z
    val distance = hypot(x, z)
    if (distance < .02) return null
    val inward = ((feet.x - before.x) * x + (feet.z - before.z) * z) / distance
    val push = minOf(inward, diameter * .5 + .52 - distance + inward)
    if (push < .001) return null
    return JobPoint(x, .0, z) * (minOf(push, .50) / distance)
}

internal class SnowBuild(val owner: UUID, var base: JobPoint, val scene: OriginJobScene, now: Long) {
    var diameter = START
    var yaw = .0
    var spin = .0
    var previous: JobPoint? = null
    var expires = now + BALL_LIFE
    var rolling = true
    val ready get() = diameter >= READY
    val pieces = mutableSetOf<SnowPiece>()
    val complete get() = OriginSnowFigure.complete(pieces)
    fun socket(piece: SnowPiece) = OriginSnowFigure.socket(base, diameter, yaw, piece)

    fun draw() = scene.show(if (rolling) OriginSnowFigure.ball(base, diameter, yaw, spin)
        else OriginSnowFigure.body(base, diameter, yaw, pieces))

    fun ballBox(): OriginWorkshopAabb {
        val r = diameter * .5
        return OriginWorkshopAabb(base.x - r, base.y, base.z - r, base.x + r, base.y + diameter, base.z + r)
    }

    fun socketBox(part: SnowPiece): OriginWorkshopAabb {
        val at = socket(part)
        val r = when (part) {
            SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE, SnowPiece.NOSE -> .115
            else -> .205
        } * diameter
        return OriginWorkshopAabb(at.x - r, at.y - r, at.z - r, at.x + r, at.y + r, at.z + r)
    }

    fun faces(eye: JobPoint) = (eye.x - base.x) * sin(yaw) + (eye.z - base.z) * cos(yaw) > .0
}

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

    // Reserve the branches even on a bare body. A loose ball needs only its own radius.
    private fun separate(at: JobPoint, diameter: Double, except: SnowBuild? = null, stacking: Boolean = false): Boolean {
        val reach = diameter * if (stacking) 1.05 else .5
        return builds.none { other ->
            other !== except && abs(at.y - other.base.y) < 3 &&
                hypot(at.x - other.base.x, at.z - other.base.z) < reach + other.diameter * (if (other.rolling) .5 else 1.05) + .1
        }
    }

    fun begin(player: Player, at: JobPoint): Boolean {
        val previous = rolling(player.uniqueId)
        if (previous != null && previous.base.near(at, 6.0)) {
            player.sendActionBar(snowHint("Подойди к своему кому и толкай его", "Walk into your snowball to push it", player))
            return false
        }
        if (previous == null && builds.count { it.owner == player.uniqueId } >= 3) {
            player.sendActionBar(snowHint("У тебя уже три снеговика", "You already have three snowmen", player))
            return false
        }
        if (previous == null && builds.size >= 24) {
            player.sendActionBar(snowHint("На площади уже много снеговиков", "The square is full of snowmen", player))
            return false
        }
        if (!ground.fits(player, at, START, START) || !separate(at, START, previous)) {
            player.sendActionBar(snowHint("Выбери свободный сугроб", "Choose a clear patch of snow", player))
            return false
        }
        if (previous != null) remove(previous)
        val ball = SnowBuild(player.uniqueId, at, OriginJobScene(displays, world, 1), clock)
        ball.previous = player.location.jobPoint()
        builds += ball
        ball.draw()
        player.sendActionBar(snowHint("Толкай ком перед собой", "Walk into the snowball to roll it", player))
        return true
    }

    private fun move(ball: SnowBuild, player: Player) {
        val feet = player.location.jobPoint()
        val before = ball.previous
        ball.previous = feet
        val push = snowPush(ball.base, ball.diameter, before ?: return, feet) ?: return
        val length = hypot(push.x, push.z)
        val steps = if (length > .25) 2 else 1
        val wasReady = ball.ready
        val start = ball.base
        for (i in 1..steps) {
            val size = minOf(ROLLED, ball.diameter + .06 * length / steps)
            val next = ground.roll(player, ball.base, push.x / steps, push.z / steps, size) ?: break
            if (!separate(next, size, ball)) break
            ball.base = next
            ball.diameter = size
            ball.spin += 2 * length / steps / size
            ball.yaw = atan2(push.x, push.z)
            ball.expires = clock + BALL_LIFE
        }
        if (start == ball.base) return
        ball.draw()
        if (!wasReady && ball.ready) player.playSound(ball.base.inWorld(world), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .5f, 1.35f)
        if (clock % 5 == 0L) OriginSnowEffect.gather(ball.base.inWorld(world))
    }

    /** The front is fixed when stacking. Allow room for the hat and both branches, even before insertion. */
    private fun room(player: Player, shape: SnowBuild, diameter: Double): Boolean {
        if (!separate(shape.base, diameter, shape, stacking = true) ||
            !ground.fits(player, shape.base, diameter, OriginSnowFigure.heightWithHat(diameter))) return false
        val nose = OriginSnowFigure.socket(shape.base, diameter, shape.yaw, SnowPiece.NOSE)
        val tip = nose.offset(.23 * diameter * sin(shape.yaw), .0, .23 * diameter * cos(shape.yaw))
        if (!space.clearBounds(world, BoundingBox.of(nose.vector(), tip.vector()).expand(.075 * diameter), player)) return false
        for (side in listOf(SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM)) {
            val hand = OriginSnowFigure.socket(shape.base, diameter, shape.yaw, side)
            val shoulder = shape.base.copy(y = hand.y)
            val extent = if (side == SnowPiece.LEFT_ARM) -1.05 else 1.05
            val end = shape.base.offset(extent * diameter * cos(shape.yaw), hand.y - shape.base.y, -extent * diameter * sin(shape.yaw))
            val bounds = BoundingBox.of(shoulder.vector(), end.vector()).expand(.17 * diameter, .41 * diameter, .17 * diameter)
            if (!space.clearBounds(world, bounds, player)) return false
        }
        return true
    }

    fun contact(from: JobPoint, ray: Vector, reach: Double): SnowContact? {
        var nearest: SnowContact? = null
        for (shape in builds) {
            if (shape.rolling || !shape.base.near(from, reach + 5.0)) continue
            val d = snowFigureDistance(shape.scene.parts, from.vector(), ray, nearest?.distance ?: reach) ?: continue
            nearest = SnowContact(d, SnowTarget(shape) { null })
        }
        return nearest
    }

    fun grow(player: Player, shape: SnowBuild) {
        if (shape !in builds || shape.rolling || !shape.complete) return
        val size = minOf(MAXIMUM, shape.diameter + .045)
        if (size == shape.diameter || !room(player, shape, size)) return
        shape.diameter = size
        shape.expires = clock + FIGURE_LIFE
        shape.draw()
        invalidate(shape)
        player.playSound(shape.base.inWorld(world), Sound.BLOCK_SNOW_PLACE, .8f, .8f)
    }

    private fun clearRay(player: Player, shape: SnowBuild, from: JobPoint, to: JobPoint): Boolean {
        val delta = to - from
        val length = sqrt(delta.dot(delta))
        if (length < .001 || !space.known(world, BoundingBox.of(from.vector(), to.vector()).expand(.001), player)) return false
        val ray = delta.vector().multiply(1.0 / length)
        if (world.rayTraceBlocks(from.inWorld(world), ray, length, FluidCollisionMode.NEVER, true) != null) return false
        return builds.none { other ->
            other !== shape && other.base.near(from, length + 5.0) &&
                snowFigureDistance(other.scene.parts, from.vector(), ray, length) != null
        }
    }

    private fun selected(player: Player): SnowBuild? {
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction
        val type = player.inventory.itemInMainHand.type
        var best = Double.POSITIVE_INFINITY
        var selected: SnowBuild? = null
        for (shape in builds) {
            val own = player.uniqueId == shape.owner
            if (shape.rolling && !own || !shape.base.near(from, REACH + 1.5)) continue
            if (shape.pieces.size == SnowPiece.entries.size) continue
            if (!shape.rolling && !own && SnowPiece.entries.none { it !in shape.pieces && it.material == type }) continue
            val center = shape.base.offset(dy = if (shape.rolling) shape.diameter * .5 else shape.diameter * 1.25)
            val delta = center - from
            val d = delta.dot(delta)
            val forward = ray.dot(delta.vector())
            if (forward < .0 || (forward * forward < d * .28 && !shape.rolling)) continue
            val weight = d - forward * forward + d * .05
            if (weight < best && clearRay(player, shape, from, center)) {
                best = weight
                selected = shape
            }
        }
        return selected
    }

    private fun aimed(shape: SnowBuild, player: Player): SnowPiece? {
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        val ray = eye.direction.let { JobPoint(it.x, it.y, it.z) }
        return SnowPiece.entries.asSequence().filter { piece ->
            originWorkshopRayAabbHit(from, ray, shape.socketBox(piece), REACH) != null
        }.minByOrNull {
            val offset = shape.socket(it) - from
            val miss = offset - ray * offset.dot(ray)
            miss.dot(miss)
        }?.takeIf { piece ->
            val at = shape.socket(piece)
            from.near(at, REACH + .08) && clearRay(player, shape, from, at) && (shape.faces(from) ||
                piece.material == Material.STICK || piece == SnowPiece.HAT)
        }
    }

    fun click(player: Player): Boolean {
        if (builds.isEmpty()) return false
        val shape = selected(player) ?: return false
        val eye = player.eyeLocation
        val from = eye.jobPoint()
        if (shape.rolling) {
            val distance = snowFigureDistance(shape.scene.parts, eye.toVector(), eye.direction, REACH) ?: return false
            if (!clearRay(player, shape, from, eye.clone().add(eye.direction.multiply(distance)).jobPoint())) return false
            if (!shape.ready) {
                player.sendActionBar(snowHint("Толкай ком перед собой", "Walk into the snowball to roll it", player))
                return true
            }
            val heading = shape.yaw
            shape.yaw = atan2(from.x - shape.base.x, from.z - shape.base.z)
            if (!room(player, shape, shape.diameter)) {
                shape.yaw = heading
                player.sendActionBar(snowHint("Подкати ком на свободное место", "Roll the snowball into an open space", player))
                return true
            }
            shape.rolling = false
            shape.previous = null
            shape.expires = clock + EMPTY_LIFE
            shape.draw()
            invalidate(shape)
            OriginSnowEffect.gather(shape.base.offset(dy = shape.diameter).inWorld(world))
            return true
        }
        val piece = aimed(shape, player) ?: return false
        if (piece in shape.pieces) return false
        val item = player.inventory.itemInMainHand
        if (item.type != piece.material) return false
        if (!item.isSimilar(ItemStack(piece.material)) || item.amount <= 0) {
            player.sendActionBar(snowHint("Возьми обычный предмет", "Use a plain item", player))
            return true
        }
        val finished = shape.complete
        shape.pieces.add(piece)
        shape.expires = clock + FIGURE_LIFE
        shape.draw()
        if (player.gameMode != GameMode.CREATIVE) {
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

    private fun markReady(guide: SnowGuide, player: Player) {
        val shape = guide.build
        val point = shape.base.offset(dy = shape.diameter + .16)
        if (guide.labelAt == point) return
        val location = point.inWorld(world)
        val label = guide.readyLabel
        if (label != null) label.teleport(location)
        else {
            val text = snowHint("Слепить снеговика", "Build a snowman", player, true)
            val prompt = displays.spawnText(location, text)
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

    private fun update(player: Player, shape: SnowBuild) {
        val id = player.uniqueId
        if (guides[id]?.build !== shape) hide(id)
        val guide = guides.getOrPut(id) { SnowGuide(shape, OriginJobScene(displays, world, 1, id)) }
        val hint: Component?
        if (shape.rolling) {
            controls?.showBoxes(player, id, mapOf("roll" to shape.ballBox()), REACH)
            if (shape.ready) markReady(guide, player)
            hint = if (!shape.ready) snowHint("Толкай ком перед собой", "Walk into the snowball to roll it", player) else null
            guide.glint.guide(player, shape.base.offset(dy = shape.diameter).inWorld(world))
        } else {
            val held = player.inventory.itemInMainHand.type
            val from = player.eyeLocation.jobPoint()
            val missing = SnowPiece.entries.filter { it !in shape.pieces }
            val matching = missing.filter { it.material == held }
            val show = matching.ifEmpty { missing.filter { it.material != Material.RED_WOOL } }
                .filterTo(mutableSetOf()) { piece ->
                    (shape.faces(from) || piece.material == Material.STICK || piece == SnowPiece.HAT) &&
                        clearRay(player, shape, from, shape.socket(piece))
                }
            guide.scene.show(OriginSnowFigure.markers(shape.base, shape.diameter, shape.yaw, show))
            val focus = aimed(shape, player)?.takeIf { it in show }
            guide.scene.focus(focus?.ordinal)
            val controlsFor = show.filter { it.material == held }.associate { it.name to shape.socketBox(it) }
            controls?.showBoxes(player, id, controlsFor, REACH)
            (focus ?: show.firstOrNull())?.let { guide.glint.guide(player, shape.socket(it).inWorld(world)) }
            hint = when {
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
                !shape.complete -> snowHint("Морковь для носа · Камни для глаз · Палки для рук",
                    "Carrot nose · Stone eyes · Stick arms", player)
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
            if (player != null && available(player)) {
                try {
                    move(shape, player)
                } catch (failure: RuntimeException) {
                    if (failure is CancellationException) throw failure
                    remove(shape)
                    warn("Origin discarded a rolling snowball: {}", failure.javaClass.simpleName)
                }
            } else shape.previous = null
        }
        if (clock % 3 != 0L) return
        val active = mutableSetOf<UUID>()
        for (player in world.players) {
            if (!available(player)) continue
            try {
                val shape = selected(player) ?: continue
                update(player, shape)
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

private fun JobPoint.vector() = Vector(x, y, z)
