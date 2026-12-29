package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginSantaReturnTest : FreeSpec({
    val actor = OriginPlazaProp("arc_frost:ded_moroz", -25.1, 67.53125, 8.74, 60f, 1.0625f, 1.0625f, false)
    val rest = OriginSantaPose.REST
    val release = OriginSantaPose.RELEASE_TICK
    val end = OriginSantaPose.THROW_TICKS

    fun shoulder(pose: OriginSantaPose, prop: OriginPlazaProp): JobPoint {
        val coat = pose.transform(SantaPart.COAT, prop)
        val p = Vector3f(SantaPart.RIGHT.pivot).mul(coat.scale).rotate(coat.leftRotation).add(coat.translation)
        return JobPoint(prop.x + p.x, prop.y + p.y, prop.z + p.z)
    }

    "the ball touches the moving mitten at a fixed world radius, including its baked tilt" {
        for ((yaw, scale) in listOf(60f to actor.scale, 0f to .8f, -90f to 1.5f)) {
            val prop = actor.copy(yaw = yaw, scale = scale, scaleX = scale, scaleY = scale)
            for (tick in 0..end) {
                val pose = rest.throwing(tick, rest)
                val center = pose.snowballCenter(prop)
                val inward = shoulder(pose, prop) - center
                val contact = checkNotNull(pose.hitDistance(prop, center, inward, .13))
                (abs(contact - .12) < .00001) shouldBe true
                pose.hitDistance(prop, center, inward, .119) shouldBe null
            }
        }
    }

    "at release the entire arm points towards the visitor with Santa turned on the stage" {
        for ((yaw, pitch) in listOf(-45.0 to 10.0, .0 to .0, 40.0 to -12.0)) {
            val angle = Math.toRadians(actor.yaw - yaw)
            val tilt = Math.toRadians(pitch)
            val direction = JobPoint(sin(angle) * cos(tilt), sin(tilt), -cos(angle) * cos(tilt))
            val neck = JobPoint(actor.x, actor.y + SantaPart.HEAD.pivot.y * actor.scale, actor.z)
            val eye = neck.offset(direction.x * 4, direction.y * 4, direction.z * 4)
            val look = checkNotNull(OriginSantaPose.look(actor, eye))
            val pose = rest.throwing(release, look)
            val arm = pose.snowballCenter(actor) - shoulder(pose, actor)
            arm.near(direction * ((18.42 - 8.55) / 16 * actor.scale + .12), .00001) shouldBe true
        }
    }

    "the throw winds up, follows through and returns to the current wave or bow with feet planted" {
        val look = checkNotNull(OriginSantaPose.look(actor, JobPoint(-21.93, 68.62, 7.83)))
        val gestures = listOf<(Int) -> OriginSantaPose>(
            { rest },
            { OriginSantaPose.wave(it + 2, look).recoil(it + 6L, PilloryThrow.MANURE) },
            { OriginSantaPose.offer(it + 12, rest) },
        )
        for (gesture in gestures) {
            val poses = (0..end).map { gesture(it).throwing(it, look) }
            poses.first() shouldBe gesture(0)
            poses.last() shouldBe gesture(end)
            (poses.take(release).maxOf { it.armLift } > 160f) shouldBe true
            (poses[release - 1].armLift > poses[release].armLift) shouldBe true
            (poses[release].armLift > poses[release + 1].armLift) shouldBe true
            for ((before, after) in poses.zipWithNext()) {
                (abs(before.armLift - after.armLift) < 36f) shouldBe true
                (abs(before.bodyYaw - after.bodyYaw) < 16f) shouldBe true
                after.transform(SantaPart.BASE, actor) shouldBe rest.transform(SantaPart.BASE, actor)
            }
        }
    }
})
