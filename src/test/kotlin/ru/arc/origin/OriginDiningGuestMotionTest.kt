package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.config.Config
import ru.arc.paper.display.PacketDisplayPoseGroup
import ru.arc.paper.display.PaperPacketDisplays
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginDiningGuestMotionTest : StringSpec({
    val config = OriginDiningLifeConfig.load(Config(Path.of("src/main/resources"), "modules/origin-dining.yml"))
    val stack: () -> ItemStack = { error("The animation must not query or create items on each frame") }
    fun rig(id: Int, yaw: Float = 0f, covered: Boolean = true): DiningGuestRig {
        val style = config.guests.getValue(id)
        return DiningGuestRig(id, OriginDiningPoint(-15.5, 70.0, 40.5, yaw), config,
            stack, if (style.hat != null) stack else null, if (style.tankard) stack else null, stack, covered)
    }

    "the eleven seated identities are unique and the four hand-held tankards leave meal displays alone" {
        config.guestRange shouldBe 15.0
        config.guests.keys shouldBe setOf(407, 408, 416, 417, 418, 419, 420, 433, 434, 435, 436)
        config.guests.values.map { it.uuid }.toSet().size shouldBe 11
        config.guests.filterValues { it.tankard }.keys shouldBe setOf(407, 408, 417, 420)
        config.fork.item shouldBe "arc:npc/dinner_fork"
        config.fork.scale shouldBe .4f
        OriginDiningLifeConfig().guestRange shouldBe .0
    }

    "hands and props move together without sharing a pose across sides, heads or actors" {
        val displays = mockk<PaperPacketDisplays>()
        every { displays.createPoseGroup() } answers { mockk<PacketDisplayPoseGroup>() }
        val actor = OriginFigurePoses(displays)
        val next = OriginFigurePoses(displays)
        val right = requireNotNull(actor.part("right-hand"))
        val left = requireNotNull(actor.part("left-hand"))
        val head = requireNotNull(actor.part("head"))
        check(left !== right && right !== head && left !== head)
        check(next.part("right-hand") !== right && next.part("left-hand") !== left && next.part("head") !== head)
        check(actor.part("left-boot") == null && actor.part("hammer-face") == null)
        for (key in listOf("fork", "bite", "napkin", "hem", "held-right", "hammer")) check(actor.part(key) === right)
        for (key in listOf("mug", "held-left")) check(actor.part(key) === left)
        check(actor.part("hat") === head)
        for (guest in listOf(rig(407), rig(416), rig(435))) {
            for (motion in DiningMotion.entries) for (tick in 0..64) {
                val frame = guest.frame(motion, tick, plate = guest.ahead.offset(dy = -.52), dish = "egg")
                val parts = frame.mapNotNull { actor.part(it.key) }
                check(parts.count { it === right } in 4..6 && parts.count { it === left } in 4..5)
                check(parts.count { it === head } == 2)
            }
        }
    }

    "all gestures return to the same seat without an extra target, a full-bright limb or a sliding boot" {
        for (actor in listOf(rig(407, -90f, false), rig(416), rig(435, 180f))) {
            val rest = actor.frame(DiningMotion.REST, 0)
            val plate = actor.ahead.offset(dy = -.52)
            fun legs(frame: List<JobPart>) = frame.filter {
                it.key.endsWith("-boot") || it.key.endsWith("-shin") || it.key.endsWith("-thigh")
            }
            legs(rest).size shouldBe if (actor.solidTable) 2 else 6
            val offset = actor.ahead - actor.eyes
            for (motion in DiningMotion.entries) {
                for (tick in 0..64) {
                    val frame = actor.frame(motion, tick, plate = plate, dish = "egg")
                    check(frame.map { it.key }.distinct().size == frame.size)
                    check(frame.all { it.target == null && it.worldLight && it.brightness == null &&
                        it.at.dot(it.at).isFinite() && it.rotation().isFinite && it.width > .0 && it.height > .0 })
                    check(legs(frame) == legs(rest))
                    if (tick == 0 || tick == 64) {
                        check(rest.size == frame.size)
                        rest.zip(frame).forEach { (a, b) ->
                            check(a.key == b.key && a.at.near(b.at, 1e-6)) { "$motion $tick ${a.key}" }
                        }
                    }
                    val head = frame.single { it.key == "head" }
                    val hat = frame.single { it.key == "hat" }
                    val h = requireNotNull(actor.style.hat)
                    check(hat.item === stack && hat.at.near(head.localPoint(.0, h.up, h.forward), 1e-6))
                    check(hat.yaw == head.yaw && hat.pitch == head.pitch)
                }
            }
            val talking = actor.frame(DiningMotion.TELL, 27, actor.eyes.offset(offset.z, .0, -offset.x), 21.0)
            check(legs(rest) == legs(talking))
            check(!rest.single { it.key == "right-hand" }.at.near(talking.single { it.key == "right-hand" }.at, .21))
        }
    }

    "the fork strikes the meal and reaches the lips whichever way the stair faces" {
        for (yaw in listOf(-90f, 0f, 90f, 180f)) for (distance in listOf(1.0, 1.15, 1.3)) {
            val actor = rig(435, yaw)
            val plate = OriginDiningLayout.centeredDishPoint(actor.seat, distance, 1.0)
            val surface = JobPoint(plate.x, plate.y, plate.z)
            val heading = actor.heading
            for ((dish, color) in mapOf("egg" to Material.YELLOW_CONCRETE, "fish" to Material.ORANGE_TERRACOTTA,
                "steak" to Material.RED_TERRACOTTA)) {
                for (t in 1 until 64) {
                    val frame = actor.frame(DiningMotion.BITE, t, plate = surface, dish = dish)
                    val fork = frame.single { it.key == "fork" }
                    val fist = frame.single { it.key == "right-hand" }
                    val head = frame.single { it.key == "head" }
                    check(fork.item === stack && fork.ground && fork.at == fist.at)
                    val end = fork.localPoint(.0, fork.width * 10 / 16, .0)
                    if (t == 18) {
                        val point = surface.offset(-.14 * sin(heading) - .15 * cos(heading),
                            if (dish == "fish") .093 else .147, -.14 * cos(heading) + .15 * sin(heading))
                        check(end.near(point, 1e-5))
                    }
                    if (t == 36) check(end.near(head.localPoint(.0, -.14, .292), .015))
                    val bite = frame.singleOrNull { it.key == "bite" }
                    check((bite != null) == (t in 17..38))
                    if (bite != null) check(bite.material == color && end.near(bite.at, .0101))
                    // An axis separating the head cube from the fist also catches the near-plate wrist collision.
                    val r = head.rotation().invert()
                    val local = fist.at - head.at
                    val delta = r.transform(org.joml.Vector3f(local.x.toFloat(), local.y.toFloat(), local.z.toFloat()))
                    val m = r.mul(fist.rotation()).get(org.joml.Matrix3f())
                    val clear = (0..2).any { a ->
                        abs(delta[a]) > .25 + abs(m[0, a]) * fist.width / 2 +
                            abs(m[1, a]) * fist.height / 2 + abs(m[2, a]) * fist.depth / 2
                    }
                    check(clear) { "Fist covers face, $yaw $distance $dish $t" }
                }
            }
        }
    }

    "the mug handle stays in the left hand and the near rim pivots at the mouth" {
        for (yaw in listOf(-90f, 0f, 90f, 180f)) for (t in 0..64) {
            val actor = rig(417, yaw)
            val frame = actor.frame(DiningMotion.SIP, t)
            val mug = frame.single { it.key == "mug" }
            val pixel = mug.width * 1.38 / 16
            val lift = config.mug.lift
            check(mug.ground && mug.item === stack)
            check(mug.localPoint(.0, 2.85 * pixel - lift, 3.72 * pixel).near(frame.single { it.key == "left-hand" }.at, 1e-6))
            if (t in 26..43) check(mug.localPoint(2 * pixel, 5 * pixel - lift, .0)
                .near(frame.single { it.key == "head" }.localPoint(.0, -.140, .292), 1e-5))
        }
    }

    "a side throw can hit the leaning head and each foam piece follows its angle" {
        val rig = rig(416)
        val plate = JobPoint(-15.5, 71.0, 41.5)
        val head = rig.frame(DiningMotion.BITE, 18, plate = plate, dish = "steak").single { it.key == "head" }
        val ray = org.bukkit.util.Vector(1.0, .0, .0)
        val from = org.bukkit.util.Vector(head.at.x - 3.0, head.at.y, head.at.z)
        val bounds = head.dinerHeadBounds(.12)
        checkNotNull(bounds.rayTrace(from, ray, 4.0))
        check(bounds.rayTrace(from, ray, 2.0) == null)
        check(!bounds.contains(head.at.x, head.at.y + .5, head.at.z))
        val cap = FairTavernModel.seatedFoam(head)
        check(cap.size == FairTavernModel.foam.size && cap.isNotEmpty())
        cap.zip(FairTavernModel.foam).forEach { (p, source) ->
            check(p.at.near(head.localPoint(source.at.x, source.at.y - .18, source.at.z), 1e-6))
            check(p.rotation() == head.rotation())
        }
    }

    "short and long cues settle exactly at the last key without wrapping" {
        for (duration in listOf(28, 36, 44, 64, 82)) {
            val cue = DiningCue(DiningMotion.TELL, 48, duration)
            cue.key(42) shouldBe 0
            cue.key(48 + duration / 2) shouldBe 32
            cue.key(48 + duration + 2) shouldBe 64
        }
    }
})
