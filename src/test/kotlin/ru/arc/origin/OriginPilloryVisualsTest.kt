package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import kotlin.math.abs

class OriginPilloryVisualsTest : StringSpec({
    "both skeletons share one cutoff per figure and keep every corner through the hit and reset" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("square")
            for (standing in listOf(true, false)) {
                val at = if (standing) Location(world, -27.0, 68.0, 5.5, -90f, 0f)
                    else Location(world, -24.38, 67.0, -4.18, 90f, 0f)
                val blocks = mutableListOf<PilloryBlockPose>()
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                every { renderer.spawnBlock(any(), any()) } answers {
                    PilloryBlockPose(firstArg()).also(blocks::add).display()
                }
                val shots = mockk<PaperPacketDisplays>(relaxed = true)
                val visuals = OriginPilloryVisuals(renderer, shots, { _, _ -> "" }) { _, _ -> "Попал!" }
                if (standing) visuals.stocksSkeleton(at, true) { "" } else visuals.relic(at, "addscoren", true)
                fun pose(tick: Int, marks: List<PilloryThrow>) = if (standing) {
                    PilloryRelic.stocksBody(at) + PilloryRelic.stocksFace(at, tick, marks, winter = true)
                } else PilloryRelic.frame(at, tick, marks, winter = true)
                val clean = pose(0, emptyList())
                blocks.size shouldBe clean.size
                clean.single { it.key == "jaw" }.worldLight shouldBe true
                clean.single { it.key == "spine" }.worldLight shouldBe true
                clean.first { it.key.startsWith("yoke") }.worldLight shouldBe false
                val base = at.jobPoint()
                for (scale in listOf(.5, .75, 1.0)) {
                    val cutoff = 56.0 * scale
                    for (distance in listOf(cutoff - .001, cutoff + .001, 43.45)) {
                        val eye = base.offset(dx = distance)
                        blocks.map { it.visibleFrom(eye, scale) }.toSet() shouldBe setOf(distance < cutoff)
                    }
                }
                val byKey = clean.map { it.key }.zip(blocks).toMap()
                clean.forEach { part -> byKey.getValue(part.key).checkPose(part, base) }
                val tomato = PilloryThrow.TOMATO
                val head = if (standing) at.clone().add(.39, 1.8, .0) else PilloryRelic.head(at)
                val hand = head.clone().add(5.0, .0, .0)
                visuals.throwAtRelic(tomato, hand, head, inStocks = standing)
                repeat(OriginPilloryMotion(tomato, hand.jobPoint(), head.jobPoint()).hitTick) { visuals.tick() }
                for (tick in 0..PilloryRelic.DURATION) {
                    if (tick != 0) visuals.tick()
                    val frame = pose(tick, listOf(tomato))
                    blocks.size shouldBe frame.size
                    frame.forEach { part ->
                        val block = if (part.key == "stain0") blocks.last() else byKey.getValue(part.key)
                        block.checkPose(part, base)
                    }
                }
                visuals.close()
            }
        }
    }

    "ambient lighting follows the part on a reused display while labels and supply piles stay lit" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("square")
            val at = Location(world, -27.0, 68.0, 5.5)
            val renderer = mockk<PaperPacketDisplays>()
            val block = mockk<PacketBlockDisplay>(relaxed = true)
            val label = mockk<PacketTextDisplay>(relaxed = true)
            every { renderer.spawnBlock(any(), any()) } returns block
            every { renderer.spawnText(any(), any()) } returns label
            val jaw = PilloryRelic.stocksFace(at, 0, emptyList(), true).single { it.key == "jaw" }
            val lit = jaw.copy(worldLight = false, label = Component.text("Книга"))
            OriginJobScene(renderer, world, 1).use { scene ->
                for (part in listOf(lit, jaw, jaw.copy(pitch = .17), lit)) scene.show(listOf(part))
            }
            verify(exactly = 1) { renderer.spawnBlock(any(), any()) }
            verify(exactly = 2) { label.brightness = ORIGIN_TEXT_LIGHT }
            verifyOrder {
                block.brightness = Display.Brightness(15, 15)
                block.brightness = null
                block.brightness = Display.Brightness(15, 15)
            }
            verify(exactly = 1) { block.brightness = null }
            for (kind in PilloryThrow.entries) originPilloryPile(kind, at).none { it.worldLight } shouldBe true
        }
    }

    "a translation-only jaw pose updates its local matrix without teleporting the shared anchor" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("square")
            val at = Location(world, -27.0, 68.0, 5.5, 0f, 0f)
            val bounds = JobBlockBounds(at.jobPoint(), 2.0)
            val renderer = mockk<PaperPacketDisplays>()
            lateinit var block: PilloryBlockPose
            every { renderer.spawnBlock(any(), any()) } answers {
                PilloryBlockPose(firstArg()).also { block = it }.display()
            }
            val jaw = PilloryRelic.stocksFace(at, 0, emptyList(), true).single { it.key == "jaw" }
            OriginJobScene(renderer, world, 1, displayRange = PLAZA_PART_RANGE, blockBounds = bounds).use { scene ->
                for (pose in listOf(jaw, jaw.copy(at = jaw.at.offset(dy = -.084, dz = -.04)), jaw)) {
                    scene.show(listOf(pose))
                    block.checkPose(pose, bounds.base)
                }
                verify(exactly = 1) { renderer.spawnBlock(any(), any()) }
            }
        }
    }

    "each fixture shares a sightline including the face and caption, while supplies stay independent" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("square")
            val at = Location(world, -24.38, 67.0, -4.18, -90f, 0f)
            val renderer = mockk<PaperPacketDisplays>()
            val sight = mutableListOf<PaperVisualAudience>()
            val centers = mutableListOf<Location>()
            val groups = mutableListOf<PacketDisplayAudienceGroup>()
            val filters = mutableListOf<(Player) -> Boolean>()
            every { renderer.createDetailGroup(capture(sight), capture(centers), any(), null, capture(filters)) } answers {
                mockk<PacketDisplayAudienceGroup>(relaxed = true).also(groups::add)
            }
            val body = mockk<PacketBlockDisplay>(relaxed = true)
            val title = mockk<PacketTextDisplay>(relaxed = true)
            every { renderer.spawnBlock(any(), any()) } returns body
            every { renderer.spawnText(any(), any()) } returns title
            val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> "" }) { _, _ -> "" }
            visuals.relic(at, "addscoren")
            val figure = groups.single()
            verify(exactly = PilloryRelic.frame(at, 0, emptyList()).size) { body.audienceGroup = figure }
            verify { title.audienceGroup = figure }
            verify { title.viewRange = PILLORY_VIEW_RANGE }
            val base = at.clone().subtract(0.0, 1.0, 0.0)
            check(base.distance(relicImpactAnchor(at)) < (PLAZA_PART_RANGE - PILLORY_VIEW_RANGE) * 64 * .5)
            val tomatoes = Location(world, -24.25, 67.0, 3.25)
            val manure = Location(world, -24.25, 67.0, -1.25)
            repeat(2) { visuals.supplies(tomatoes, manure) }
            centers.map { it.z } shouldBe listOf(at.z, tomatoes.z, tomatoes.z, manure.z, manure.z)
            fun visible(position: Location): List<Boolean> {
                val viewer = pilloryPrisoner(position)
                return filters.drop(1).map { it(viewer) }
            }
            visible(tomatoes.clone().add(4.999, .0, .0)) shouldBe listOf(true, false, false, true)
            visible(tomatoes.clone().add(5.0, .0, .0)) shouldBe listOf(false, true, false, true)
            visible(manure.clone().add(.0, .0, -4.999)) shouldBe listOf(false, true, true, false)
            visible(manure.clone().add(.0, .0, -5.001)) shouldBe listOf(false, true, false, true)
            visible(tomatoes) shouldBe listOf(true, false, true, false)
            visible(Location(paper.addSimpleWorld("other"), tomatoes.x, tomatoes.y, tomatoes.z)) shouldBe
                listOf(false, false, false, false)
            val prisoner = visuals.show(PilloryKind.HANGING, at, pilloryPrisoner(at))
            groups.size shouldBe 6
            visuals.flightStatus().endsWith("plazaFixtures=4") shouldBe true
            verify { body.audienceGroup = prisoner; title.isVisibleByDefault = false }
            sight.first().atOffset(48.0, .0, .0) shouldBe VisualDetail.REDUCED
            // Both static piles and the fixed cage must retain identical interpolation at all ranges.
            sight.drop(1).forEach { it.atOffset(48.0, .0, .0) shouldBe VisualDetail.FULL }
            for (policy in sight) {
                policy.atOffset(16.0, .0, .0) shouldBe VisualDetail.FULL
                policy.atOffset(48.001, .0, .0) shouldBe VisualDetail.HIDDEN
            }
            visuals.hide(PilloryKind.HANGING)
            verify { title.isVisibleByDefault = true }
            verify(exactly = 0) { figure.close() }
            repeat(2) { visuals.close() }
            visuals.flightStatus().endsWith("plazaFixtures=0") shouldBe true
            groups.forEach { group -> verify(exactly = 1) { group.close() } }
        }
    }

    "all frames sit on the floor, face the prisoner and leave their eyes clear" {
        for (kind in PilloryKind.entries) {
            val feet = Location(null, .0, .0, .0)
            val front = originPilloryFrame(kind, feet)
            val west = originPilloryFrame(kind, Location(null, 2.0, 67.0, -3.0, 90f, 0f))
            front.map { it.key }.distinct().size shouldBe front.size
            (front.size in 1..60) shouldBe true
            front.minOf { it.at.y - it.height / 2 } shouldBe 0.0
            val eyes = when (kind) {
                PilloryKind.DUNK -> PilloryDunk.seat(feet, 0).add(.0, 1.02, .0)
                PilloryKind.SPIN -> PillorySpin.seat(feet, 0).add(.0, 1.02, .0)
                else -> {
                    (front.single { it.key == "brass" }.at.z > 0) shouldBe true
                    feet.clone().add(.0, if (kind == PilloryKind.HANGING) 2.67 else 1.62, .0)
                }
            }
            for ((p, rotated) in front.zip(west)) {
                rotated.at.near(JobPoint(2 - p.at.z, 67 + p.at.y, -3 + p.at.x), 1e-8) shouldBe true
                (abs(rotated.yaw - p.yaw + Math.PI / 2) < 1e-8) shouldBe true
                if (p.at.z >= eyes.z && abs(p.at.y - eyes.y) <= p.height / 2)
                    (abs(p.at.x - eyes.x) - p.width / 2 > .28) shouldBe true
            }
        }
    }

    "the dunk chair and spinner keep their display keys through a full cycle, except for transient spray" {
        val feet = Location(null, -25.0, 68.0, 1.0, -90f, 0f)
        val cycles = listOf(PilloryKind.DUNK to PilloryDunk.DURATION, PilloryKind.SPIN to PillorySpin.DURATION)
        for ((kind, duration) in cycles) {
            val start = originPilloryFrame(kind, feet)
            val keys = start.map { it.key }
            var moved = false
            for (tick in 1..duration) {
                val frame = originPilloryFrame(kind, feet, tick)
                val (spray, fixture) = frame.partition { it.key.startsWith("spray") }
                fixture.map { it.key } shouldBe keys
                spray.map { it.key }.distinct().size shouldBe spray.size
                if (kind == PilloryKind.SPIN || tick < PilloryDunk.SPLASH) spray.size shouldBe 0
                if (kind == PilloryKind.DUNK && tick == PilloryDunk.SPLASH) spray.isNotEmpty() shouldBe true
                if (fixture != start) moved = true
                if (tick == duration) frame shouldBe start
            }
            moved shouldBe true
        }
    }

    "the stock reply stays over the head with space below the offence from the diagonal approach" {
        val feet = Location(null, -27.0, 68.0, 5.5, -90f, 0f)
        val kind = PilloryKind.STOCKS
        val anchor = kind.impactAnchor(feet)
        anchor.x shouldBe feet.x
        anchor.z shouldBe feet.z
        (anchor.y - feet.y in 1.90..2.0) shouldBe true
        // Tallest paper at peak scale, then leave a readable gap under the last line.
        (kind.noticeLift - (.154 + .30 * 1.16) >= .25) shouldBe true
        (anchor.y - feet.y + kind.noticeLift in 2.65..2.80) shouldBe true
    }

    "both cages keep the hit above the roof and below the offence from the plaza" {
        for (kind in listOf(PilloryKind.CAGE, PilloryKind.HANGING)) {
            val base = Location(null, -25.0, 68.0, 1.0, -90f, 0f)
            val frame = originPilloryFrame(kind, base)
            val roof = frame.maxOf { it.at.y + it.height / 2 }
            val impact = kind.impactAnchor(base)
            (impact.y > roof + .65) shouldBe true
            val crown = frame.filter { it.at.y + it.height / 2 > roof - .20 }
            (impact.x > crown.maxOf { it.at.x + it.depth / 2 }) shouldBe true
            // Rise + tallest glyph background + tilted ends of the longest line.
            (kind.noticeLift > .14 + 1.16 * .25 + .12 && kind.noticeLift <= .60f) shouldBe true
            base.y shouldBe 68.0
        }
    }

    "both cages have solid one-texel bars spanning the floor and roof" {
        for (kind in listOf(PilloryKind.CAGE, PilloryKind.HANGING)) {
            val parts = originPilloryFrame(kind, Location(null, .0, .0, .0))
            val hanging = kind == PilloryKind.HANGING
            val floor = parts.single { it.key == if (hanging) "deck" else "sill1" }
            val roof = parts.single { it.key == if (hanging) "roof" else "lintel" }
            val bars = parts.filter { it.key.startsWith("gate") || it.key.startsWith("bar") || it.key.startsWith("back") }
            bars.size shouldBe (if (hanging) 15 else 19)
            for (bar in bars) {
                bar.material shouldBe Material.POLISHED_ANDESITE
                bar.width shouldBe .0625
                bar.depth shouldBe .0625
                (bar.at.y - bar.height / 2 <= floor.at.y + floor.height / 2) shouldBe true
                (bar.at.y + bar.height / 2 >= roof.at.y - roof.height / 2) shouldBe true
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
            pile.map { it.glow }.distinct() shouldBe listOf(if (item == PilloryThrow.TOMATO) 0xFF5746 else 0xE2A257)
            originPilloryItem(item).all { it.glow == null } shouldBe true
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

    "each hit counts at the stain limit, simultaneous manure hits share one readable reply" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("square")
                val at = Location(world, -25.0, 68.0, 1.0, -90f, 0f)
                val hand = at.clone().add(4.0, .85, .0)
                val hit = at.clone().add(.32, 2.34, .0)
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val labels = mutableListOf<PacketTextDisplay>()
                every { renderer.spawnText(any(), any()) } answers {
                    val anchor = firstArg<Location>()
                    (abs(anchor.x + 24.66) < .001 && abs(anchor.y - 72.93) < .001) shouldBe true
                    mockk<PacketTextDisplay>(relaxed = true).also(labels::add)
                }
                val said = mutableListOf<Pair<PilloryThrow, String?>>()
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> "Опять?!" }) { item, previous ->
                    said += item to previous
                    item.name
                }
                val kind = PilloryKind.HANGING
                val mud = PilloryThrow.MANURE
                val full = List(mud.stainLimit()) { mud }
                val thrower = pilloryPrisoner(hand)
                val hits = mutableListOf<List<PilloryThrow>>()
                fun tick() = visuals.tick { target, shot ->
                    target shouldBe kind
                    shot.thrower shouldBe thrower
                    shot.sourceYaw shouldBe -90f
                    hits += shot.stains
                }
                visuals.show(kind, at, pilloryPrisoner(at), full)
                val duration = OriginPilloryMotion(mud, hand.jobPoint(), hit.jobPoint()).hitTick
                visuals.throwAt(kind, mud, hand, hit, thrower)
                repeat(duration - 1) { tick() }
                labels.size shouldBe 0
                hits.size shouldBe 0
                tick()
                hits shouldBe listOf(full)
                val label = labels.single()
                verify { label.viewRange = 56f / 64f }
                verify { label.transformation = match { it.translation.x == 0f } }
                visuals.retort(kind, hit) shouldBe true
                visuals.retort(kind, hit) shouldBe false
                repeat(46) { tick() }
                labels.size shouldBe 3
                verify(exactly = 1) { label.remove() }
                visuals.throwAt(kind, PilloryThrow.TOMATO, hand, hit, thrower)
                repeat(duration) { tick() }
                val mixed = full + PilloryThrow.TOMATO
                hits shouldBe listOf(full, mixed)
                said shouldBe listOf(mud to null, PilloryThrow.TOMATO to null)
                labels.size shouldBe 4
                val tomato = labels.last()
                repeat(23) { tick() }
                verify { tomato.textOpacity = 50.toByte() }
                verify(exactly = 0) { tomato.remove() }
                tick()
                verify(exactly = 1) { tomato.remove() }
                repeat(2) { visuals.throwAt(kind, mud, hand, hit, thrower) }
                repeat(duration) { tick() }
                visuals.retort(kind, hit) shouldBe true
                repeat(27) { tick() }
                hits shouldBe listOf(full, mixed, mixed, mixed)
                labels.size shouldBe 7
                said.drop(2) shouldBe listOf(mud to mud.name)
                visuals.hide(kind)
                visuals.close()
                labels.forEach { verify(exactly = 1) { it.remove() } }
            }
        }
    }

    "the spare skeleton yields to the first prisoner and returns clean after the last, without old flights or speech" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val at = Location(paper.addSimpleWorld("square"), -27.0, 68.0, 5.5, -90f, 0f)
                val hand = at.clone().add(5.0, .68, .0)
                val head = at.clone().add(.39, 1.8, .0)
                val mud = PilloryThrow.MANURE
                val duration = OriginPilloryMotion(mud, hand.jobPoint(), head.jobPoint()).hitTick
                val live = mutableSetOf<Int>()
                val renderer = trackingPilloryRenderer(live)
                val labels = mutableListOf<String>()
                every { renderer.spawnText(any(), any()) } answers {
                    (firstArg<Location>().y > at.y + 2.55) shouldBe true
                    val line = PlainTextComponentSerializer.plainText().serialize(secondArg()).trim()
                    labels.add(line)
                    mockk<PacketTextDisplay>(relaxed = true).also { display ->
                        every { display.remove() } answers { check(labels.remove(line)) }
                    }
                }
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> error("wrong speaker") }) { _, _ -> "Шмяк!" }
                fun ticks(n: Int) = repeat(n) { visuals.tick { _, _ -> error("display changed a sentence") } }
                fun throwMud() = visuals.throwAtRelic(mud, hand, head, inStocks = true)
                visuals.stocksSkeletonVisible shouldBe false
                visuals.stocksSkeleton(at, true) { "Руки заняты!" }
                val clean = live.toSet()
                clean.size shouldBe PilloryRelic.stocksBody(at).size + PilloryRelic.stocksFace(at, 0, emptyList(), true).size
                ticks(220)
                labels.isEmpty() shouldBe true
                throwMud()
                ticks(duration - 1)
                labels.isEmpty() shouldBe true
                ticks(1)
                labels shouldBe listOf("Шмяк!")
                ticks(26)
                labels shouldBe listOf("Руки заняты!", "▼")
                throwMud()
                ticks(duration - 1)
                val cage = at.clone().subtract(.0, .0, 9.0)
                visuals.show(PilloryKind.CAGE, cage, pilloryPrisoner(cage))
                visuals.stocksSkeletonVisible shouldBe false
                (live intersect clean).isEmpty() shouldBe true
                labels.isEmpty() shouldBe true
                throwMud()
                visuals.show(PilloryKind.STOCKS, at, pilloryPrisoner(at))
                visuals.hide(PilloryKind.CAGE)
                visuals.stocksSkeletonVisible shouldBe false
                visuals.hide(PilloryKind.STOCKS)
                visuals.stocksSkeletonVisible shouldBe true
                ticks(duration + 32)
                labels.isEmpty() shouldBe true
                live.size shouldBe clean.size
                throwMud()
                ticks(duration + 25)
                visuals.show(PilloryKind.SPIN, at, pilloryPrisoner(at))
                visuals.hide(PilloryKind.SPIN, restoreProps = false)
                live.isEmpty() shouldBe true
                visuals.stocksSkeletonVisible shouldBe false
                visuals.show(PilloryKind.STOCKS, at, pilloryPrisoner(at))
                visuals.hide(PilloryKind.STOCKS)
                ticks(10)
                labels.isEmpty() shouldBe true
                live.size shouldBe clean.size
                visuals.show(PilloryKind.STOCKS, at, pilloryPrisoner(at))
                every { renderer.spawnBlock(any(), any()) } throws IllegalStateException("prop unavailable")
                visuals.hide(PilloryKind.STOCKS)
                visuals.stocksSkeletonVisible shouldBe false
                live.isEmpty() shouldBe true
                repeat(2) { visuals.close() }
                live.isEmpty() shouldBe true
                visuals.stocksSkeletonVisible shouldBe false
            }
        }
    }

    "only manure draws a delayed reply, and the skeleton never counts as a prisoner hit" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val feet = Location(paper.addSimpleWorld("square"), -25.0, 68.0, 1.0, -90f, 0f)
                val head = PilloryRelic.head(feet)
                val hand = head.clone().add(4.0, .0, .0)
                val mud = PilloryThrow.MANURE
                val duration = OriginPilloryMotion(mud, hand.jobPoint(), head.jobPoint()).hitTick
                val live = mutableSetOf<Int>()
                val renderer = trackingPilloryRenderer(live)
                fun plain(text: Component) = PlainTextComponentSerializer.plainText().serialize(text).trim()
                val labels = mutableMapOf<PacketTextDisplay, String>()
                every { renderer.spawnText(any(), any()) } answers {
                    val display = mockk<PacketTextDisplay>(relaxed = true)
                    labels[display] = plain(secondArg())
                    every { display.text(any()) } answers { labels[display] = plain(firstArg()) }
                    every { display.remove() } answers { check(labels.remove(display) != null) }
                    display
                }
                val replies = mutableListOf<Pair<Boolean, String?>>()
                val visuals = OriginPilloryVisuals(renderer, renderer, { bones, previous ->
                    replies += bones to previous
                    if (bones) "Я уже умер!" else "Я вам покажу!"
                }) { item, _ -> if (item == mud) "Хлюп!" else "Получай!" }
                val hits = mutableListOf<Pair<PilloryKind, List<PilloryThrow>>>()
                fun tick() = visuals.tick { kind, shot -> hits += kind to shot.stains }

                visuals.relic(feet, "addscoren")
                val idle = labels.toMap()
                idle.values.any { "addscoren" in it } shouldBe true
                fun reactions() = (labels - idle.keys).values.toList()
                val clean = live.toSet()
                visuals.miss(mud, hand, head)
                (live - clean).isNotEmpty() shouldBe true
                repeat(duration + 30) { tick() }
                labels shouldBe idle
                live shouldBe clean
                hits.size shouldBe 0
                replies.size shouldBe 0
                visuals.throwAtRelic(mud, hand, head)
                repeat(duration - 1) { tick() }
                labels shouldBe idle
                tick()
                reactions() shouldBe listOf("Хлюп!")
                repeat(25) { tick() }
                reactions() shouldBe listOf("Хлюп!")
                replies.size shouldBe 0
                tick()
                reactions() shouldBe listOf("Я уже умер!", "▼")
                replies shouldBe listOf(true to null)
                hits.size shouldBe 0
                tick()
                (live - clean).size shouldBe 1

                val player = feet.clone().add(.0, .0, 4.0)
                val body = player.clone().add(.32, 1.31, .0)
                visuals.show(PilloryKind.CAGE, player, pilloryPrisoner(player))
                reactions().isEmpty() shouldBe true
                visuals.throwAt(PilloryKind.CAGE, mud, body.clone().add(4.0, .0, .0), body, pilloryPrisoner(hand))
                repeat(duration) { tick() }
                reactions() shouldBe listOf("Хлюп!")
                repeat(26) { tick() }
                reactions().isEmpty() shouldBe true
                visuals.retort(PilloryKind.CAGE, body) shouldBe true
                reactions() shouldBe listOf("Я вам покажу!", "▼")
                replies shouldBe listOf(true to null, false to null)
                repeat(45) { tick() }
                reactions() shouldBe listOf("Я вам покажу!", "▼")
                tick()
                labels shouldBe idle

                visuals.hide(PilloryKind.CAGE)
                visuals.throwAtRelic(PilloryThrow.TOMATO, hand, head)
                repeat(duration) { tick() }
                reactions() shouldBe listOf("Получай!")
                repeat(8) { tick() }
                reactions() shouldBe listOf("Получай!")
                repeat(16) { tick() }
                replies shouldBe listOf(true to null, false to null)
                hits shouldBe listOf(PilloryKind.CAGE to listOf(mud))
                labels shouldBe idle

                repeat(30 * 20 - 24 - 1) { tick() }
                (live - clean).size shouldBe 2
                tick()
                live shouldBe clean
                labels shouldBe idle
                visuals.throwAtRelic(mud, hand, head)
                repeat(2) { visuals.close() }
                labels.size shouldBe 0
                live.size shouldBe 0
            }
        }
    }

    "the letter is attributed on every page, but never on the hit or his own reply" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val world = mockk<World>(relaxed = true)
                val feet = Location(world, -24.38, 67.0, -4.18, -90f, 0f)
                every { world.getNearbyPlayers(feet, 10.0) } returns listOf(mockk<Player>())
                val renderer = trackingPilloryRenderer(mutableSetOf())
                val captions = mutableListOf<String>()
                val bubbles = mutableListOf<String>()
                val plain = PlainTextComponentSerializer.plainText()
                val title = mockk<PacketTextDisplay>(relaxed = true)
                every { title.text(any()) } answers { captions.add(plain.serialize(firstArg<Component>())); Unit }
                every { renderer.spawnText(any(), any()) } answers {
                    if (captions.isEmpty()) {
                        captions += plain.serialize(secondArg<Component>())
                        title
                    } else {
                        bubbles += plain.serialize(secondArg<Component>())
                        mockk<PacketTextDisplay>(relaxed = true)
                    }
                }
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> "Бывшая и то нежнее!" },
                    listOf(listOf("«Не собиралась", "ни в жёны»", "А я всё о ней.", "Уже и мозгов-то нет."))) { _, _ -> "Хлюп!" }
                visuals.relic(feet, "addscoren")
                val normal = captions.single()
                val letter = "addscoren · из письма бывшей"
                fun ticks(count: Int) = repeat(count) { visuals.tick() }
                ticks(250)
                captions shouldBe listOf(normal, letter)
                bubbles shouldBe listOf(" «Не собиралась \n ни в жёны» ", "▼")
                verify { title.transformation = match { it.translation.y == .89f } }
                val prop = requireNotNull(visuals.relic)
                prop.hit(PilloryThrow.MANURE, PilloryRelic.head(feet))
                captions.last() shouldBe normal
                ticks(199)
                captions.last() shouldBe normal
                ticks(1)
                captions.last() shouldBe letter
                bubbles.takeLast(2) shouldBe bubbles.take(2)
                ticks(59)
                captions.last() shouldBe letter
                ticks(1)
                captions.last() shouldBe normal
                ticks(4)
                bubbles.takeLast(2) shouldBe listOf(" А я всё о ней. \n Уже и мозгов-то нет. ", "▼")
                captions shouldBe listOf(normal, letter, normal, letter, normal)
                ticks(60)
                verify { title.transformation = match { it.translation.y == .60f } }
                visuals.close()
            }
        }
    }

    "the first prisoner silences the relic until the last leaves, even mid-story or mid-hit" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val world = mockk<World>(relaxed = true)
                val feet = Location(world, -24.38, 67.0, -4.18, -90f, 0f)
                val cage = feet.clone().add(-3.0, 1.0, .0)
                val stocks = cage.clone().add(.0, .0, 9.0)
                every { world.getNearbyPlayers(feet, 10.0) } returns listOf(mockk<Player>())
                val live = mutableSetOf<Int>()
                val renderer = trackingPilloryRenderer(live)
                val labels = mutableListOf<PacketTextDisplay>()
                every { renderer.spawnText(any(), any()) } answers {
                    mockk<PacketTextDisplay>(relaxed = true).also(labels::add)
                }
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> error("stale retort") },
                    listOf(listOf("Начало", "Конец"))) { _, _ -> "Хлюп!" }
                fun ticks(count: Int) = repeat(count) { visuals.tick() }
                visuals.relic(feet, "addscoren")
                val title = labels.single()
                val bones = live.toSet()
                ticks(200)
                labels.size shouldBe 3
                visuals.show(PilloryKind.CAGE, cage, pilloryPrisoner(cage))
                verify { title.isVisibleByDefault = false }
                labels.drop(1).forEach { verify(exactly = 1) { it.remove() } }
                visuals.show(PilloryKind.STOCKS, stocks, pilloryPrisoner(stocks))
                visuals.hide(PilloryKind.CAGE)
                ticks(210)
                verify(exactly = 0) { title.isVisibleByDefault = true }
                val head = PilloryRelic.head(feet)
                val hand = head.clone().add(4.0, .0, .0)
                val mud = PilloryThrow.MANURE
                val contact = OriginPilloryMotion(mud, hand.jobPoint(), head.jobPoint()).hitTick
                visuals.throwAtRelic(mud, hand, head)
                ticks(contact + 30)
                labels.size shouldBe 3
                visuals.hide(PilloryKind.STOCKS)
                verify(exactly = 1) { title.isVisibleByDefault = true }
                (bones - live).size shouldBe 0
                (live - bones).size shouldBe 1
                ticks(199)
                labels.size shouldBe 3
                ticks(1)
                labels.size shouldBe 5

                visuals.throwAtRelic(mud, hand, head)
                ticks(contact + 25)
                val word = labels.last()
                labels.size shouldBe 6
                visuals.show(PilloryKind.CAGE, cage, pilloryPrisoner(cage))
                verify(exactly = 1) { word.remove() }
                visuals.hide(PilloryKind.CAGE)
                ticks(30)
                labels.size shouldBe 6
                verify(exactly = 2) { world.playSound(any<Location>(), Sound.ENTITY_SKELETON_AMBIENT, any<Float>(), any<Float>()) }
                visuals.close()
                live.size shouldBe 0
            }
        }
    }

    "a moving rider is where the tomato lands even if the seat starts after launch" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("square")
                val feet = Location(world, -27.0, 68.0, 1.0, -90f, 0f)
                val hand = feet.clone().add(6.0, .85, .0)
                for (kind in listOf(PilloryKind.SPIN, PilloryKind.DUNK)) {
                    val start = kind.chairPosition(feet, 0).add(.32, .69, .0)
                    val item = PilloryThrow.TOMATO
                    val contact = OriginPilloryMotion(item, hand.jobPoint(), start.jobPoint()).hitTick
                    val renderer = trackingPilloryRenderer(mutableSetOf())
                    val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> "Опять?!" }) { _, _ -> "Получай!" }
                    visuals.show(kind, feet, pilloryPrisoner(feet))
                    val fruit = mockk<PacketBlockDisplay>(relaxed = true)
                    every { renderer.spawnBlock(match { it.distanceSquared(hand) < 1e-8 }, any()) } returns fruit
                    visuals.throwAt(kind, item, hand, start, pilloryPrisoner(hand))
                    visuals.tick()
                    for (tick in 1 until contact - 1) {
                        visuals.animate(kind, feet, tick)
                        visuals.tick()
                    }
                    val expected = kind.chairPosition(feet, contact - 1).add(.32, .69, .0)
                    verify { fruit.teleport(match { it.distanceSquared(expected) < 1e-8 }) }
                    visuals.close()
                }
            }
        }
    }

    "projectiles use their own sweep for every pose through contact and cleanup" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("square")
                val hand = Location(world, -19.0, 67.84, .5)
                val target = Location(world, -24.0, 67.8, -3.1)
                val props = mutableSetOf<Int>()
                val airborne = mutableSetOf<Int>()
                val shots = trackingPilloryRenderer(airborne)
                val visuals = OriginPilloryVisuals(trackingPilloryRenderer(props), shots, { _, _ -> "" }) { _, _ -> "" }
                visuals.supplies(hand, target)
                val piles = props.toSet()
                val fruit = mockk<PacketBlockDisplay>(relaxed = true)
                val poses = mutableListOf<Location>()
                every { shots.spawnBlock(match { it.distanceSquared(hand) < 1e-8 }, any()) } returns fruit
                every { fruit.teleport(capture(poses)) } returns Unit
                val motion = OriginPilloryMotion(PilloryThrow.TOMATO, hand.jobPoint(), target.jobPoint())
                var hits = 0
                visuals.throwAtPlayer(PilloryThrow.TOMATO, hand, target) { hits++ }
                visuals.flightStatus().startsWith("airborne=1 bursts=0 launched=1 landed=0 ") shouldBe true
                verify { fruit.teleportDuration = 1; fruit.interpolationDuration = 1 }
                verify(exactly = 0) {
                    shots.createDetailGroup(any(), any(), any(), any(), any())
                    shots.createAudienceGroup(any())
                    fruit.audienceGroup = any()
                }
                for (tick in 1 until motion.hitTick) {
                    visuals.tick()
                    poses.size shouldBe tick
                    poses.last().jobPoint() shouldBe motion.frame(tick).first().at
                    hits shouldBe 0
                }
                visuals.tick()
                hits shouldBe 1
                visuals.flightStatus().startsWith("airborne=0 bursts=1 launched=1 landed=1 ") shouldBe true
                verify(exactly = 1) { fruit.remove() }
                airborne.isNotEmpty() shouldBe true
                visuals.miss(PilloryThrow.MANURE, hand.clone().add(1.0, .0, .0), target)
                props shouldBe piles
                repeat(25) { visuals.tick() }
                hits shouldBe 1
                airborne.isEmpty() shouldBe true
                visuals.flightStatus().startsWith("airborne=0 bursts=0 launched=2 landed=2 ") shouldBe true
                props shouldBe piles
                visuals.close()
                props.isEmpty() shouldBe true
            }
        }
    }

    "a board throw trips the dunk chair once at contact and cannot follow a replacement prisoner" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("square")
                val feet = Location(world, -25.0, 68.0, 1.0, -90f, 0f)
                val hand = feet.clone().add(5.0, .85, .0)
                val board = PilloryDunk.target(feet)
                val duration = OriginPilloryMotion(PilloryThrow.TOMATO, hand.jobPoint(), board.jobPoint()).hitTick
                val kind = PilloryKind.DUNK
                val live = mutableSetOf<Int>()
                val renderer = trackingPilloryRenderer(live)
                val splash = mockk<PacketTextDisplay>(relaxed = true)
                every { renderer.spawnText(any(), any()) } returns splash
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> error("Board hit provoked a reply") }) { _, _ ->
                    error("Board hit triggered a body quip")
                }
                fun tick() = visuals.tick { _, _ -> error("Board hit counted as a body hit") }
                var hits = 0
                visuals.show(kind, feet, pilloryPrisoner(feet))
                val resting = live.toSet()
                visuals.throwAtBoard(hand, board) { hits++ }
                (live - resting).size shouldBe originPilloryItem(PilloryThrow.TOMATO).size
                repeat(duration - 1) { tick() }
                visuals.boardPending() shouldBe true
                hits shouldBe 0
                tick()
                visuals.boardPending() shouldBe false
                hits shouldBe 1
                repeat(9) { tick() }
                hits shouldBe 1
                live shouldBe resting
                verify(exactly = 0) { renderer.spawnText(any(), any()) }

                visuals.throwAtBoard(hand, board) { error("Cancelled throw hit the next prisoner") }
                tick()
                visuals.show(kind, feet, pilloryPrisoner(feet))
                visuals.boardPending() shouldBe false
                repeat(duration) { tick() }
                visuals.animate(kind, feet, PilloryDunk.SPLASH)
                verify(exactly = 1) { renderer.spawnText(any(), any()) }
                visuals.hide(kind)
                visuals.animate(kind, feet, PilloryDunk.SPLASH)
                verify(exactly = 1) { splash.remove() }
                live.size shouldBe 0

                visuals.show(PilloryKind.SPIN, feet, pilloryPrisoner(feet))
                val rotor = live.toSet()
                visuals.animate(PilloryKind.SPIN, feet, PillorySpin.DURATION / 2)
                live shouldBe rotor
                repeat(2) { visuals.close() }
                live.size shouldBe 0
            }
        }
    }

    "release cancels only that prisoner's flight and shutdown removes every remaining display once" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = paper.addSimpleWorld("square")
                val live = mutableSetOf<Int>()
                val renderer = trackingPilloryRenderer(live)
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> "Опять?!" }) { item, _ -> item.name }
                val tomatoes = Location(world, 17.5, 67.0, 22.5)
                val manure = Location(world, 13.5, 67.0, 22.5)
                val cage = Location(world, 15.5, 67.0, 25.5)
                val hanging = Location(world, 10.5, 67.0, 25.5)
                val hand = Location(world, 15.0, 67.84, 20.5)
                val high = hanging.clone().add(.0, 2.34, -.32)
                val prisoner = pilloryPrisoner(cage)
                val thrower = pilloryPrisoner(hand)

                visuals.supplies(tomatoes, manure)
                val piles = live.toSet()
                piles.size shouldBe 2 * (originPilloryPile(PilloryThrow.TOMATO, tomatoes).size +
                    originPilloryPile(PilloryThrow.MANURE, manure).size)
                visuals.supplies(tomatoes, manure)
                live shouldBe piles
                visuals.show(PilloryKind.CAGE, cage, prisoner)
                val stationary = live.toSet()
                val low = cage.clone().add(.0, 1.31, -.32)
                visuals.throwAt(PilloryKind.CAGE, PilloryThrow.MANURE, hand, low, thrower)
                val keep = live.toSet()
                (keep - stationary).size shouldBe originPilloryItem(PilloryThrow.MANURE).size
                visuals.show(PilloryKind.HANGING, hanging, pilloryPrisoner(hanging))
                visuals.throwAt(PilloryKind.HANGING, PilloryThrow.TOMATO, hand, high, thrower)
                val both = live.toSet()
                (both - keep).size shouldBe originPilloryFrame(PilloryKind.HANGING, hanging).size +
                    originPilloryItem(PilloryThrow.TOMATO).size
                repeat(2) { visuals.tick() }
                live shouldBe both

                repeat(2) { visuals.hide(PilloryKind.HANGING) }
                visuals.throwAt(PilloryKind.HANGING, PilloryThrow.TOMATO, hand, high, thrower)
                live shouldBe keep
                val hits = mutableListOf<Pair<PilloryKind, List<PilloryThrow>>>()
                repeat(22) { visuals.tick { kind, shot -> hits += kind to shot.stains } }
                hits shouldBe listOf(PilloryKind.CAGE to listOf(PilloryThrow.MANURE))
                val stained = live.toSet()
                val mark = originPilloryStain(PilloryKind.CAGE, PilloryThrow.MANURE, 0)
                (stained - stationary).size shouldBe mark.worn.size + mark.fixed.size
                (stationary - stained).size shouldBe 0
                visuals.throwAt(PilloryKind.CAGE, PilloryThrow.TOMATO, hand, low, thrower)
                repeat(2) { visuals.clearFlights() }
                repeat(22) { visuals.tick { _, _ -> error("cancelled throw left a stain") } }
                live shouldBe stained
                repeat(2) { visuals.clearSupplies() }
                live shouldBe stained - piles

                visuals.supplies(tomatoes, manure)
                visuals.throwAt(PilloryKind.CAGE, PilloryThrow.TOMATO, hand, low, thrower)
                repeat(2) { visuals.close() }
                live.size shouldBe 0
                verify(exactly = 0) { renderer.close() }
                world.entities.isEmpty() shouldBe true
            }
        }
    }

    "stains stay on clothing, cheeks and sleeves with distinct seated and crouching pivots" {
        val still = PilloryPose(0f, 0f, 0f, crouching = false, seated = false)
        val crouched = still.copy(crouching = true)
        val seated = still.copy(seated = true)
        val head = PillorySurface.HEAD
        val shirt = PillorySurface.SHIRT
        val sleeve = PillorySurface.SLEEVE
        (abs(still.on(shirt).center.y - crouched.on(shirt).center.y - .3125) < 1e-6) shouldBe true
        (crouched.on(head).center.y < crouched.on(shirt).center.y) shouldBe true
        seated.on(shirt) shouldBe still.on(shirt)
        (seated.on(sleeve).rotation.x < -.3f) shouldBe true
        val glance = still.copy(headYaw = 90f, pitch = 30f)
        glance.on(shirt) shouldBe still.on(shirt)
        val look = glance.on(head).rotation.transform(org.joml.Vector3f(0f, 0f, 1f))
        (look.x < -.86f && abs(look.y + .5f) < 1e-5) shouldBe true
        for (kind in PilloryKind.entries) {
            for (item in PilloryThrow.entries) {
                val layers = (0..2).map { originPilloryStain(kind, item, it) }
                layers.map { it.surface } shouldBe listOf(shirt, head, sleeve)
                (layers.sumOf { it.worn.size + it.fixed.size } <= 14) shouldBe true
                for (p in layers[1].worn) {
                    val low = p.center.y - p.size.y / 2
                    val high = p.center.y + p.size.y / 2
                    (low > .25 || high < .15 || abs(p.center.x) - p.size.x / 2 > .181) shouldBe true
                }
            }
        }
    }

    "each colour saturates independently, follows only its limb and restores on rejoin" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val at = Location(paper.addSimpleWorld("square"), 15.5, 67.0, 25.5)
                val prisoner = pilloryPrisoner(at)
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val displays = mutableListOf<PacketBlockDisplay>()
                every { renderer.spawnBlock(any(), any()) } answers {
                    mockk<PacketBlockDisplay>(relaxed = true).also(displays::add)
                }
                val kind = PilloryKind.CAGE
                val marks = OriginPilloryStains(renderer, kind, at, prisoner)
                val saved = mutableListOf<PilloryThrow>()
                for (item in PilloryThrow.entries) {
                    repeat(item.stainLimit()) {
                        saved += item
                        marks.add(item) shouldBe saved
                    }
                    val count = displays.size
                    marks.add(item) shouldBe null
                    displays.size shouldBe count
                }
                val total = displays.size
                (total in 29..64) shouldBe true
                val first = originPilloryStain(kind, PilloryThrow.TOMATO, 0)
                val shirt = displays.first()
                val fixed = displays[first.worn.size]
                val head = displays[first.worn.size + first.fixed.size]
                val id = prisoner.uniqueId
                verify { shirt.attachTo(prisoner); head.attachTo(prisoner) }
                verify(exactly = 0) { shirt.hideFrom(id) }
                verify(exactly = 0) { fixed.attachTo(prisoner) }
                repeat(5) { marks.tick() }
                every { prisoner.yaw } returns 90f
                marks.tick()
                verify(exactly = 2) { shirt.transformation = any() }
                verify(exactly = 3) { head.transformation = any() }
                every { prisoner.pose } returns Pose.SNEAKING
                marks.tick()
                verify(exactly = 3) { shirt.transformation = any() }
                verify(exactly = 4) { head.transformation = any() }
                every { prisoner.height } returns 1.5
                marks.tick()
                verify(exactly = 4) { shirt.transformation = any() }
                verify(exactly = 5) { head.transformation = any() }
                verify(exactly = 2) { fixed.transformation = any() }
                marks.close()
                val visuals = OriginPilloryVisuals(renderer, renderer, { _, _ -> "Опять?!" }) { item, _ -> item.name }
                val frameSize = originPilloryFrame(kind, at).size
                visuals.show(kind, at, pilloryPrisoner(at), saved)
                displays.size shouldBe frameSize + 2 * total
                visuals.show(kind, at, pilloryPrisoner(at))
                displays.size shouldBe 2 * (frameSize + total)
                visuals.close()
                displays.forEach { verify(exactly = 1) { it.remove() } }
            }
        }
    }

    "the same blotches clear armour and stay anchored at both edges of the helmet" {
        val pose = PilloryPose(0f, 0f, 0f, crouching = false, seated = false, helmet = true, chestplate = true)
        val texel = .9375 / 16
        for (item in PilloryThrow.entries) for (index in 0..2) {
            val stain = originPilloryStain(PilloryKind.CAGE, item, index)
            val shift = pose.on(stain.surface, item).center
            val head = stain.surface == PillorySurface.HEAD
            val face = if (head) 5 * texel else 3 * texel
            val front = stain.worn.first()
            val z = front.center.z + shift.z
            (z - front.size.z / 2 < face && z + front.size.z / 2 > face) shouldBe true
            if (head) {
                val side = stain.worn[2]
                val x = abs(side.center.x + shift.x)
                (x - side.size.x / 2 < face && x + side.size.x / 2 > face) shouldBe true
            }
        }
    }
})

