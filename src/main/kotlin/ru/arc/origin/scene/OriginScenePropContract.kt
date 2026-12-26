package ru.arc.origin.scene

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Defines which point inside a display model is pinned to its world anchor. */
internal enum class OriginScenePropOrigin {
    BOTTOM_CENTER,
    CENTER,
}

internal data class OriginSceneVector(
    val x: Double,
    val y: Double,
    val z: Double,
) {
    init {
        require(x.isFinite() && y.isFinite() && z.isFinite()) { "scene prop vectors must be finite" }
    }

    fun requirePositive(path: String): OriginSceneVector = apply {
        require(x > 0.0 && y > 0.0 && z > 0.0) { "$path values must be positive" }
    }

    fun requireBounded(path: String, maximum: Double): OriginSceneVector = apply {
        require(abs(x) <= maximum && abs(y) <= maximum && abs(z) <= maximum) {
            "$path values must be within +/-$maximum"
        }
    }

    operator fun plus(other: OriginSceneVector): OriginSceneVector = OriginSceneVector(
        x + other.x,
        y + other.y,
        z + other.z,
    )

    companion object {
        val ZERO = OriginSceneVector(0.0, 0.0, 0.0)
    }
}

/** Position/yaw snapshot used to coalesce one actor's multipart cargo refresh. */
internal data class OriginSceneFollowPose(
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
)

internal data class OriginSceneResolvedProp(
    val x: Double,
    val y: Double,
    val z: Double,
    val translationX: Float,
    val translationY: Float,
    val translationZ: Float,
)

internal data class OriginScenePropSurface(
    val near: OriginScenePoint,
    val materials: Set<Material>,
    val searchRadius: Int,
    val topOffset: Double,
    val lookTargetOffsetY: Double = -1.15,
) {
    init {
        require(materials.isNotEmpty() && materials.all(Material::isBlock)) { "scene prop surface requires block materials" }
        require(searchRadius in 0..4) { "scene prop surface search radius must be within 0..4" }
        require(topOffset.isFinite() && topOffset in 0.0..2.0) { "scene prop surface top offset must be within 0..2" }
        require(lookTargetOffsetY.isFinite() && lookTargetOffsetY in -4.0..2.0) {
            "scene prop surface look target offset must be within -4..2"
        }
    }

    fun resolve(world: World): OriginScenePoint? {
        val centerX = floor(near.x).toInt()
        val centerY = floor(near.y).toInt()
        val centerZ = floor(near.z).toInt()
        return buildList {
            for (x in centerX - searchRadius..centerX + searchRadius) {
                for (y in centerY - searchRadius..centerY + searchRadius) {
                    for (z in centerZ - searchRadius..centerZ + searchRadius) {
                        if (world.getBlockAt(x, y, z).type in materials) add(pointFor(x, y, z))
                    }
                }
            }
        }.minWithOrNull(compareBy<OriginScenePoint> { candidate ->
            val dx = candidate.x - near.x
            val dy = candidate.y - near.y
            val dz = candidate.z - near.z
            dx * dx + dy * dy + dz * dz
        }.thenBy(OriginScenePoint::x).thenBy(OriginScenePoint::y).thenBy(OriginScenePoint::z))
    }

    fun pointFor(blockX: Int, blockY: Int, blockZ: Int): OriginScenePoint =
        OriginScenePoint(blockX + 0.5, blockY + topOffset, blockZ + 0.5)

    fun lookTarget(point: OriginScenePoint): OriginScenePoint = point.copy(y = point.y + lookTargetOffsetY)
}

/**
 * Small scene-prop interface shared by config validation, execution and tests.
 * Anchors remain world-space facts; pivot math is owned here rather than copied
 * into individual scenes.
 */
internal object OriginScenePropContract {
    /** The last authored shape of each live part is the rest pose, never the previous interpolated frame. */
    fun poseParts(steps: List<OriginSceneStep>, index: Int, prefix: String, context: String): Collection<OriginSceneStep.BlockDisplay> {
        val parts = linkedMapOf<String, OriginSceneStep.BlockDisplay>()
        for (i in 0 until index) {
            when (val step = steps[i]) {
                is OriginSceneStep.BlockDisplay -> if (step.key.startsWith(prefix)) parts[step.key] = step
                is OriginSceneStep.RemoveDisplay -> parts.remove(step.key)
                else -> Unit
            }
        }
        require(parts.isNotEmpty()) { "$context has no visible blocks with prefix $prefix" }
        val first = parts.values.first()
        require(parts.values.all { it.followActorId == null && it.anchor == first.anchor && it.surface == first.surface }) {
            "$context requires one fixed support for all parts of $prefix"
        }
        return parts.values
    }

    /** A jaw tilts along its own length before the actor yaw and the assembly rotation are applied. */
    fun poseTransform(
        part: OriginSceneStep.BlockDisplay,
        pose: OriginSceneStep.PropPose? = null,
        rotationYDegrees: Float = part.rotationYDegrees,
    ): Transformation {
        fun OriginSceneVector.xyz() = Vector3f(x.toFloat(), y.toFloat(), z.toFloat())
        fun Float.radians() = Math.toRadians(toDouble()).toFloat()
        val group = Quaternionf()
        if (pose != null) group.rotateY(pose.yaw.radians()).rotateZ(pose.roll.radians()).rotateX(pose.pitch.radians())
        val rotation = Quaternionf(group).rotateY(rotationYDegrees.radians()).rotateX(part.rotationXDegrees.radians())
        val pivot = pose?.pivot?.xyz() ?: Vector3f()
        val at = part.offset.xyz()
        val corner = part.scale.xyz().mul(-0.5f)
        if (part.origin == OriginScenePropOrigin.BOTTOM_CENTER) corner.y = 0f
        val translation = Vector3f(at).sub(pivot).rotate(group).add(pivot).sub(at).add(corner.rotate(rotation))
        if (pose != null) translation.add(pose.offset.xyz())
        return Transformation(translation, rotation, part.scale.xyz(), Quaternionf())
    }

