package ru.arc.origin

import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

/** The five item models share the FIXED coordinate system and the same origin at Santa's belt. */
internal enum class SantaPart(val model: String, val pivot: Vector3f) {
    BASE("base", Vector3f(0f, -.5f, 0f)),
    COAT("coat", Vector3f(0f, .0625f, 0f)),
    HEAD("head", Vector3f(0f, .765625f, -.015625f)),
    RIGHT("right", Vector3f(.3725f, .65125f, 0f)),
    LEFT("left", Vector3f(-.3725f, .65125f, 0f)),
}

internal data class OriginSantaPose(
    val bodyYaw: Float = 0f, val bodyPitch: Float = 0f,
    val headYaw: Float = 0f, val headPitch: Float = 0f,
    val armLift: Float = 0f, val armOut: Float = 0f, val bagLift: Float = 0f,
) {
    fun transform(part: SantaPart, prop: OriginPlazaProp): Transformation {
        fun turn(y: Float, x: Float, z: Float = 0f) =
            Quaternionf().rotateY(y.rad()).rotateX(x.rad()).rotateZ(z.rad())

        val base = turn(-prop.yaw, 0f)
        val torso = if (part == SantaPart.BASE) Quaternionf() else turn(bodyYaw, bodyPitch)
        val joint = when (part) {
            SantaPart.HEAD -> turn(headYaw, headPitch, if (headYaw == 0f) headPitch * .10f else 0f)
            SantaPart.RIGHT -> turn(0f, armLift, armOut)
            SantaPart.LEFT -> turn(0f, bagLift)
            else -> Quaternionf()
        }
        // T(waist) R(torso) T(-waist) T(joint) R(joint) T(-joint).
        // Keep a single rigid rotation so client interpolation never shears the cuffs.
        val waist = SantaPart.COAT.pivot
        val jointOffset = Vector3f(part.pivot).sub(joint.transform(Vector3f(part.pivot)))
        val local = torso.transform(jointOffset.sub(waist)).add(waist)
        val offset = base.transform(local).mul(prop.scale)
        return Transformation(offset, base.mul(torso).mul(joint), Vector3f(prop.scale), Quaternionf())
    }

    /** Boots stay planted. The mitten follows the snap back, then Santa shakes off the manure. */
    fun recoil(tick: Long, item: PilloryThrow): OriginSantaPose {
        if (tick !in 1L until RECOIL_TICKS) return this
        val decay = 1f - tick.toFloat() / RECOIL_TICKS
        val kick = sin(PI * tick / 5).toFloat() * decay * decay
        val mitten = sin(PI * tick / RECOIL_TICKS).toFloat() * decay
        val shake = if (item == PilloryThrow.MANURE) sin(PI * tick / 4).toFloat() * decay else 0f
        return copy(
            bodyPitch = bodyPitch + 15f * kick,
            headPitch = headPitch + 22f * kick,
            headYaw = (headYaw + 25f * shake).coerceIn(-51f, 51f),
            armOut = armOut + 22f * mitten,
        )
    }

    /** Wind up over the right shoulder, snap forward, then rejoin the still-running gesture. */
    fun throwing(tick: Int, look: OriginSantaPose): OriginSantaPose {
        if (tick !in 1 until THROW_TICKS) return this
        val aim = look.bodyYaw + look.headYaw
        val windYaw = aim * .8f - 18f
        val windup = OriginSantaPose(windYaw, 6f, aim - windYaw, look.headPitch - 6f, 174f, 42f, 8f)
        if (tick <= WINDUP_TICK) return mix(windup, tick.toFloat() / WINDUP_TICK)

        // Align the mitten axis with the gaze, including the coat's lean and the baked sleeve angle.
        val pitch = look.headPitch + 8f
        val release = OriginSantaPose(aim, -8f, 0f, pitch, 90f + pitch - SLEEVE_TILT, 0f, 4f)
        if (tick < RELEASE_TICK) {
            val t = (tick - WINDUP_TICK).toFloat() / (RELEASE_TICK - WINDUP_TICK)
            // Swing wide of the hat's pompom before bringing the hand in line.
            return windup.mix(release, t).copy(armOut = windup.armOut * (1f - t * t))
        }
        if (tick == RELEASE_TICK) return release
        val follow = release.copy(bodyPitch = -10f, headPitch = pitch + 2f, armLift = release.armLift - 24f, armOut = 4f)
        return if (tick < FOLLOW_TICK) release.mix(follow, (tick - RELEASE_TICK).toFloat() / (FOLLOW_TICK - RELEASE_TICK))
        else follow.mix(this, (tick - FOLLOW_TICK).toFloat() / (THROW_TICKS - FOLLOW_TICK))
    }

    /** The ball touches the end face of the right mitten. Only the sleeve scales with Santa. */
    fun snowballCenter(actor: OriginPlazaProp): JobPoint {
        val arm = transform(SantaPart.RIGHT, actor)
        val reach = (18.42f - 8.55f) / 16f * actor.scale + SNOWBALL_RADIUS.toFloat()
        val center = Vector3f(0f, -reach, 0f).rotateX(SLEEVE_TILT.rad())
            .add(Vector3f(SantaPart.RIGHT.pivot).mul(actor.scale))
        arm.leftRotation.transform(center).add(arm.translation)
        return JobPoint(actor.x + center.x, actor.y + center.y, actor.z + center.z)
    }

    private fun mix(to: OriginSantaPose, t: Float): OriginSantaPose {
        val u = t * t * (3f - 2f * t)
        fun blend(a: Float, b: Float) = a + (b - a) * u
        return OriginSantaPose(
            blend(bodyYaw, to.bodyYaw), blend(bodyPitch, to.bodyPitch),
            blend(headYaw, to.headYaw), blend(headPitch, to.headPitch),
            blend(armLift, to.armLift), blend(armOut, to.armOut), blend(bagLift, to.bagLift),
        )
    }

    companion object {
        val REST = OriginSantaPose()
        private val POINT = OriginSantaPose(-26f, -3f, -43f, -17f, 16f, 63f, 2f)
        private val OFFER = OriginSantaPose(0f, -3f, -3f, -3f, 63f, 8f, 3f)
        private val BOW = OriginSantaPose(0f, -11f, -3f, -8f, 68f, 8f, 7f)
        const val GREETING_TICKS = 44
        const val GIFT_TICKS = 59
        const val RECOIL_TICKS = 14
        private const val WINDUP_TICK = 8
        const val RELEASE_TICK = 12
        private const val FOLLOW_TICK = 14
        const val THROW_TICKS = 22
        const val SNOWBALL_RADIUS = .12
        private const val SLEEVE_TILT = 5f // santa.py bakes -5° around X before FIXED reverses Z.

        private fun Float.rad() = Math.toRadians(toDouble()).toFloat()

        /** Accept visitors from the path. Don't turn the face through the hat towards the back of the stage. */
        fun look(prop: OriginPlazaProp, eye: JobPoint): OriginSantaPose? {
            val relative = Vector3f(
                (eye.x - prop.x).toFloat(),
                (eye.y - prop.y).toFloat() - SantaPart.HEAD.pivot.y * prop.scale,
                (eye.z - prop.z).toFloat(),
            ).rotateY(prop.yaw.rad())
            val distance = hypot(relative.x, relative.z)
            if (distance < .25f) return null
            val yaw = Math.toDegrees(atan2(-relative.x, -relative.z).toDouble()).toFloat()
            if (kotlin.math.abs(yaw) > 85f) return null
            val tilt = Math.toDegrees(atan2(relative.y, distance).toDouble()).toFloat().coerceIn(-15f, 14f)
            val lean = yaw.coerceIn(-55f, 55f) * .22f
            return OriginSantaPose(bodyYaw = lean, headYaw = (yaw - lean).coerceIn(-46f, 46f), headPitch = tilt)
        }

        fun wave(tick: Int, look: OriginSantaPose): OriginSantaPose {
            val high = look.copy(armLift = 126f, armOut = 34f, bagLift = 1f)
            val low = high.copy(armOut = 21f, headPitch = high.headPitch + 2f)
            return when (tick) {
                in 0..6 -> REST.mix(look, tick / 7f)
                in 7..15 -> look.mix(high, (tick - 7) / 9f)
                in 16..20 -> high.mix(low, (tick - 16) / 5f)
                in 21..25 -> low.mix(high, (tick - 21) / 5f)
                in 26..35 -> high.mix(look, (tick - 26) / 10f)
                in 36..43 -> look.mix(REST, (tick - 36) / 8f)
                else -> REST
            }
        }

        fun offer(tick: Int, start: OriginSantaPose): OriginSantaPose = when (tick) {
            in 0..10 -> start.mix(POINT, tick / 11f)
            in 11..18 -> POINT
            in 19..30 -> POINT.mix(OFFER, (tick - 19) / 12f)
            in 31..36 -> OFFER.mix(BOW, (tick - 31) / 6f)
            in 37..40 -> BOW
            in 41..48 -> BOW.mix(OFFER, (tick - 41) / 8f)
            in 49..58 -> OFFER.mix(REST, (tick - 49) / 10f)
            else -> REST
        }
    }
}