private class PilloryBlockPose(private val at: Location) {
    private var width = 0f
    private var height = 0f
    private var range = 0f
    private lateinit var pose: Transformation
    private var previous: Transformation? = null

    fun display() = mockk<PacketBlockDisplay>(relaxed = true).also { display ->
        every { display.teleport(any()) } answers { error("A shared display anchor moved") }
        every { display.transformation = any() } answers { pose = firstArg() }
        every { display.displayWidth = any() } answers { width = firstArg() }
        every { display.displayHeight = any() } answers { height = firstArg() }
        every { display.viewRange = any() } answers { range = firstArg() }
    }

    fun visibleFrom(eye: JobPoint, scale: Double): Boolean {
        val offset = eye - at.jobPoint()
        val distance = range * 64.0 * scale
        return offset.dot(offset) < distance * distance
    }

    fun checkPose(part: JobPart, base: JobPoint) {
        check(at.jobPoint().near(base, 1e-8) && width == 4f && height == 4f && range == PLAZA_PART_RANGE)
        val old = previous ?: pose
        // The client interpolates rotation and translation separately. The culling box follows
        // the packet position, so test its local coordinates even between the two keyframes.
        for (t in listOf(.25f, .5f, .75f, 1f)) {
            val matrix = Matrix4f().translation(Vector3f(old.translation).lerp(pose.translation, t))
                .rotate(Quaternionf(old.leftRotation).slerp(pose.leftRotation, t))
                .scale(pose.scale).rotate(pose.rightRotation)
            for (i in 0..7) {
                val p = Vector3f((i and 1).toFloat(), (i shr 1 and 1).toFloat(), (i shr 2).toFloat())
                // The iron chain is two crossed, three-texel-wide strips. The rest of its cube is air.
                if (part.material == Material.IRON_CHAIN) {
                    p.x = .5f + (p.x - .5f) * 3f / 16f
                    p.z = .5f + (p.z - .5f) * 3f / 16f
                }
                val corner = matrix.transformPosition(Vector3f(p))
                check(abs(corner.x) <= width / 2 && abs(corner.z) <= width / 2 && corner.y in 0f..height) { part.key }
                if (t == 1f) {
                    val expected = p.sub(.5f, .5f, .5f).mul(part.width.toFloat(), part.height.toFloat(), part.depth.toFloat())
                        .rotate(part.rotation())
                    val world = at.jobPoint().offset(corner.x.toDouble(), corner.y.toDouble(), corner.z.toDouble())
                    check(world.near(part.at.offset(expected.x.toDouble(), expected.y.toDouble(), expected.z.toDouble()), 1e-6)) { part.key }
                }
            }
        }
        previous = pose
    }
}

private fun trackingPilloryRenderer(live: MutableSet<Int>): PaperPacketDisplays {
    var spawned = 0
    val renderer = mockk<PaperPacketDisplays>(relaxed = true)
    every { renderer.spawnBlock(any(), any()) } answers {
        val id = ++spawned
        live += id
        mockk<PacketBlockDisplay>(relaxed = true).also { display ->
            every { display.remove() } answers { check(live.remove(id)) { "Removed display $id twice" } }
        }
    }
    return renderer
}

private fun pilloryPrisoner(at: Location) = mockk<Player>(relaxed = true) {
    every { location } answers { at.clone() }
    every { height } returns 1.8
    every { eyeHeight } returns 1.62
    every { uniqueId } returns UUID.randomUUID()
    every { pose } returns Pose.STANDING
    every { inventory.helmet } returns ItemStack.empty()
    every { inventory.chestplate } returns ItemStack.empty()
}