    fun changedFollowActors(
        previous: Map<Int, OriginSceneFollowPose>,
        current: Map<Int, OriginSceneFollowPose>,
    ): Set<Int> = current.filter { (actorId, pose) -> previous[actorId] != pose }.keys

    /** Resolves a local cargo offset against an actor's current world pose. */
    fun actorAnchor(actor: Location, offset: OriginSceneVector): OriginScenePoint {
        val radians = Math.toRadians(actor.yaw.toDouble())
        val x = offset.x * cos(radians) - offset.z * sin(radians)
        val z = offset.x * sin(radians) + offset.z * cos(radians)
        return OriginScenePoint(
            x = actor.x + x,
            y = actor.y + offset.y,
            z = actor.z + z,
            yaw = actor.yaw,
            pitch = actor.pitch,
            explicitPose = true,
        )
    }

    /** Applies a prop's horizontal correction to an anchor or actor yaw only. */
    fun itemDisplayYaw(baseYaw: Float, yawOffsetDegrees: Float): Float {
        require(baseYaw.isFinite() && yawOffsetDegrees.isFinite()) { "scene item display yaw must be finite" }
        require(yawOffsetDegrees in -360f..360f) { "scene item display yaw offset must be within -360..360" }
        var yaw = (baseYaw.toDouble() + yawOffsetDegrees.toDouble()) % 360.0
        if (yaw < 0.0) yaw += 360.0
        return yaw.toFloat()
    }

    /** Converts an actor yaw into the opposite-sign JOML display rotation. */
    fun actorRelativeRotationY(rotationYDegrees: Float, actorYaw: Float): Float {
        require(rotationYDegrees.isFinite() && actorYaw.isFinite()) { "scene rotations must be finite" }
        var normalized = (rotationYDegrees.toDouble() - actorYaw.toDouble()) % 360.0
        if (normalized > 180.0) normalized -= 360.0
        if (normalized < -180.0) normalized += 360.0
        return normalized.toFloat()
    }

    fun resolve(
        anchor: OriginScenePoint,
        origin: OriginScenePropOrigin,
        offset: OriginSceneVector,
        scale: OriginSceneVector,
        rotationYDegrees: Float = 0f,
    ): OriginSceneResolvedProp {
        scale.requirePositive("scene prop scale")
        offset.requireBounded("scene prop offset", MAX_OFFSET)
        require(rotationYDegrees.isFinite() && rotationYDegrees in -360f..360f) {
            "scene prop rotation-y-degrees must be within -360..360"
        }
        val radians = Math.toRadians(rotationYDegrees.toDouble())
        val halfX = scale.x / 2.0
        val halfZ = scale.z / 2.0
        val rotatedHalfX = cos(radians) * halfX + sin(radians) * halfZ
        val rotatedHalfZ = -sin(radians) * halfX + cos(radians) * halfZ
        val translationY = when (origin) {
            OriginScenePropOrigin.BOTTOM_CENTER -> 0f
            OriginScenePropOrigin.CENTER -> (-scale.y / 2.0).toFloat()
        }
        return OriginSceneResolvedProp(
            x = anchor.x + offset.x,
            y = anchor.y + offset.y,
            z = anchor.z + offset.z,
            translationX = (-rotatedHalfX).toFloat(),
            translationY = translationY,
            translationZ = (-rotatedHalfZ).toFloat(),
        )
    }

    fun validateLifecycle(steps: List<OriginSceneStep>, stepContext: (Int) -> String = { index -> "step[$index]" }) {
        val visible = mutableMapOf<String, String>()
        steps.forEachIndexed { index, step ->
            val context = stepContext(index)
            when (step) {
                is OriginSceneStep.BlockDisplay -> {
                    require(step.key.isNotBlank()) { "$context prop key must not be blank" }
                    require(visible[step.key].let { it == null || it == "block" }) {
                        "$context prop ${step.key} changes display type without removal"
                    }
                    visible[step.key] = "block"
                }
                is OriginSceneStep.ItemDisplay -> {
                    require(step.key.isNotBlank()) { "$context prop key must not be blank" }
                    require(visible[step.key].let { it == null || it == "item" }) {
                        "$context prop ${step.key} changes display type without removal"
                    }
                    visible[step.key] = "item"
                }
                is OriginSceneStep.RemoveDisplay -> require(visible.remove(step.key) != null) {
                    "$context prop ${step.key} is removed before it is created"
                }
                else -> Unit
            }
        }
        require(visible.isEmpty()) {
            val context = if (steps.isEmpty()) "scene props" else "${stepContext(steps.lastIndex)} props"
            "$context must be explicitly removed: ${visible.keys.sorted().joinToString(",")}"
        }
    }

    private const val MAX_OFFSET = 16.0
}
