package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class OriginPilloryVisualsTest : StringSpec({
    "all frames sit on the floor, face the prisoner and leave their eyes clear" {
        for (kind in PilloryKind.entries) {
            val front = originPilloryFrame(kind, Location(null, .0, .0, .0))
            val west = originPilloryFrame(kind, Location(null, 2.0, 67.0, -3.0, 90f, 0f))
            front.map { it.key }.distinct().size shouldBe front.size
            (front.size in 1..60) shouldBe true
            front.minOf { it.at.y - it.height / 2 } shouldBe 0.0
            (front.single { it.key == "brass" }.at.z > 0) shouldBe true
            for ((p, rotated) in front.zip(west)) {
                rotated.at.near(JobPoint(2 - p.at.z, 67 + p.at.y, -3 + p.at.x), 1e-8) shouldBe true
                (abs(rotated.yaw - p.yaw + Math.PI / 2) < 1e-8) shouldBe true
                // The unconnected vanilla iron bar occupies only the centre two texels.
                val width = if (p.material == Material.IRON_BARS) p.width / 8 else p.width
                val eyes = if (kind == PilloryKind.HANGING) 2.6 else 1.62
                if (p.at.z >= 0 && abs(p.at.y - eyes) <= p.height / 2)
                    (abs(p.at.x) - width / 2 > .28) shouldBe true
            }
        }
    }

    "hanging cage has a raised seat and suspended floor beneath the beam" {
        val parts = originPilloryFrame(PilloryKind.HANGING, Location(null, .0, .0, .0)).associateBy { it.key }
        val seat = parts.getValue("seat")
        val deck = parts.getValue("deck")
        val beam = parts.getValue("arm")
        (abs(seat.at.y + seat.height / 2 - 1.65) < 1e-8) shouldBe true
        (deck.at.y - deck.height / 2 > 1.0) shouldBe true
        (beam.at.y + beam.height / 2 < 4.42) shouldBe true
        for (side in listOf(-1, 1)) {
            val sling = parts.getValue("sling$side")
            val drop = kotlin.math.cos(sling.pitch) * sling.height / 2
            val lug = parts.getValue("lug$side")
            val eye = parts.getValue("eye")
            (sling.at.y - drop < lug.at.y + lug.height / 2) shouldBe true
            (sling.at.y + drop > eye.at.y - eye.height / 2) shouldBe true
        }
    }

    "wrist cuffs wrap the hanging arms, leaving hands below and chains on both sides" {
        val frame = originPilloryFrame(PilloryKind.STOCKS, Location(null, .0, .0, .0))
        for (side in listOf(-1, 1)) {
            val cuffs = frame.filter { it.key.startsWith("cuff$side") }
            cuffs.map { it.at.z > .125 }.toSet() shouldBe setOf(false, true)
            cuffs.all { abs(it.at.x - side * .36) < .02 && it.at.y - it.height / 2 in .8..0.9 } shouldBe true
            val chain = frame.single { it.key == "chain$side" }
            chain.material shouldBe Material.IRON_CHAIN
            val span = chain.height * kotlin.math.sin(chain.pitch) / 2
            val hinge = frame.single { it.key == "hinge$side" }
            val anchor = frame.single { it.key == "anchor$side" }
            (abs(chain.at.x) - span <= abs(hinge.at.x) + hinge.width / 2) shouldBe true
            (abs(chain.at.x) + span >= abs(anchor.at.x) - anchor.width / 2) shouldBe true
        }
    }

    "both supplies fit their shared ground scene and keep the held model on top" {
        val keys = mutableSetOf<String>()
        for (item in PilloryThrow.entries) {
            val pile = originPilloryPile(item, Location(null, .0, .0, .0))
            pile.all { keys.add(it.key) } shouldBe true
            (pile.size <= 24) shouldBe true
            pile.minOf { it.at.y - it.height / 2 } shouldBe .0
            (pile.maxOf { it.at.y + it.height / 2 } in .65..0.74) shouldBe true
            for (p in pile) {
                val radius = kotlin.math.hypot(p.at.x, p.at.z) + kotlin.math.hypot(p.width, p.depth) / 2
                (radius < .84) shouldBe true
            }
            val top = pile.filter { it.key.startsWith("top-") }
            top.map { it.material } shouldBe originPilloryItem(item).map { it.material }
        }
    }

    "throws preserve their parts to contact, then split into falling pulp or clods with rising wisps" {
        for (distance in listOf(.25, 4.0, 9.5)) for (item in PilloryThrow.entries) {
            val start = JobPoint(2.0, 1.22, distance)
            val end = JobPoint(.0, 1.31, .0)
            val motion = OriginPilloryMotion(item, start, end)
            (motion.hitTick in 7..13) shouldBe true
            val body = motion.frame(0)
            val land = motion.frame(motion.hitTick - 1)
            land.map { it.key } shouldBe body.map { it.key }
            body.all { it.at.near(start, .2) } shouldBe true
            land.all { it.at.near(end, .2) } shouldBe true
            (motion.frame(motion.hitTick / 2).first().at.y > end.y) shouldBe true
            val peak = motion.frame(motion.hitTick)
            val tail = motion.frame(motion.hitTick + 8)
            peak.none { part -> body.any { it.key == part.key } } shouldBe true
            peak.map { it.key } shouldBe tail.map { it.key }
            tail.any { it.at.y > end.y + .3 } shouldBe (item == PilloryThrow.MANURE)
            motion.frame(motion.hitTick + 9) shouldBe emptyList()
        }
    }

    "release cancels only that prisoner's flight and shutdown removes every remaining display once" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("square")
                val live = mutableSetOf<Int>()
                var spawned = 0
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                every { renderer.spawnBlock(any(), any()) } answers {
                    val id = ++spawned
                    live += id
                    mockk<PacketBlockDisplay>(relaxed = true).also { display ->
                        every { display.remove() } answers { check(live.remove(id)) { "Removed display $id twice" } }
                    }
                }
                val visuals = OriginPilloryVisuals(renderer)
                val tomatoes = Location(world, 17.5, 67.0, 22.5)
                val manure = Location(world, 13.5, 67.0, 22.5)
                val cage = Location(world, 15.5, 67.0, 25.5)
                val hanging = Location(world, 10.5, 67.0, 25.5)
                val hand = Location(world, 15.0, 67.84, 20.5)
                val high = hanging.clone().add(.0, 2.34, -.32)

                visuals.supplies(tomatoes, manure)
                val piles = live.toSet()
                piles.size shouldBe originPilloryPile(PilloryThrow.TOMATO, tomatoes).size +
                    originPilloryPile(PilloryThrow.MANURE, manure).size
                visuals.supplies(tomatoes, manure)
                live shouldBe piles
                visuals.show(PilloryKind.CAGE, cage)
                val stationary = live.toSet()
                val low = cage.clone().add(.0, 1.31, -.32)
                visuals.throwAt(PilloryKind.CAGE, PilloryThrow.MANURE, hand, low)
                val keep = live.toSet()
                (keep - stationary).size shouldBe originPilloryItem(PilloryThrow.MANURE).size
                visuals.show(PilloryKind.HANGING, hanging)
                visuals.throwAt(PilloryKind.HANGING, PilloryThrow.TOMATO, hand, high)
                val both = live.toSet()
                (both - keep).size shouldBe originPilloryFrame(PilloryKind.HANGING, hanging).size +
                    originPilloryItem(PilloryThrow.TOMATO).size
                repeat(2) { visuals.tick() }
                live shouldBe both

                repeat(2) { visuals.hide(PilloryKind.HANGING) }
                visuals.throwAt(PilloryKind.HANGING, PilloryThrow.TOMATO, hand, high)
                live shouldBe keep
                repeat(22) { visuals.tick() }
                live shouldBe stationary
                repeat(2) { visuals.clearSupplies() }
                live shouldBe stationary - piles

                visuals.supplies(tomatoes, manure)
                visuals.throwAt(PilloryKind.CAGE, PilloryThrow.TOMATO, hand, low)
                repeat(2) { visuals.close() }
                live.size shouldBe 0
                verify(exactly = 0) { renderer.close() }
                world.entities.isEmpty() shouldBe true
            }
        }
    }
})
