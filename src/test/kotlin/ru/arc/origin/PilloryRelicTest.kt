package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class PilloryRelicTest : StringSpec({
    val relic = PilloryRelic
    val zero = Location(null, .0, .0, .0)

    "each pair shares a bubble and an odd quotation never borrows the skeleton's voice" {
        pilloryPages(listOf("«Я не знаю,", "поймёшь ли ты меня,", "услышишь ли…»", "А я всё о ней.", "Уже и мозгов-то нет.")) shouldBe listOf(
            PilloryPage("«Я не знаю,\nпоймёшь ли ты меня,", true),
            PilloryPage("услышишь ли…»", true),
            PilloryPage("А я всё о ней.\nУже и мозгов-то нет.", false),
        )
        pilloryPages(listOf("Где мои кости?")) shouldBe listOf(PilloryPage("Где мои кости?", false))
    }

    "the story needs an audience, replays a full interrupted pair and keeps quiet gaps" {
        val story = PilloryMonologue(listOf(listOf("Я не знаю,", "поймёшь ли ты меня,", "услышишь ли..."), listOf("Конец.")))
        val pair = PilloryPage("Я не знаю,\nпоймёшь ли ты меня,", false)
        val last = PilloryPage("услышишь ли...", false)
        repeat(200) { story.tick { false } shouldBe null }
        fun quiet(ticks: Int) = repeat(ticks) { story.tick { true } shouldBe null }
        quiet(99)
        story.tick { true } shouldBe pair
        quiet(55)
        story.interrupt()
        quiet(199)
        story.tick { true } shouldBe pair
        quiet(63)
        story.tick { true } shouldBe last
        story.interrupt()
        quiet(199)
        story.tick { true } shouldBe last
        quiet(52)
        story.interrupt()
        quiet(647)
        (1..401).mapNotNull { story.tick { true }?.text } shouldBe listOf("Конец.")
        repeat(1200) { story.tick { false } shouldBe null }
        (1..100).firstNotNullOf { story.tick { true } } shouldBe pair
        PilloryMonologue(emptyList()).tick { error("Disabled speech queried the world") } shouldBe null
    }

    "leaving between pairs lowers the heading and resets the passage" {
        val changes = mutableListOf<Pair<Boolean, Boolean>>()
        val story = PilloryMonologue(listOf(listOf("«Первая", "вторая", "третья", "четвёртая»"))) { quote, raised ->
            changes.add(quote to raised)
        }
        repeat(200) { story.tick { true } }
        changes shouldBe listOf(true to true)
        repeat(64) { story.tick { false } }
        changes shouldBe listOf(true to true, false to false)
        repeat(99) { story.tick { true } shouldBe null }
        story.tick { true }?.text shouldBe "«Первая\nвторая"
        changes.last() shouldBe (true to true)
        story.interrupt()
        changes.last() shouldBe (false to false)
        val ordinary = PilloryMonologue(listOf(listOf("Где мои кости?"), listOf("Да ну их!"))) { _, _ ->
            error("ordinary line changed the attribution")
        }
        repeat(1400) { ordinary.tick { true } }
    }

    "the face, ribs and both feet accept a throw at range, with clear air over and between the legs" {
        for (yaw in listOf(-90f, 0f, 90f, 180f, 38f)) {
            val feet = Location(null, -24.38, 67.0, -4.18, yaw, 0f)
            val copy = feet.clone()
            val a = -Math.toRadians(yaw.toDouble())
            fun placed(x: Double, y: Double, z: Double) =
                feet.jobPoint().offset(x * cos(a) + z * sin(a), y, z * cos(a) - x * sin(a))
            val parts = relic.frame(feet, 0, emptyList()).associateBy { it.key }
            val head = relic.head(feet).jobPoint()
            head.near(parts.getValue("eye1").at, .15) shouldBe true
            for (point in listOf(head, parts.getValue("rib1").at, parts.getValue("foot1").at, parts.getValue("foot-1").at)) {
                val origin = placed(.0, 1.62, 7.0)
                val distance = checkNotNull(relic.hit(feet, origin, point - origin, 10.0))
                (distance in 6.0..8.0) shouldBe true
                relic.hit(feet, origin, point - origin, distance - .1) shouldBe null
            }
            val down = JobPoint(.0, -1.0, .0)
            relic.hit(feet, placed(1.0, 1.6, .0), down, 2.0) shouldBe null
            relic.hit(feet, placed(1.0, .89, 3.0), placed(1.0, .89, .0) - placed(1.0, .89, 3.0), 10.0) shouldBe null
            relic.hit(feet, head, JobPoint(.0, .0, .0), 10.0) shouldBe null
            feet shouldBe copy
        }
    }

    "the jaw chatters, the chain stays on the ground and all parts reset on the last tick" {
        val stains = PilloryThrow.entries
        val start = relic.frame(zero, 0, stains).associateBy { it.key }
        val hit = relic.frame(zero, 2, stains).associateBy { it.key }
        (hit.getValue("skull").at.y - start.getValue("skull").at.y > .04) shouldBe true
        fun gap(parts: Map<String, JobPart>) = (parts.getValue("jaw").at - parts.getValue("skull").at)
            .let { it.dot(it) }
        (gap(hit) > gap(start) + .025) shouldBe true
        hit.getValue("chain") shouldBe start.getValue("chain")
        for (t in 0..relic.DURATION) {
            val frame = relic.frame(zero, t, stains)
            frame.map { it.key } shouldBe start.keys.toList()
            // Chain blocks are crossed ribbons. Their transparent cube corners are not solid.
            for (p in frame.filter { it.material != Material.IRON_CHAIN }) {
                val halfY = (abs(cos(p.pitch)) * p.height + abs(sin(p.pitch)) * p.depth) / 2
                val localZ = (abs(sin(p.pitch)) * p.height + abs(cos(p.pitch)) * p.depth) / 2
                val halfX = abs(cos(p.yaw)) * p.width / 2 + abs(sin(p.yaw)) * localZ
                val halfZ = abs(sin(p.yaw)) * p.width / 2 + abs(cos(p.yaw)) * localZ
                (p.at.y + halfY <= 1.15 && p.at.y - halfY >= -1e-8) shouldBe true
                (abs(p.at.x) + halfX <= 1.38 && p.at.z - halfZ >= -.62) shouldBe true
            }
        }
        relic.frame(zero, relic.DURATION, stains) shouldBe start.values.toList()
    }

    "the second skeleton wears the real stocks and its hat clears the board throughout recoil" {
        val support = originPilloryFrame(PilloryKind.STOCKS, zero)
        val body = relic.stocksBody(zero)
        body.take(support.size) shouldBe support
        for (side in listOf(-1, 1)) {
            val wrist = body.single { it.key == "wrist$side" }
            val cuff = support.single { it.key == "cuff${side}1" }
            wrist.at.x shouldBe cuff.at.x
            (wrist.at.y + wrist.height / 2 >= cuff.at.y) shouldBe true
            val foot = body.single { it.key == "toe$side" }
            foot.at.y - foot.height / 2 shouldBe .0
        }
        fun face(tick: Int) = relic.stocksFace(zero, tick, PilloryThrow.entries, winter = true).associateBy { it.key }
        val start = face(0)
        val peak = face(2)
        (peak.getValue("skull").at.y - start.getValue("skull").at.y > .04) shouldBe true
        val board = support.single { it.key == "yoke1" }
        for (tick in 0..relic.DURATION) {
            val frame = face(tick)
            frame.keys shouldBe start.keys
            val skull = frame.getValue("skull")
            for (key in listOf("brim", "pom", "stain0")) {
                val part = frame.getValue(key)
                part.pitch shouldBe skull.pitch
                val d = part.at - skull.at
                val rest = start.getValue(key).at - start.getValue("skull").at
                (abs(d.dot(d) - rest.dot(rest)) < 1e-8) shouldBe true
            }
            val jaw = frame.getValue("jaw")
            val bottom = jaw.at.y - (abs(cos(jaw.pitch)) * jaw.height + abs(sin(jaw.pitch)) * jaw.depth) / 2
            (bottom > board.at.y + board.height / 2) shouldBe true
        }
        face(relic.DURATION) shouldBe start
        relic.stocksFace(zero, 0, emptyList(), winter = false).none { it.key == "brim" } shouldBe true
        val borrowed = relic.frame(zero, 0, emptyList(), withSkull = false, winter = true)
        borrowed.any { it.key == "scarf" } shouldBe true
        borrowed.none { it.key == "skull" } shouldBe true
        relic.detached(zero).none { it.key == "scarf" || it.key == "brim" } shouldBe true
    }

    "the standing hit volumes follow the facing, hat toggle and open gaps" {
        for (yaw in listOf(-90f, 0f, 90f, 180f)) {
            val at = Location(null, -27.0, 68.0, 5.5, yaw, 0f)
            val forward = at.direction.multiply(6.0)
            val from = at.jobPoint().offset(forward.x, .62, forward.z)
            val parts = relic.stocksBody(at) + relic.stocksFace(at, 0, emptyList(), true)
            for (key in listOf("eye1", "cap", "pom", "rib1", "hand1", "knee-1")) {
                val ray = parts.single { it.key == key }.at - from
                val hit = checkNotNull(relic.hitStocks(at, from, ray, 10.0, true)) { key }
                (hit in 5.0..7.0) shouldBe true
                relic.hitStocks(at, from, ray, hit - .1, true) shouldBe null
                if (key == "cap" || key == "pom") relic.hitStocks(at, from, ray, 10.0, false) shouldBe null
            }
            val gap = at.jobPoint().offset(dy = .18)
            relic.hitStocks(at, from, gap - from, 10.0, true) shouldBe null
            relic.hitStocks(at, from, from - from, 10.0, true) shouldBe null
        }
    }

    "only the latest eight hits remain, both colours visible and the eye sockets clear" {
        val mix = List(25) { PilloryThrow.entries[it % 2] }
        val parts = relic.frame(zero, 2, mix)
        parts shouldBe relic.frame(zero, 2, mix.takeLast(8))
        (parts.size <= 60) shouldBe true
        parts.map { it.key }.distinct().size shouldBe parts.size
        val stains = parts.filter { it.key.startsWith("stain") }
        stains.size shouldBe 8
        stains.map { it.material }.toSet() shouldBe setOf(Material.RED_WOOL, Material.SOUL_SOIL)
        val eyes = parts.filter { it.key.startsWith("eye") }
        eyes.size shouldBe 2
        for (eye in eyes) stains.none { it.at.near(eye.at, .15) } shouldBe true
        relic.frame(zero, 0, emptyList()).any { it.key.startsWith("stain") } shouldBe false
    }
})
