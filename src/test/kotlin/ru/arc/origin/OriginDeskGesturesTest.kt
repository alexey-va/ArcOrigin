package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class OriginDeskGesturesTest : StringSpec({
    val idle = ScribePose(JobPoint(.0, .0, .0), .0, JobPoint(.0, 1.62, 1.40))
    val desks = listOf(393, 402, 399)
    fun frame(id: Int, variant: Int, tick: Int) = deskGesture(id, variant, idle, tick)
    fun ScribePose.grip(side: Boolean) = (if (side) right else left) ?: scribeRestHand(this, side)
    fun ArtisanFrame.part(name: String) = parts.single { it.key == "gesture-$name" }
    fun JobPart.edge(x: Double, y: Double, z: Double): JobPoint {
        val offset = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble())
    }

    "all six gestures settle on both ends and keep hands and props continuous" {
        for (id in desks) for (variant in 0..1) {
            var before = frame(id, variant, 0)
            before shouldBe ArtisanFrame(idle, emptyList())
            for (t in 1..64) {
                val f = frame(id, variant, t)
                val step = "$id/$variant at $t"
                f.pose.feet shouldBe idle.feet
                check(f.parts.size <= 5 && f.parts.distinctBy { it.key }.size == f.parts.size)
                for (right in listOf(true, false)) {
                    check(f.pose.grip(right).near(before.pose.grip(right), .11)) { "hand jump $step" }
                }
                for (p in f.parts) {
                    check(p.block && p.width > .0 && p.height > .0 && p.target == null && p.glow == null)
                    before.parts.find { it.key == p.key }?.let {
                        check(it.at.near(p.at, .12)) { "${p.key} jump $step" }
                    }
                }
                before = f
            }
            before shouldBe ArtisanFrame(idle, emptyList())
        }
    }

    "Chris holds both map rollers while following the route and wrapping it back up" {
        fun map(t: Int) = frame(393, 0, t)
        for (t in 14..50) {
            val f = map(t)
            check(f.part("origin").at.near(checkNotNull(f.pose.right), .00001))
            check(f.part("destination").at.near(checkNotNull(f.pose.left), .00001))
        }
        check(map(24).part("route").width > 3 * map(14).part("route").width)
        check(map(38).pose.look.x > map(23).pose.look.x + .40)
        map(50).part("route").width shouldBe map(14).part("route").width
    }

    "the ribbon follows the spool on two pulls and stays on the parcel after the tuck" {
        fun box(t: Int) = frame(393, 1, t)
        for (t in 21..41) {
            val f = box(t)
            val strip = f.part("ribbon")
            val parcel = f.part("parcel")
            val roll = f.part("roll")
            check(abs(parcel.at.y - parcel.height / 2 - checkNotNull(f.pose.left).y - .09) < .00001)
            check(strip.edge(.0, -strip.height / 2, .0).near(roll.edge(.0, .0, -roll.depth / 2), .005))
        }
        box(29).part("ribbon").height shouldBe box(33).part("ribbon").height
        check(box(41).part("ribbon").height > box(33).part("ribbon").height)
        box(49).part("ribbon").height shouldBe box(49).part("parcel").height
    }

    "Iris shades her eyes and turns the amethyst in its socket" {
        val first = frame(402, 0, 25)
        val last = frame(402, 0, 39)
        for (f in listOf(first, last)) {
            check(checkNotNull(f.pose.left).y > 1.73)
            check(f.part("crystal").at.y > 1.58)
            check(f.part("socket").at.near(checkNotNull(f.pose.right), .091))
            check(f.part("glint").at.near(f.part("crystal").at, .11))
        }
        check(last.part("crystal").yaw - first.part("crystal").yaw > 1.35)
        check(last.part("glint").at.y > first.part("glint").at.y + .035)
    }

    "the nib makes three passes on the stone and clears it on every return" {
        for (t in 16..47) {
            val f = frame(402, 1, t)
            val nib = f.part("nib")
            val stone = f.part("stone")
            val corner = nib.edge(.0, -nib.height / 2, nib.depth / 2)
            val gap = corner.y - stone.at.y - stone.height / 2
            check(abs(corner.x - stone.at.x) < stone.width / 2 && abs(corner.z - stone.at.z) < stone.depth / 2)
            if (t in 23..25 || t in 33..35 || t in 43..46) check(gap > .01) { "nib dragged back at $t" }
            else check(abs(gap) < .00001) { "missed cut at $t" }
        }
    }

    "Kaspar raises the loupe and brings a separate emerald into focus beyond the lens" {
        val start = frame(399, 0, 16)
        val focused = frame(399, 0, 33)
        val lens = focused.part("lens").at
        val emerald = focused.part("emerald").at
        check(lens.y > start.part("lens").at.y + .20)
        check(!start.part("lens").at.near(start.part("emerald").at, .36))
        check(emerald.z > lens.z + .10 && emerald.near(lens, .23))
        check(focused.pose.look.near(emerald, .00001))
    }

    "Kaspar turns the hourglass by both caps before the sand changes ends" {
        fun glass(t: Int) = frame(399, 1, t)
        for (t in 15..49) {
            val f = glass(t)
            check(f.part("crown").at.near(checkNotNull(f.pose.right), .18))
            check(f.part("foot").at.near(checkNotNull(f.pose.left), .18))
            check(abs(f.part("top-sand").height + f.part("base-sand").height - .152) < .00001)
        }
        check(glass(16).part("crown").at.y > glass(16).part("foot").at.y)
        check(glass(32).part("crown").at.y < glass(32).part("foot").at.y)
        glass(16).part("base-sand").height shouldBe glass(32).part("base-sand").height
        check(glass(48).part("top-sand").height > 4 * glass(48).part("base-sand").height)
    }

    "each held object is local to the desk actor even after a quarter turn" {
        val anchor = JobPoint(46.0, 78.0, -37.42)
        fun JobPoint.turn() = anchor.offset(z, y, -x)
        val turned = ScribePose(anchor, -90.0, idle.look.turn())
        for (id in desks) for (variant in 0..1) for (t in listOf(10, 24, 39, 51)) {
            val original = frame(id, variant, t)
            val copy = deskGesture(id, variant, turned, t)
            for (p in original.parts) {
                val other = copy.parts.single { it.key == p.key }
                val corner = p.edge(p.width / 2, p.height / 2, p.depth / 2)
                check(corner.turn().near(other.edge(p.width / 2, p.height / 2, p.depth / 2), .00001))
            }
        }
    }
})
