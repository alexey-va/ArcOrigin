package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal const val SNOW_START = .70
internal const val SNOW_READY = 1.0
internal const val SNOW_ROLLED = 8.0
internal const val SNOW_MAXIMUM = 9.5
internal const val SNOW_BALL_LIFE = 20 * 120L
internal const val SNOW_EMPTY_LIFE = 20 * 60 * 5L
internal const val SNOW_FIGURE_LIFE = 20 * 60 * 30L

internal fun Player.snowReach() = if (gameMode == GameMode.CREATIVE) 5.0 else 4.5

internal val SnowPiece.material get() = when (this) {
    SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE -> Material.STONE
    SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM -> Material.STICK
    SnowPiece.NOSE -> Material.CARROT
    SnowPiece.HAT, SnowPiece.SCARF -> Material.RED_WOOL
}

/** The grip is absolute in the player's horizontal view. Pitch, old collisions and the previous
 * position have no influence. Only real walking (or an explicit push) earns more snow. */
internal fun snowFront(feet: JobPoint, yaw: Float, diameter: Double, lead: Double = .0): JobPoint {
    val angle = Math.toRadians(yaw.toDouble())
    // Keep the near face about two blocks away, including at the eight-block size limit.
    val distance = 1.65 + diameter * .54375 + lead
    return feet.offset(dx = -sin(angle) * distance, dz = cos(angle) * distance)
}

internal fun snowStride(before: JobPoint?, feet: JobPoint): Double {
    if (before == null || !before.near(feet, 1.25)) return .0
    return hypot(feet.x - before.x, feet.z - before.z).coerceAtMost(.5)
}

internal data class SnowTakeoff(val base: JobPoint, val stack: SnowStack, val yaw: Double, val spin: Double)

internal enum class SnowPhase { ROLLING, RESTING, PLACED }

/** One click rolls one block on open ground. Every tick still goes through the normal terrain probe. */
internal class SnowNudge(private val direction: JobPoint) {
    private var remaining = 5
    fun next(): JobPoint? = if (remaining == 0) null else direction * (.05 * (remaining-- + 1))
}

