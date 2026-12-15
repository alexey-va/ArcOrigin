package ru.arc.origin

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val FORGE_HEAT_WINDOW = 4_000L
private const val FORGE_HINGE_SWING = 1_000L

internal fun originForgeOverheated(job: OriginOddJobSession, now: Long) =
    job.stage == OriginOddJobStage.FORGE_HEATING && job.forge?.targeted == true &&
        now - job.stageStartedAt >= originOddJobHeatReady(job) + FORGE_HEAT_WINDOW

internal fun originForgeInspectionReady(job: OriginOddJobSession, now: Long): Boolean {
    val duration = if (job.forge?.product == OriginForgeProduct.HINGE) FORGE_HINGE_SWING + 200 else 600L
    return job.stage == OriginOddJobStage.FORGE_INSPECT && now - job.stageStartedAt >= duration
}

internal fun originForgeGuide(job: OriginOddJobSession, now: Long): String? {
    val work = job.forge?.takeIf { it.targeted } ?: return null
    return when (job.stage) {
        OriginOddJobStage.FORGE_HEATING -> {
            val afterReady = now - job.stageStartedAt - originOddJobHeatReady(job)
            when {
                afterReady < 0 -> null
                originForgeOverheated(job, now) -> "Перегрев · нажми на решётку"
                else -> "Сними с цепи · до перегрева ${(FORGE_HEAT_WINDOW - afterReady + 999) / 1_000} с"
            }
        }
        OriginOddJobStage.FORGE_HAMMER -> if (originOddJobHammerReady(job, now))
            "Бей по меткам · ЛКМ/ПКМ · ещё ${work.remainingStrikes}" else "Замах · ${work.product.title}"
        OriginOddJobStage.FORGE_INSPECT -> if (originForgeInspectionReady(job, now))
            "Забери изделие · качество ${job.quality}%" else when (work.product) {
                OriginForgeProduct.HINGE -> "Проверка хода петли"
                OriginForgeProduct.HORSESHOE -> "Сверка с шаблоном"
                OriginForgeProduct.HOOK -> "Проверка зева крюка"
                OriginForgeProduct.BRACKET -> "Проверка прямого угла"
            }
        else -> null
    }
}

// The ambient scene leaves 4 cm below its item model. Our cuboids rest on the actual anvil.
internal fun OriginOddJobStation.anvilSurface(): Location = point.clone().apply { y = this@anvilSurface.block.y + 1.002 }

internal fun OriginWorkshopPoint.onAnvil(at: Location): Location {
    val yaw = Math.toRadians(at.yaw.toDouble())
    return at.clone().add(x * cos(yaw) - z * sin(yaw), y, x * sin(yaw) + z * cos(yaw))
}

/** Match the nearest projected mark, including finished zones so a repeat never migrates to a neighbour. */
internal fun originForgeZone(eye: Location, at: Location, work: OriginForgeWork, reach: Double): Int? {
    if (eye.world != at.world) return null
    val ray = eye.direction
    val origin = OriginWorkshopVec3(eye.x, eye.y, eye.z)
    val direction = OriginWorkshopVec3(ray.x, ray.y, ray.z)
    var closest = Double.POSITIVE_INFINITY
    var result: Int? = null
    for (zone in work.shape.indices) {
        val p = work.contact(zone).onAnvil(at)
        val mark = OriginWorkshopVec3(p.x, p.y + FORGE_MARK_LIFT, p.z)
        val delta = mark - origin
        val squared = delta.dot(delta)
        if (squared > reach * reach || originWorkshopRayHit(origin, direction, mark, .105, reach) == null) continue
        val along = delta.dot(direction)
        val offset = squared - along * along
        if (offset < closest) {
            closest = offset
            result = zone
        }
    }
    return result
}

internal fun originForgeAimed(player: Player, at: Location, work: OriginForgeWork, reach: Double): Int? {
    val eye = player.eyeLocation
    val zone = originForgeZone(eye, at, work, reach) ?: return null
    val mark = work.contact(zone).onAnvil(at).add(.0, FORGE_MARK_LIFT, .0)
    val obstruction = player.world.rayTraceBlocks(eye, eye.direction, eye.distance(mark), FluidCollisionMode.NEVER, true)
    return if (obstruction == null) zone else null
}

/** One free swing around the actual spindle, including the brass fastener on the moving leaf. */
internal fun originForgeHingeAngle(elapsed: Long): Float =
    if (elapsed !in 1L until FORGE_HINGE_SWING) 0f else (.45 * (1 - cos(2 * PI * elapsed / FORGE_HINGE_SWING))).toFloat()

internal fun originForgeLeafTransform(piece: OriginWorkshopWorkpiecePiece, base: Quaternionf, angle: Float): Transformation {
    val rotation = Quaternionf(base).rotateZ(angle)
    val size = Vector3f(piece.size.x, piece.size.y, piece.size.z)
    val corner = Vector3f(piece.center.x.toFloat(), piece.center.y.toFloat(), piece.center.z.toFloat())
        .sub(size.x / 2, size.y / 2 + .052f, size.z / 2)
    rotation.transform(corner).add(0f, .052f, 0f)
    return Transformation(corner, rotation, size, Quaternionf())
}
