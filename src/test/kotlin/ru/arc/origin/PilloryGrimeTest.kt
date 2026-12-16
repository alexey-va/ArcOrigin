package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class PilloryGrimeTest : StringSpec({
    val still = PilloryPose(0f, 0f, 0f, crouching = false, seated = false)
    val texel = .9375 / 16

    "manure alone covers the outfit down to both boots and leaves the eyes clear" {
        PilloryThrow.MANURE.stainLimit() shouldBe 12
        PilloryThrow.TOMATO.stainLimit() shouldBe 6
        for (kind in PilloryKind.entries) {
            val mud = (0 until PilloryThrow.MANURE.stainLimit()).map { originPilloryStain(kind, PilloryThrow.MANURE, it) }
            val red = (0 until PilloryThrow.TOMATO.stainLimit()).map { originPilloryStain(kind, PilloryThrow.TOMATO, it) }
            ((mud + red).sumOf { it.worn.size + it.fixed.size } <= 64) shouldBe true
            for (leg in listOf(PillorySurface.LEFT_LEG, PillorySurface.RIGHT_LEG)) {
                val sole = mud.filter { it.surface == leg }.flatMap { it.worn }.maxOf { it.size.y / 2 - it.center.y }
                if (kind == PilloryKind.HANGING) (sole > 13 * texel) shouldBe true
                else (sole < 12 * texel) shouldBe true
            }
            for (armoured in listOf(false, true)) {
                val pose = still.copy(helmet = armoured, chestplate = armoured)
                // Sample the vanilla skin grid in each limb's local space, counting overlaps only once.
                fun covered(surface: PillorySurface, columns: IntRange, rows: IntRange, depth: Double): Int {
                    val pieces = mud.filter { it.surface == surface }.flatMap { it.worn }
                    val z = depth * texel - pose.on(surface, PilloryThrow.MANURE).center.z
                    return columns.sumOf { col -> rows.count { row ->
                        pieces.any { p ->
                            abs((col + .5) * texel - p.center.x) <= p.size.x / 2 &&
                                abs((row + .5) * texel - p.center.y) <= p.size.y / 2 &&
                                abs(z - p.center.z) <= p.size.z / 2
                        }
                    } }
                }
                val coat = if (armoured) 3.0 else 2.0
                val head = if (armoured) 5.0 else 4.0
                (covered(PillorySurface.SHIRT, -4..3, -12..-1, coat) >= 64) shouldBe true
                (covered(PillorySurface.BACK, -4..3, -12..-1, -coat) >= 64) shouldBe true
                (covered(PillorySurface.FACE, -4..3, 0..7, head) >= 32) shouldBe true
                covered(PillorySurface.FACE, -3..2, 3..3, head) shouldBe 0
                (covered(PillorySurface.HAIR, -4..3, 0..7, -head) >= 32) shouldBe true
                val stocks = kind == PilloryKind.STOCKS
                val sleeve = if (stocks) PillorySurface.FOREARM else PillorySurface.SLEEVE
                for (arm in listOf(-8..-5, 4..7))
                    (covered(sleeve, arm, -10..1, if (stocks) 2.0 else coat) >= 32) shouldBe true
                if (stocks) for (p in mud.filter { it.surface == sleeve }.flatMap { it.worn }) {
                    // The cuff face is at z = .1705. The forearm must remain behind it.
                    (pose.on(sleeve).center.z + p.center.z + p.size.z / 2 < .1705) shouldBe true
                }
                for (leg in listOf(PillorySurface.LEFT_LEG, PillorySurface.RIGHT_LEG)) {
                    (covered(leg, -2..1, -8..-1, if (armoured) 2.5 else 2.0) >= 20) shouldBe true
                    (covered(leg, -2..1, -12..-9, coat) >= 8) shouldBe true
                }
            }
        }
    }

    "seated legs spread forward from separate hips and crouching shifts both hips back" {
        for (leg in listOf(PillorySurface.LEFT_LEG, PillorySurface.RIGHT_LEG)) {
            val hip = still.on(leg).center
            val seated = still.copy(seated = true).on(leg)
            seated.center shouldBe hip
            val foot = seated.rotation.transform(Vector3f(0f, -12 * texel.toFloat(), 0f))
            (foot.z > .64f && foot.x * hip.x > .02 && foot.y in -.13f..-.07f) shouldBe true
            val crouched = still.copy(crouching = true).on(leg)
            (abs(crouched.center.z + 4 * texel) < 1e-6) shouldBe true
            (abs(crouched.center.y - hip.y + .125) < 1e-6) shouldBe true
            val turned = still.copy(bodyYaw = 90f, seated = true).on(leg)
            (abs(turned.center.z - hip.x) < 1e-6) shouldBe true
            (turned.rotation.transform(Vector3f(0f, -1f, 0f)).x < -.9f) shouldBe true
            still.copy(headYaw = 80f, pitch = -35f).on(leg) shouldBe still.on(leg)
        }
    }
})
