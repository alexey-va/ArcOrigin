package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs

class OriginDiningGesturesTest : StringSpec({
    val feet = JobPoint(-53.5, 72.0, 57.5)
    val idle = ScribePose(feet, .0, feet.offset(dy = 1.65, dz = 1.0))
    fun frame(id: Int, variant: Int, t: Int) = diningGesture(id, variant, idle, t)
    fun ArtisanFrame.part(key: String) = parts.single { it.key == "gesture-$key" }
    fun JobPart.local(y: Double): JobPoint {
        val v = rotation().transform(Vector3f(.0f, y.toFloat(), .0f))
        return at.offset(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
    }

    "six different interludes return to the exact idle pose without a hand jump or a stranded prop" {
        val silhouettes = mutableSetOf<Set<String>>()
        for (id in listOf(405, 439, 411)) for (variant in 0..1) {
            val frames = (0..64).map { frame(id, variant, it) }
            frames.first() shouldBe ArtisanFrame(idle, emptyList())
            frames.last() shouldBe frames.first()
            silhouettes.add(frames[32].parts.map { it.key }.toSet()) shouldBe true
            for ((before, after) in frames.zipWithNext()) {
                after.pose.feet shouldBe feet
                check(after.parts.size <= 5 && after.parts.distinctBy { it.key }.size == after.parts.size)
                check(after.parts.all { it.block && it.width > .0 && it.height > .0 && it.target == null && it.item == null })
                check((before.pose.right ?: scribeRestHand(idle, true)).near(after.pose.right ?: scribeRestHand(idle, true), .12))
                check((before.pose.left ?: scribeRestHand(idle, false)).near(after.pose.left ?: scribeRestHand(idle, false), .12))
                for (part in after.parts) {
                    val old = before.parts.firstOrNull { it.key == part.key } ?: continue
                    check(part.at.near(old.at, .14)) { "$id/$variant jumped at ${part.key}" }
                }
            }
        }
    }

    "Remi keeps the stopper pinched until it seats, and the other gesture touches the brow above the eyes" {
        val sealed = frame(405, 0, 17)
        val open = frame(405, 0, 36)
        frame(405, 0, 47).part("cork").at shouldBe sealed.part("cork").at
        check(open.part("cork").at.y > sealed.part("cork").at.y + .12)
        for (t in 17..47) {
            val f = frame(405, 0, t)
            val stopper = f.part("cork")
            check(f.pose.right!!.x + .0945 in stopper.at.x - stopper.width / 2..stopper.at.x + stopper.width / 2)
            check(f.part("bottle").at.near(f.pose.left!!, .107))
        }
        for (t in 22..44) {
            val f = frame(405, 1, t)
            val face = scribeActorFrame(405, f.pose)
            val head = face.single { it.key == "head" }
            val brow = face.single { it.key == "brow" }
            val towel = f.part("linen")
            check(abs(towel.at.z - towel.depth / 2 - head.at.z - head.depth / 2) < .00001)
            check(towel.at.y - towel.height / 2 > brow.at.y + brow.height / 2)
            check(abs(towel.at.z + towel.depth / 2 - f.pose.right!!.z + .0955) < .00001)
        }
        check(abs(frame(405, 1, 31).part("linen").at.x - frame(405, 1, 22).part("linen").at.x) > .16)
    }

    "Mateo shakes one rigid vessel with both hands and catches the spinning plate on the same rim" {
        val angles = (16..48).map { t ->
            val f = frame(439, 0, t)
            val shaker = f.part("shaker")
            check(shaker.local(-.180).near(f.pose.left!!, .00001))
            check(shaker.local(.264).near(f.pose.right!!, .00001))
            shaker.pitch
        }
        check(angles.max() - angles.min() > .36)
        for (t in 20..46) {
            val f = frame(439, 1, t)
            val foot = f.part("foot")
            check(foot.local(-foot.height / 2).near(f.pose.right!!.offset(dy = .090), .00001))
            if (t == 20 || t == 46) {
                val rim = f.part("saucer")
                check(abs(f.pose.left!!.x - .0945 - rim.at.x - rim.width / 2) < .00001)
            }
        }
        frame(439, 1, 46).part("saucer").yaw shouldBe 4 * PI
    }

    "Jasper seasons two sides of the soup, then in a separate cycle fans three leaves from their common stem" {
        val landings = listOf(21, 35).map { start ->
            val tip = frame(411, 0, start).part("perforated")
            val salt = (start..start + 6).map { frame(411, 0, it).part("salt") }
            check(tip.local(tip.height / 2).near(salt.first().at, .00001))
            salt.zipWithNext().all { (a, b) -> b.at.y < a.at.y } shouldBe true
            val soup = frame(411, 0, start + 6).part("soup")
            val grain = salt.last()
            check(abs(soup.at.y + soup.height / 2 - grain.at.y + grain.height / 2) < .00001)
            check(abs(grain.at.x - soup.at.x) < soup.width / 2 && abs(grain.at.z - soup.at.z) < soup.depth / 2)
            grain.at.x
        }
        check(abs(landings[0] - landings[1]) > .05)
        for (t in 16..46) {
            val f = frame(411, 1, t)
            val stem = f.part("stalks").at
            check(stem.near(f.pose.right!!, .087) && stem.near(f.pose.left!!, .133))
            for (i in -1..1) {
                val leaf = f.part("mint-$i")
                check(leaf.local(-leaf.height / 2).near(stem.offset(dy = .115), .00001))
            }
        }
        check(frame(411, 1, 29).part("mint-0").at.y > frame(411, 1, 17).part("mint-0").at.y + .17)
    }
})
