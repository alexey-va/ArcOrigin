package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class OriginClerkSequenceTest : StringSpec({
    val home = JobPoint(48.5, 72.0, 19.213)
    val scene = OriginClerkSequence(home, GUILD_TABLE)
    fun ArtisanFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.local(x: Double, y: Double, z: Double): JobPoint {
        val p = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(p.x.toDouble(), p.y.toDouble(), p.z.toDouble())
    }

    "the same folder and stamp return to rest with continuous hands and no targets or unsupported props" {
        val start = scene.frame(0)
        start.pose.feet shouldBe home
        scene.frame(scene.duration) shouldBe start
        var previous = start
        for (t in 1..scene.duration) {
            val f = scene.frame(t)
            check(f.parts.map { it.key }.distinct().size == f.parts.size)
            check(f.pose.feet.near(previous.pose.feet, .033)) { "foot jump at $t" }
            check(f.pose.right!!.near(previous.pose.right!!, .101)) { "right hand jump at $t" }
            check(f.pose.left!!.near(previous.pose.left!!, .101)) { "left hand jump at $t" }
            for (p in f.parts) {
                check(p.block && p.target == null && p.glow == null)
                previous.parts.find { it.key == p.key }?.let {
                    check(p.at.near(it.at, .075)) { "${p.key} jump at $t" }
                }
                for (y in listOf(-.5, .5)) for (z in listOf(-.5, .5)) {
                    val edge = p.local(.0, y * p.height, z * p.depth)
                    check(edge.y >= GUILD_TABLE.y - .00001) { "${p.key} crosses the table at $t" }
                    check(abs(edge.z - GUILD_TABLE.z) <= .557 && abs(edge.x - GUILD_TABLE.x) + p.width / 2 <= .557)
                }
            }
            previous = f
        }
    }

    "the die taps the ink twice, meets the paper at the sound cue and leaves the imprint on that exact spot" {
        for (t in 60..124) {
            val f = scene.frame(t)
            val handle = f.part("handle")
            check(f.pose.right!!.near(handle.at, .033)) { "dropped the handle at $t" }
            val die = f.part("die")
            val bottom = die.local(.0, -die.height / 2, .0)
            val paper = f.part("waybill")
            val sheet = paper.local(-.160, paper.height / 2, .0)
            val pad = f.part("inkpad")
            check(bottom.near(pad.local(.0, pad.height / 2, .0), .00001) == (t in listOf(60, 66, 76, 124)))
            check(bottom.near(sheet, .00001) == (t in 96..100)) { "press mistimed at $t" }
            if (t in listOf(66, 76, 96, 124)) check(scene.cues.single { it.tick == t }.at.near(bottom, .00001))
            check(f.parts.any { it.key == "seal" } == (t >= 102))
        }
        val atPress = scene.cues.single { it.tick == 96 }.at
        val seal = scene.frame(102).part("seal")
        seal.local(.0, -seal.height / 2, .0).near(atPress, .00001) shouldBe true
    }

    "two hands raise the stamped sheet towards the aisle and lower it with the mark still attached" {
        for (t in 138..180) {
            val frame = scene.frame(t)
            val back = frame.part("back")
            val page = frame.part("waybill")
            val seal = frame.part("seal")
            check(frame.pose.right!!.near(back.local(-back.width / 2, back.height / 2, -.039), .107))
            check(frame.pose.left!!.near(back.local(back.width / 2, back.height / 2, -.027), .107))
            check(seal.local(.0, -seal.height / 2, .0).near(page.local(-.160, page.height / 2, .0), .00001))
            if (t in 152..166) {
                check(page.pitch > 1.0 && seal.at.y > GUILD_TABLE.y + .20)
                check(frame.pose.right.x + .095 < seal.at.x - seal.width / 2)
            }
        }
        scene.frame(214).parts shouldBe scene.frame(0).parts
    }

    "from the guild aisle the stamp clears the face and the open spine leaves the imprint visible" {
        for (t in 88..110) {
            val f = scene.frame(t)
            val head = scribeActorFrame(OriginMaster.CHRIS.npcId, f.pose).single { it.key == "head" }
            val knob = f.part("knob")
            check(knob.at.x + knob.width / 2 < head.at.x - .10) { "stamp covers the face at $t" }
        }
        val viewer = JobPoint(48.5, 73.62, 21.9)
        val f = scene.frame(124)
        val spine = f.part("spine")
        val seal = f.part("seal").at
        val ray = viewer - seal
        val atSpine = (spine.at.z - spine.depth / 2 - seal.z) / ray.z
        check(seal.y + atSpine * ray.y > spine.at.y + spine.height / 2)
    }

    "moving and turning the desk also turns both grips, the die and all contact cues" {
        val anchor = JobPoint(2.5, 77.0, 1.5)
        fun JobPoint.turn() = anchor.offset(z - GUILD_TABLE.z, y - GUILD_TABLE.y, GUILD_TABLE.x - x)
        val rotated = OriginClerkSequence(home.turn(), anchor)
        for (t in listOf(0, 38, 68, 96, 158, 194, 240)) {
            val original = scene.frame(t)
            val copy = rotated.frame(t)
            check(original.pose.left!!.turn().near(copy.pose.left!!, .00001))
            check(original.pose.right!!.turn().near(copy.pose.right!!, .00001))
            for (p in original.parts) {
                val edge = p.local(p.width / 2, p.height / 2, p.depth / 2)
                check(edge.turn().near(copy.part(p.key).local(p.width / 2, p.height / 2, p.depth / 2), .00001))
            }
        }
        scene.cues.zip(rotated.cues).forEach { (a, b) -> check(a.tick == b.tick && a.at.turn().near(b.at, .00001)) }
    }
})
