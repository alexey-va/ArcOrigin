package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import ru.arc.config.Config
import java.nio.file.Files
import kotlin.math.abs

class OriginRestaurantSequenceTest : StringSpec({
    val file = Files.createTempFile("origin-restaurant", ".yml")
    val config = try {
        OriginRestaurantSequence::class.java.getResourceAsStream("/modules/origin-dining.yml")!!.use { Files.write(file, it.readBytes()) }
        OriginDiningLifeConfig.load(Config(file.parent, file.fileName.toString()))
    } finally {
        Files.deleteIfExists(file)
    }
    val stand = JobPoint(-53.5, 72.0, 57.5)
    val bar = config.bars.single { it.actorId == 439 }
    val station = bar.station
    val bench = JobPoint(station.x, station.y, station.z)
    val scene = OriginRestaurantSequence(stand, bench, config)
    val frames = (0..scene.duration).map(scene::frame)
    fun ArtisanFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.local(x: Double, y: Double, z: Double): JobPoint {
        val p = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(p.x.toDouble(), p.y.toDouble(), p.z.toDouble())
    }

    // Measured GROUND transforms of restaurant_mug_empty and restaurant_pouring_bottle at scale .65.
    val pixel = .65 * 1.38 / 16
    val lift = .20475
    val mouth = .2998125

    "one mug comes off the ledge, slides on the carpet and is left exactly where the waiter takes over" {
        bench shouldBe JobPoint(-52.5, 73.0625, 56.5)
        bar.atMateoCounter(stand) shouldBe true
        bar.atMateoCounter(stand.offset(.29, .0, .0)) shouldBe false
        val first = frames.first()
        val last = frames.last()
        first.pose.feet shouldBe stand
        last.pose shouldBe first.pose
        last.part("bottle") shouldBe first.part("bottle")
        val ledge = first.part("ledge")
        for (key in listOf("mug", "bottle")) {
            val item = first.part(key)
            item.ground shouldBe true
            check(abs(item.at.y - lift - ledge.at.y - ledge.height / 2) < .00001)
            check(abs(item.at.z - ledge.at.z) + pixel * (if (key == "mug") 2.0 else 1.5) <= ledge.depth / 2)
        }
        for (t in 17..28) {
            val cloth = frames[t].part("cloth")
            check(abs(cloth.at.y - cloth.height / 2 - bench.y) < .00001)
            frames[t].pose.right!!.near(cloth.at.offset(dy = .098), .00001) shouldBe true
        }
        for (t in 56..scene.duration) check(abs(frames[t].part("mug").at.y - lift - bench.y) < .00001)
        check(frames[98].part("mug").at.x < bench.x - .18)
        for (t in 110..scene.duration) {
            frames[t].part("mug").at.near(bench.offset(dy = config.mug.lift.toDouble()), .00001) shouldBe true
            frames[t].part("foam").at.near(last.part("foam").at, .00001) shouldBe true
        }
        last.parts.none { it.key in setOf("cloth", "hem", "stream") } shouldBe true
    }

    "the wrist rolls around the physical neck and the falling stream fills only the inner square" {
        var level = bench.y + pixel
        for ((t, frame) in frames.withIndex()) {
            val bottle = frame.part("bottle")
            val mug = frame.part("mug")
            if (t in 32..121) {
                val belly = bottle.local(.0, 2.5 * pixel - lift, .0)
                check(frame.pose.left!!.near(belly, .00001)) { "left grip lost at $t" }
            }
            if (t in 38..110) {
                // Handle element spans local model Z=4..5, facing +Z after the renderer's Y half-turn.
                val handle = mug.local(.0, 2.85 * pixel - lift, 3.5 * pixel)
                check(frame.pose.right!!.near(handle, .00001)) { "right grip lost at $t" }
            }
            val ale = frame.parts.singleOrNull { it.key == "ale" }
            val foam = frame.parts.singleOrNull { it.key == "foam" }
            val stream = frame.parts.singleOrNull { it.key == "stream" }
            (stream != null) shouldBe (t in 67..91)
            (ale != null) shouldBe (t > 70)
            (foam != null) shouldBe (t > 78)
            if (ale != null) {
                check(abs(ale.at.y - ale.height / 2 - bench.y - pixel) < .00001)
                check(ale.width < 3 * pixel && ale.depth < 3 * pixel)
                val top = foam ?: ale
                val next = top.at.y + top.height / 2
                check(next >= level - .00001 && next <= bench.y + 5 * pixel + .00001)
                level = next
            }
            if (stream != null) {
                val lip = bottle.local(.0, mouth, .0)
                if (t <= 88) check(stream.at.offset(dy = stream.height / 2).near(lip, .00001)) { "detached spout at $t" }
                if (t >= 70) check(abs(stream.at.y - stream.height / 2 - level) < .00001)
                check(abs(stream.at.x - mug.at.x) + stream.width / 2 < 1.5 * pixel)
                check(abs(stream.at.z - mug.at.z) + stream.depth / 2 < 1.5 * pixel)
            }
        }
        check(abs(level - bench.y - 5 * pixel) < .00001)
        check(frames[69].part("bottle").pitch > frames[75].part("bottle").pitch + .14)
    }

    "the whole motion stays continuous through the turn, contact, release and return" {
        for ((t, current) in frames.withIndex()) {
            current.parts.map { it.key }.distinct().size shouldBe current.parts.size
            current.parts.none { it.target != null || it.glow != null } shouldBe true
            val previous = frames[maxOf(0, t - 1)]
            check(current.pose.feet.near(previous.pose.feet, .095)) { "step jumps at $t" }
            check(current.pose.look.near(previous.pose.look, .115)) { "gaze jumps at $t" }
            check(current.pose.left!!.near(previous.pose.left!!, .17)) { "left hand jumps at $t" }
            check(current.pose.right!!.near(previous.pose.right!!, .17)) { "right hand jumps at $t" }
            for (key in listOf("bottle", "mug")) {
                val part = current.part(key)
                check(part.at.near(previous.part(key).at, .11)) { "$key jumps at $t" }
                check(abs(part.pitch - previous.part(key).pitch) < .26)
            }
            val body = scribeActorFrame(439, current.pose)
            for (face in body.filter { it.key == "head" || it.key == "nose" }) {
                val inverse = face.rotation().conjugate()
                for (x in listOf(-2, 2)) for (z in listOf(-2, 2)) for (y in listOf(0, 5)) {
                    val d = current.part("mug").local(x * pixel, y * pixel - lift, z * pixel) - face.at
                    val point = inverse.transform(Vector3f(d.x.toFloat(), d.y.toFloat(), d.z.toFloat()))
                    check(abs(point.x) >= face.width / 2 || abs(point.y) >= face.height / 2 || abs(point.z) >= face.depth / 2) {
                        "mug clips ${face.key} at $t"
                    }
                }
            }
            for (hand in body.filter { it.key == "right-hand" || it.key == "left-hand" }) {
                for (x in listOf(-.5, .5)) for (z in listOf(-.5, .5)) {
                    val corner = hand.local(x * hand.width, -hand.height / 2, z * hand.depth)
                    check(corner.x < bench.x - .5 || corner.y >= bench.y) { "${hand.key} clips the counter at $t" }
                }
            }
        }
    }

    "the counter follows a quarter turn but a small shift of the villager never turns the ledge" {
        fun turn(p: JobPoint) = JobPoint(p.z, p.y, -p.x)
        val rotated = OriginRestaurantSequence(turn(stand), turn(bench), config)
        val shifted = OriginRestaurantSequence(stand.offset(.16, .0, -.06), bench, config)
        for (tick in listOf(0, 22, 38, 51, 74, 82, 102, 110, scene.duration)) {
            val source = frames[tick]
            val next = rotated.frame(tick)
            shifted.frame(tick).part("mug").at shouldBe source.part("mug").at
            shifted.frame(tick).part("ledge").at shouldBe source.part("ledge").at
            next.pose.left!!.near(turn(source.pose.left!!), .00001) shouldBe true
            next.pose.right!!.near(turn(source.pose.right!!), .00001) shouldBe true
            for (part in source.parts) next.part(part.key).at.near(turn(part.at), .00001) shouldBe true
            val lip = turn(source.part("bottle").local(.0, mouth, .0))
            next.part("bottle").local(.0, mouth, .0).near(lip, .00001) shouldBe true
        }
    }
})