/** A loose ball, an anchored base and a dressed stack all preserve the actual rolled diameters. */
internal class SnowBuild(
    val owner: UUID, var base: JobPoint, scene: OriginJobScene, now: Long,
    private val sceneFor: ((placed: Boolean) -> OriginJobScene)? = null,
) {
    private var static = false
    var scene = scene
        private set
    var stack = SnowStack(listOf(SNOW_START))
    val diameter get() = stack.sizes.first()
    var yaw = .0
    var spin = .0
    var previous: JobPoint? = null
    var heading: Float? = null
    var lead = .0
    var descent = .0
    var fall: SnowFall? = null
        private set
    var takeoff: SnowTakeoff? = null
        private set
    var repairScene = false
    var expires = now + SNOW_BALL_LIFE
    var phase = SnowPhase.ROLLING
    val attached get() = phase == SnowPhase.ROLLING
    val rolling get() = !placed
    val placed get() = phase == SnowPhase.PLACED
    var nudge: SnowNudge? = null
    val ready get() = fall == null && diameter >= SNOW_READY - 1e-8
    val pieces = mutableSetOf<SnowPiece>()
    val complete get() = placed && stack.sizes.size == 3 && OriginSnowFigure.complete(pieces)
    val canAddBall get() = placed && stack.sizes.size < 3
    val canDress get() = placed && stack.sizes.size == 3 && pieces.size < SnowPiece.entries.size
    val center get() = base.offset(dy = stack.height / 2)
    fun withinTether(feet: JobPoint) = base.near(feet, diameter * .5 + 6.5)
    fun socket(piece: SnowPiece) = OriginSnowFigure.socket(base, stack, yaw, piece)

    fun draw(snap: Boolean = false) {
        val frame = if (rolling) OriginSnowFigure.ball(base, diameter, yaw, spin)
            else OriginSnowFigure.body(base, stack, yaw, pieces)
        // Change queues only when crossing between the street and a fixed base, in either direction.
        val replacement = if (static != placed) sceneFor?.invoke(placed) else null
        if (replacement != null) {
            try {
                replacement.show(frame)
                scene.close()
            } catch (failure: RuntimeException) {
                replacement.close()
                if (failure is CancellationException) throw failure
                // Keep the accepted pose on the previous queue until a full replacement is ready.
                try {
                    scene.show(frame)
                } catch (fallback: RuntimeException) {
                    scene.close()
                    if (fallback is CancellationException) throw fallback
                    failure.addSuppressed(fallback)
                }
                throw failure
            }
            scene = replacement
            static = placed
            repairScene = false
            return
        }
        // A renderer exception can leave half of the displays at a new pose while the
        // scene still caches the old frame. A normal draw of that frame would be a no-op.
        if (repairScene) scene.close()
        if (snap) scene.showImmediate(frame) else scene.show(frame)
        repairScene = false
    }

    fun advance(step: SnowStep, next: SnowStack) {
        if (step.fall == null) takeoff = null
        else if (fall == null) takeoff = SnowTakeoff(base, stack, yaw, spin)
        base = step.base
        fall = step.fall
        stack = next
        spin += step.spin
        step.yaw?.let { yaw = it }
    }

    // Rejected flights cost no progress and cannot farm the same last fraction of a push.
    fun cancelFall() {
        val back = takeoff ?: return
        base = back.base
        stack = back.stack
        yaw = back.yaw
        spin = back.spin
        takeoff = null
        fall = null
    }

    fun ballBox(): OriginWorkshopAabb {
        val box = scene.parts.first().snowBounds()
        for (i in 1 until scene.parts.size) box.union(scene.parts[i].snowBounds())
        return OriginWorkshopAabb(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
    }

    private fun JobPart.targetBounds(bareHand: Boolean) = snowBounds().expand(if (bareHand) .055 else .10)

    fun socketBox(part: SnowPiece, bareHand: Boolean): OriginWorkshopAabb =
        OriginSnowFigure.marker(base, stack, yaw, part).targetBounds(bareHand).run {
            OriginWorkshopAabb(minX, minY, minZ, maxX, maxY, maxZ)
        }

    fun faces(eye: JobPoint) = (eye.x - base.x) * sin(yaw) + (eye.z - base.z) * cos(yaw) > .0

    fun visible(piece: SnowPiece, eye: JobPoint) =
        piece.material == Material.STICK || piece == SnowPiece.HAT || faces(eye)

    // Null represents a free Creative hand. Offer core details first, then the two optional ones.
    fun accepts(piece: SnowPiece, material: Material?) =
        if (material == null) complete == (piece.material == Material.RED_WOOL) else piece.material == material

    // Pick the socket the player can actually see with this item. At arm's length the head,
    // a hand and the centre of the body can be in three entirely different directions.
    fun aimed(from: JobPoint, ray: Vector, material: Material?, reach: Double): SnowPiece? {
        if (!canDress) return null
        val eye = from.vector()
        // Immediately after placing the carrot the camera may still be inside its click box.
        // The player can turn to either arm from there without backing out of the model.
        val atNose = SnowPiece.NOSE in pieces && !complete && (material == null || material == Material.STICK) &&
            OriginSnowFigure.marker(base, stack, yaw, SnowPiece.NOSE).targetBounds(material == null).contains(eye)
        var closest: SnowPiece? = null
        var firstHit = Double.POSITIVE_INFINITY
        var miss = Double.POSITIVE_INFINITY
        for (piece in SnowPiece.entries) {
            if (atNose && piece == SnowPiece.NOSE) continue
            // Occupied sockets still occlude the same click, even when the last free-hand
            // detail unlocked the hat and scarf on the previous tick.
            if (!accepts(piece, material) && !(material == null && piece in pieces)) continue
            if (!visible(piece, from)) continue
            val marker = OriginSnowFigure.marker(base, stack, yaw, piece)
            val offset = marker.at.vector().subtract(eye)
            val along = offset.dot(ray)
            val bounds = marker.targetBounds(material == null)
            if (!bounds.contains(eye) && bounds.rayTrace(eye, ray, reach) == null) continue
            val hit = snowFigureDistance(listOf(marker), eye, ray, reach, padding = .0)
            if (hit != null) {
                if (hit < firstHit) {
                    firstHit = hit
                    closest = piece
                }
                continue
            }
            if (firstHit.isFinite() || along <= .0 || along > reach) continue
            val distance = offset.lengthSquared() - along * along
            if (distance < miss) {
                miss = distance
                closest = piece
            }
        }
        val target = closest?.takeUnless { it in pieces } ?: return null
        if (pieces.isNotEmpty()) {
            // A carrot tip, eye glint or twig extends beyond its former marker. A repeat
            // there must not pass through the installed part to a different free socket.
            val armHit = atNose && target.material == Material.STICK && firstHit.isFinite()
            val installed = scene.parts.filter {
                it.material != Material.SNOW_BLOCK && !(armHit && it.key.startsWith("carrot"))
            }
            val limit = if (firstHit.isFinite()) firstHit else (socket(target) - from).vector().dot(ray)
            if (snowFigureDistance(installed, eye, ray, limit, padding = .0) != null) return null
        }
        return target
    }

}

internal fun JobPoint.vector() = Vector(x, y, z)

/** Use the rendered cuboid, including its yaw and pitch, for both marker clicks and decoration clearance. */
internal fun JobPart.snowBounds(): BoundingBox {
    val d = abs(cos(pitch)) * depth + abs(sin(pitch)) * height
    val x = abs(cos(yaw)) * width + abs(sin(yaw)) * d
    val y = abs(cos(pitch)) * height + abs(sin(pitch)) * depth
    val z = abs(cos(yaw)) * d + abs(sin(yaw)) * width
    return BoundingBox.of(at.vector(), x / 2, y / 2, z / 2)
}
