package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PlayerArmSwingEvent
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Display
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import org.bukkit.util.RayTraceResult
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.util.TextUtils
import java.nio.file.Files
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val benchReader = JobPoint(46.65, 71.0, -35.6)
private val scribeReader = JobPoint(42.74, 71.0, -35.97)
internal val jobClickActions = listOf(
    Action.LEFT_CLICK_BLOCK to Action.LEFT_CLICK_AIR,
    Action.RIGHT_CLICK_BLOCK to Action.RIGHT_CLICK_AIR,
)

private fun charmConfig(): Config {
    val file = Files.createTempFile("origin-charms", ".yml")
    try {
        OriginCharmsLayout::class.java.getResourceAsStream("/modules/origin-charms.yml")!!.use { Files.write(file, it.readBytes()) }
        return Config(file.parent, file.fileName.toString())
    } finally {
        Files.deleteIfExists(file)
    }
}

class OriginCharmsTest : StringSpec({
    val layout = OriginCharmsLayout(charmConfig())

    "glint follows the requested book and stops on aim or transfer, then follows the actual item" {
        val book = OriginCharmsCase(layout, CharmOrder.MINER, Random(2))
        val aim = checkNotNull(book.glint(null))
        aim.x shouldBe layout.bench.bays[book.requested].x
        book.glint((book.requested + 1) % 3) shouldBe aim
        book.glint(book.requested) shouldBe null
        book.tap(book.requested) shouldBe true
        book.glint(null)?.x shouldBe layout.bench.lapis.x
        book.glint(CHARM_LAPIS) shouldBe null
        book.tap(CHARM_LAPIS) shouldBe true
        book.glint(null) shouldBe null
        repeat(layout.transfer) { book.advance() }
        book.glint(null)?.x shouldBe layout.bench.work.x
        book.glint(CHARM_ITEM) shouldBe null
        book.tap(CHARM_ITEM) shouldBe true
        book.glint(null) shouldBe null
    }

    "disabled by default and restricted to the configured Spawn hall and its floor" {
        val spawn = charmConfig().apply { setBoolean("enabled", true) }
        val charms = charmConfig()
        OriginCharmsModule.enabled(spawn, charms) shouldBe false
        charms.setBoolean("enabled", true)
        OriginCharmsModule.enabled(spawn, charms) shouldBe true
        spawn.setBoolean("enabled", false)
        OriginCharmsModule.enabled(spawn, charms) shouldBe false
        spawn.setBoolean("enabled", true)
        spawn.setString("world", "world")
        charms.setString("world", "world")
        OriginCharmsModule.enabled(spawn, charms) shouldBe false
        layout.contains(JobPoint(45.5, 71.0, -25.5)) shouldBe false
        layout.contains(layout.table.offset(dy = 5.0)) shouldBe false
        layout.contains(JobPoint(48.5, 71.0, -28.7)) shouldBe true
        layout.contains(benchReader) shouldBe true
        layout.contains(scribeReader) shouldBe true
    }

    "the shared L fits between the window wall, the stair post and the open aisle" {
        val bench = layout.bench
        val pieces = bench.furniture.associateBy { it.key }
        val desk = pieces.getValue("counter")
        val wing = pieces.getValue("return")
        (desk.at.z - desk.depth / 2).let { (it in -39.0..-38.90) shouldBe true }
        (desk.width >= 4.0 && desk.depth >= 1.5) shouldBe true
        (desk.at.x + desk.width / 2).let { (it in 48.90..49.0) shouldBe true }
        // The open oak trapdoor in the corner at (48,71,-36) occupies the last 3/16 of X.
        (wing.at.x + wing.width / 2).let { (it in 48.70..48.8125) shouldBe true }
        (wing.at.z + wing.depth / 2).let { (it in -35.50..-35.05) shouldBe true }
        (abs(desk.at.z + desk.depth / 2 - wing.at.z + wing.depth / 2) < 1e-6) shouldBe true
        for (key in listOf("leg-1", "leg1", "bank", "toe")) {
            val leg = pieces.getValue(key)
            (leg.at.y - leg.height / 2) shouldBe 71.0
        }
        val rail = pieces.getValue("rail")
        for (pos in bench.bays) {
            val ink = OriginCharmsBench.inscription(pos)
            (ink.z - (rail.at.z + rail.depth / 2) in 0.004..0.008) shouldBe true
            (ink.y >= rail.at.y - rail.height / 2 && ink.y + .09 < rail.at.y + rail.height / 2) shouldBe true
        }
        val books = OriginCharmsCase(layout, CharmOrder.MINER, Random(2)).parts().filter { it.label != null }
        for (x in listOf(46.13, 46.65, 47.25)) for (z in listOf(-35.6, -36.5)) {
            val eye = JobPoint(x, 72.62, z)
            bench.facesReader(eye) shouldBe true
            for (target in bench.bays + bench.lapis + bench.work) eye.near(target, layout.reach) shouldBe true
            for (book in books) for (side in listOf(-.415, .0, .415)) {
                for (p in listOf(book.at, OriginCharmsBench.inscription(book.at).offset(dy = .04))) {
                    val ray = p.offset(dx = side) - eye
                    books.mapNotNull { it.hit(eye, ray, layout.reach)?.let { dist -> dist to it } }
                        .minBy { it.first }.second shouldBe book
                }
            }
        }
    }

    "the press brings the die into contact with the lapis above its plate and rises for handover" {
        val case = OriginCharmsCase(layout, CharmOrder.FISHER, Random(5))
        val bench = layout.bench
        val plate = bench.furniture.single { it.key == "anvil" }
        val up = case.parts().single { it.key == "die" }
        case.parts().filter { it.glow != null }.associate { it.key to it.glow } shouldBe
            mapOf("lid${case.requested}" to 0xffdc79)
        case.tap(case.requested) shouldBe true
        case.parts().filter { it.glow != null }.map { it.key }.toSet() shouldBe setOf("lapis", "knob")
        val lapis = case.parts().single { it.key == "lapis" }
        lapis.at shouldBe bench.lapis
        lapis.target shouldBe CHARM_LAPIS
        (abs(lapis.at.y - lapis.height / 2 - (plate.at.y + plate.height / 2)) < .002) shouldBe true
        case.tap(CHARM_LAPIS) shouldBe true
        var closest = Double.MAX_VALUE
        repeat((layout.transfer + layout.frame - 1) / layout.frame) {
            case.stage shouldBe CharmStage.ENCHANTING
            val parts = case.parts()
            parts.none { it.glow != null } shouldBe true
            val die = parts.single { it.key == "die" }
            val stone = parts.single { it.key == "lapis" }
            val dieBottom = die.at.y - die.height / 2
            val clearance = dieBottom - (stone.at.y + stone.height / 2)
            (dieBottom > plate.at.y + plate.height / 2) shouldBe true
            (clearance >= -.001) shouldBe true
            closest = minOf(closest, clearance)
            case.advance()
        }
        (closest < .001) shouldBe true
        case.stage shouldBe CharmStage.HANDOVER
        val handover = case.parts()
        handover.single { it.key == "die" } shouldBe up
        val result = handover.single { it.target == CHARM_ITEM }
        result.at shouldBe bench.work
        handover.filter { it.glow != null } shouldBe listOf(result)
        case.tap(CHARM_ITEM) shouldBe true
        case.parts().none { it.glow != null } shouldBe true
    }

    "only the chosen cover swings around its hinge while the pages and customer's helmet stay put" {
        val case = OriginCharmsCase(layout, CharmOrder.DIVER, Random(7))
        val before = case.parts().associateBy { it.key }
        val chosen = case.requested
        val coverKey = "lid$chosen"
        fun hinge(cover: JobPart) = cover.at.offset(
            dx = -cover.width / 2 * cos(cover.yaw), dz = cover.width / 2 * sin(cover.yaw),
        )
        val closed = before.getValue(coverKey)
        val pivot = hinge(closed)
        val helmet = before.getValue("item")
        helmet.material shouldBe Material.TURTLE_HELMET
        helmet.at shouldBe layout.bench.work
        val fixedKeys = (0..2).flatMap { listOf("spine$it", "binding-back$it", "lid$it") } - coverKey
        fun verifyShelf() {
            val parts = case.parts().associateBy { it.key }
            for (slot in 0..2) parts.getValue("book$slot").at shouldBe layout.bench.bays[slot]
            for (key in fixedKeys) parts.getValue(key) shouldBe before.getValue(key)
            hinge(parts.getValue(coverKey)).near(pivot, 1e-6) shouldBe true
            parts.getValue("item").at shouldBe helmet.at
        }
        case.tap(chosen) shouldBe true
        val selected = case.parts().single { it.key == coverKey }
        selected.at.near(closed.at, 1e-6) shouldBe true
        abs(selected.yaw - closed.yaw) shouldBe 0.0
        case.advance()
        val opening = case.parts().single { it.key == coverKey }
        (opening.yaw < closed.yaw) shouldBe true
        verifyShelf()
        case.tap(CHARM_LAPIS) shouldBe true
        case.parts().single { it.key == coverKey } shouldBe opening
        repeat((layout.transfer + layout.frame - 1) / layout.frame) {
            case.advance()
            verifyShelf()
        }
        case.stage shouldBe CharmStage.HANDOVER
        (abs(case.parts().single { it.key == coverKey }.yaw - closed.yaw) > 2.0) shouldBe true
        case.parts().single { it.target == CHARM_ITEM }.at shouldBe helmet.at
    }

    "scribing accepts either page first, finishes each stroke once and hands over only a closed book" {
        for (key in listOf("ink", "page", "last-page", "give-book")) {
            TextUtils.plain(layout.line(key)).includesJobClickButtons() shouldBe true
        }
        for (first in 0..1) {
            val case = OriginCharmsCase(layout, CharmOrder.DIVER, scribing = true)
            case.stage shouldBe CharmStage.INK
            case.glint(null) shouldBe layout.scribe.ink
            case.glint(CHARM_INK) shouldBe null
            case.tap(CHARM_PAGE) shouldBe false
            case.tap(CHARM_INK) shouldBe true
            case.tap(CHARM_INK) shouldBe false
            case.tap(CHARM_ITEM) shouldBe false
            for (index in listOf(first, 1 - first)) {
                case.stage shouldBe CharmStage.PAGE
                val targets = case.parts().mapNotNull { it.target }.toSet()
                if (index == first) {
                    targets shouldBe setOf(CHARM_PAGE, CHARM_PAGE + 1)
                    case.glint(null) shouldBe layout.scribe.page(0)
                } else {
                    targets shouldBe setOf(CHARM_PAGE + index)
                    case.tap(CHARM_PAGE + first) shouldBe false
                    case.glint(null) shouldBe layout.scribe.page(index)
                }
                case.glint(CHARM_PAGE + index) shouldBe null
                case.tap(CHARM_PAGE + index) shouldBe true
                repeat(WRITE_TICKS / layout.frame) {
                    case.stage shouldBe CharmStage.WRITING
                    case.glint(null) shouldBe null
                    case.tap(CHARM_PAGE + 1 - index) shouldBe false
                    case.parts().all { it.target == null } shouldBe true
                    case.advance()
                }
            }
            repeat(BIND_TICKS / layout.frame) {
                case.stage shouldBe CharmStage.BINDING
                case.glint(null) shouldBe null
                case.tap(CHARM_ITEM) shouldBe false
                case.advance()
            }
            case.stage shouldBe CharmStage.HANDOVER
            case.glint(CHARM_ITEM) shouldBe null
            case.parts().mapNotNull { it.target }.toSet() shouldBe setOf(CHARM_ITEM)
            case.tap(CHARM_ITEM) shouldBe true
            case.tap(CHARM_ITEM) shouldBe false
            case.parts() shouldBe layout.scribe.idle
        }
    }

    "the tilted sheets pick only the visible side of the spine even when viewed diagonally" {
        val case = OriginCharmsCase(layout, CharmOrder.MINER, scribing = true)
        case.tap(CHARM_INK) shouldBe true
        val pages = case.parts().filter { it.target != null }
        val desk = layout.scribe
        for (eye in listOf(scribeReader.offset(dy = 1.62), JobPoint(41.35, 72.62, -35.90), JobPoint(43.83, 72.62, -36.1))) {
            desk.facesReader(eye) shouldBe true
            for (page in pages) {
                for (u in listOf(-.48, .0, .48)) for (v in listOf(-.48, .0, .48)) {
                    val delta = page.rotation().transform(org.joml.Vector3f(
                        (page.width * u).toFloat(), (page.height * v).toFloat(), (page.depth * .5).toFloat()))
                    val point = page.at.offset(delta.x.toDouble(), delta.y.toDouble(), delta.z.toDouble())
                    val ray = point - eye
                    pages.mapNotNull { p -> p.hit(eye, ray)?.let { it to p.target } }
                        .minByOrNull { it.first }?.second shouldBe page.target
                }
            }
        }
        desk.facesReader(desk.book.offset(dz = -.7)) shouldBe false
        pages.all { it.hit(benchReader.offset(dy = 1.62), it.at - benchReader.offset(dy = 1.62)) == null } shouldBe true
    }

    "public props remain on exit and are removed only when the room closes" {
        val fixture = CharmFixture(layout)
        fixture.use { f ->
            val sharedParts = layout.bench.furniture + layout.scribe.furniture + layout.scribe.idle + layout.bench.idle
            sharedParts.all { it.brightness == null } shouldBe true
            f.shared.map(f::position).groupingBy { it }.eachCount() shouldBe
                sharedParts.map { it.at }.groupingBy { it }.eachCount()
            f.resting.map(f::position) shouldBe layout.bench.idle.map { it.at }
            f.scribeResting.map(f::position) shouldBe layout.scribe.idle.map { it.at }
            f.shared.none { it is PacketTextDisplay } shouldBe true
            val case = f.start()
            case.parts().filter { it.block }.all { it.brightness == null } shouldBe true
            val labels = f.handles.filterIsInstance<PacketTextDisplay>()
            labels.size shouldBe 3
            labels.forEach { display -> verify(exactly = 1) { display.billboard = Display.Billboard.FIXED } }
            val book = layout.bench.bays[case.requested]
            f.strike(OriginCharmsBench.inscription(book).offset(dy = .036))
            case.stage shouldBe CharmStage.LAPIS
            val kept = labels.single { f.position(it) == OriginCharmsBench.inscription(book) }
            for (label in labels) verify(exactly = if (label == kept) 0 else 1) { label.remove() }
            f.swap(false) shouldBe true
            verify(exactly = 1) { kept.remove() }
            f.shared.forEach { display ->
                verify(exactly = 1) { display.isVisibleByDefault = true }
                verify(exactly = 1) { display.pauseWhenNotObserved = false }
                verify(exactly = 0) { display.remove() }
            }
        }
        fixture.shared.forEach { display -> verify(exactly = 1) { display.remove() } }
    }

    "the right idle is restored when the order switches left, and F restores the left idle" {
        CharmFixture(layout).use { f ->
            val tableOrder = f.start()
            tableOrder.scribing shouldBe false
            tableOrder.stage shouldBe CharmStage.BOOK
            f.resting.forEach { display -> verify(exactly = 1) { display.hideFrom(f.id) } }
            f.scribeResting.forEach { display -> verify(exactly = 0) { display.hideFrom(f.id) } }
            val completed = mutableListOf<UUID>()
            repeat(3) { n ->
                val order = checkNotNull(f.game.currentCase(f.id))
                order.scribing shouldBe false
                TextUtils.plain(f.player.bossBars.single().name()).contains("${n + 1}/3") shouldBe true
                f.complete(order)
                completed += order.id
                f.clock.tick(layout.result + layout.frame.toLong())
            }
            val scribeOrder = checkNotNull(f.game.currentCase(f.id))
            scribeOrder.scribing shouldBe true
            scribeOrder.stage shouldBe CharmStage.INK
            f.resting.forEach { display -> verify(exactly = 1) { display.showTo(f.id) } }
            f.scribeResting.forEach { display -> verify(exactly = 1) { display.hideFrom(f.id) } }
            f.aim(scribeOrder.focus(), scribeReader)
            f.strike(layout.scribe.ink, scribeReader, Action.RIGHT_CLICK_AIR)
            f.clock.tick(layout.clickGap.toLong())
            f.strike(layout.scribe.page(1), scribeReader, Action.LEFT_CLICK_BLOCK)
            scribeOrder.stage shouldBe CharmStage.WRITING
            f.swap(false) shouldBe true
            f.clock.tick(100)
            f.paid shouldBe completed
            f.game.currentCase(f.id) shouldBe null
            f.player.bossBars.isEmpty() shouldBe true
            f.resting.forEach { display -> verify(exactly = 1) { display.showTo(f.id) } }
            f.scribeResting.forEach { display -> verify(exactly = 1) { display.showTo(f.id) } }
            f.shared.forEach { display -> verify(exactly = 0) { display.remove() } }
            f.handles.forEach { display -> verify(exactly = 1) { display.remove() } }
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "the queue cycles through the whole catalogue without repeating at a reshuffle" {
        val deck = OriginJobDeck(CharmOrder.entries, Random(19))
        val orders = List(100 * CharmOrder.entries.size) { deck.draw() }
        orders.chunked(CharmOrder.entries.size).forEach { it.toSet() shouldBe CharmOrder.entries.toSet() }
        orders.zipWithNext().none { it.first == it.second } shouldBe true
    }

    "three readable choices, only the requested book and lapis make the item ready for a manual handover" {
        val random = Random(31)
        val positions = mutableSetOf<Int>()
        repeat(60) { index ->
            val order = CharmOrder.entries[index % CharmOrder.entries.size]
            val case = OriginCharmsCase(layout, order, random)
            positions += case.requested
            val initial = case.parts()
            val books = initial.filter { it.label != null }
            books.size shouldBe 3
            books.map { TextUtils.plain(checkNotNull(it.label)) }.toSet().size shouldBe 3
            val eye = benchReader.offset(dy = 1.62)
            for (book in books) {
                val slot = checkNotNull(book.target)
                val toCaption = OriginCharmsBench.inscription(book.at).offset(dy = .036) - eye
                books.filter { it.hit(eye, toCaption, layout.reach) != null }.single() shouldBe book
                if (slot != case.requested) case.tap(slot) shouldBe false
            }
            case.parts() shouldBe initial
            case.tap(CHARM_LAPIS) shouldBe false
            case.tap(case.requested) shouldBe true
            case.tap(case.requested) shouldBe false
            val chosen = case.parts().single { it.key == "book${case.requested}" }
            case.parts().filter { it.label != null }.single() shouldBe chosen
            chosen.at shouldBe books[case.requested].at
            chosen.label shouldBe books[case.requested].label
            case.advance()
            case.tap(CHARM_LAPIS) shouldBe true
            case.stage shouldBe CharmStage.ENCHANTING
            repeat((layout.transfer - 1) / layout.frame) {
                case.advance()
                case.tap(CHARM_ITEM) shouldBe false
                case.parts().none { it.target != null } shouldBe true
            }
            case.advance()
            repeat(50) { case.advance() }
            case.stage shouldBe CharmStage.HANDOVER
            case.parts().filter { it.label != null }.single() shouldBe chosen
            case.parts().single { it.target == CHARM_ITEM }.material shouldBe order.material
            case.tap(case.requested) shouldBe false
            case.tap(CHARM_ITEM) shouldBe true
            case.stage shouldBe CharmStage.DELIVERED
            case.parts().none { it.label != null } shouldBe true
            case.tap(CHARM_ITEM) shouldBe false
        }
        positions shouldBe setOf(0, 1, 2)
    }

    "each order maps its book to the enchantment on the finished tool" {
        CharmFixture(layout).use {
            failOnUnsupportedMockBukkitOperation {
                for (order in CharmOrder.entries) {
                    val book = order.bookStack()
                    val enchant = order.enchantment()
                    (book.itemMeta as EnchantmentStorageMeta).storedEnchants shouldBe mapOf(enchant to 1)
                    val result = order.finishedStack()
                    result.type shouldBe order.material
                    result.enchantments shouldBe mapOf(enchant to 1)
                    layout.line("order-${order.key}")
                    layout.line("give-${order.key}")
                }
            }
        }
    }

    "only the master's confirmation can start a shift and delayed replies cannot resurrect one" {
        CharmFixture(layout).use { f ->
            f.aim(layout.table)
            f.swing() shouldBe false
            f.handles.isEmpty() shouldBe true
            f.busy = true
            f.game.beginShift(f.player) shouldBe false
            f.busy = false
            f.game.beginShift(f.player) shouldBe true
            f.game.beginShift(f.player) shouldBe false
            val stale = f.admit
            f.player.teleport(layout.table.offset(dy = 5.0).inWorld(f.world))
            stale(10)
            f.game.isWorking(f.id) shouldBe false
            f.game.beginShift(f.player) shouldBe false
            f.aim(layout.table)
            f.game.beginShift(f.player) shouldBe true
            stale(10)
            f.game.currentCase(f.id) shouldBe null
            f.swap(false) shouldBe true
            f.admit(10)
            f.game.isWorking(f.id) shouldBe false
            f.handles.isEmpty() shouldBe true
            f.game.beginShift(f.player) shouldBe true
            f.player.teleport(layout.table.offset(dy = 5.0).inWorld(f.world))
            f.swap(false) shouldBe false
            f.game.isWorking(f.id) shouldBe false
            verify(exactly = 3) { f.pay.finish(f.id, any()) }
        }
    }

    "looking at Iris after confirmation gives one direction, then the book prompt when facing the table" {
        CharmFixture(layout).use { f ->
            f.aim(JobPoint(43.47, 72.5, -37.89))
            f.player.gameMode = GameMode.SPECTATOR
            f.game.beginShift(f.player) shouldBe false
            f.player.gameMode = GameMode.ADVENTURE
            f.game.beginShift(f.player) shouldBe true
            f.admit(10)
            val order = checkNotNull(f.game.currentCase(f.id)).order
            fun lastCue() = generateSequence { f.player.nextActionBar() }.map(TextUtils::plain).last()
            lastCue() shouldBe "Стол справа · F — выход"
            f.aim(layout.table)
            f.clock.tick(12)
            val cue = lastCue()
            cue shouldBe TextUtils.plain(layout.line("book", order = order)) + " · F — выход"
            cue.includesJobClickButtons() shouldBe true
            f.game.stop(f.player) shouldBe true
        }
    }

    "looking at the shelf or press keeps the actual next gesture visible across the wide corner" {
        CharmFixture(layout).use { f ->
            val case = f.start()
            fun lastCue() = generateSequence { f.player.nextActionBar() }.map(TextUtils::plain).last()
            f.aim(layout.bench.bays[case.requested])
            f.swing() shouldBe true
            f.aim(layout.bench.bays.first())
            f.clock.tick(12)
            val pressCue = lastCue()
            pressCue shouldBe TextUtils.plain(layout.line("lapis", order = case.order)) + " · F — выход"
            pressCue.includesJobClickButtons() shouldBe true
            f.aim(layout.bench.lapis)
            f.swing() shouldBe true
            f.clock.tick(layout.transfer + 4L)
            val giveCue = lastCue()
            giveCue shouldBe TextUtils.plain(layout.line("give-${case.order.key}")) + " · F — выход"
            giveCue.includesJobClickButtons() shouldBe true
        }
    }

    "only the requested cover brightens on aim and resets as soon as the reader looks away" {
        CharmFixture(layout).use { f ->
            val case = f.start()
            val lid = case.parts().single { it.key == "lid${case.requested}" }
            val display = f.handles.single { f.position(it) == lid.at }
            f.aim(layout.bench.bays[case.requested])
            f.clock.tick(layout.frame.toLong())
            verify { display.glowColorOverride = Color.fromRGB(OriginJobFocus.NOW) }
            f.aim(layout.bench.bays[(case.requested + 1) % 3])
            f.clock.tick(layout.frame.toLong())
            verify(atLeast = 2) { display.glowColorOverride = Color.fromRGB(OriginJobFocus.NEXT) }
            case.stage shouldBe CharmStage.BOOK
        }
    }

    "only a main-hand hit is consumed by either button on a block or in the air" {
        for ((block, air) in jobClickActions) for (action in listOf(block, air)) CharmFixture(layout).use { f ->
            val case = f.start()
            val book = layout.bench.bays[case.requested]
            f.aim(book)
            f.interact(action, EquipmentSlot.OFF_HAND) shouldBe false
            f.swing(EquipmentSlot.OFF_HAND) shouldBe false
            case.stage shouldBe CharmStage.BOOK
            f.aim(benchReader.offset(dy = 6.0))
            f.interact(action) shouldBe false
            case.stage shouldBe CharmStage.BOOK
            f.aim(book)
            f.interact(action) shouldBe true
            case.stage shouldBe CharmStage.LAPIS
            f.aim(benchReader.offset(dy = 6.0))
            f.interact(Action.RIGHT_CLICK_AIR) shouldBe false
            f.swing()
            case.stage shouldBe CharmStage.LAPIS
        }
    }

    "the stone, handle bar and knob each accept a player's strike at the press" {
        for (key in listOf("lapis", "bar", "knob")) CharmFixture(layout).use { f ->
            val case = f.start()
            f.strike(OriginCharmsBench.inscription(layout.bench.bays[case.requested]).offset(dy = .036))
            f.clock.tick(layout.clickGap.toLong())
            val part = case.parts().single { it.key == key }
            part.target shouldBe CHARM_LAPIS
            f.strike(part.at)
            case.stage shouldBe CharmStage.ENCHANTING
            f.paid.isEmpty() shouldBe true
        }
    }

    "two workers can use the same table without sharing displays, state or receipts" {
        CharmFixture(layout).use { f ->
            val first = f.start()
            val split = f.handles.size
            val other = f.otherPlayer()
            f.game.beginShift(other) shouldBe true
            f.admit(10)
            val second = checkNotNull(f.game.currentCase(other.uniqueId))
            (first.id == second.id) shouldBe false
            val otherDisplays = f.handles.drop(split)
            otherDisplays.isNotEmpty() shouldBe true
            f.complete(first)
            f.swap(false) shouldBe true
            f.game.currentCase(other.uniqueId) shouldBe second
            second.stage shouldBe CharmStage.BOOK
            f.paid shouldBe listOf(first.id)
            for (display in f.resting) {
                verify(exactly = 1) { display.hideFrom(f.id) }
                verify(exactly = 1) { display.hideFrom(other.uniqueId) }
                verify(exactly = 1) { display.showTo(f.id) }
                verify(exactly = 0) { display.showTo(other.uniqueId) }
            }
            for (display in otherDisplays) {
                verify(exactly = 1) { display.showTo(other.uniqueId) }
                verify(exactly = 0) { display.showTo(f.id) }
                verify(exactly = 0) { display.remove() }
            }
            f.game.stop(other) shouldBe true
            otherDisplays.forEach { display -> verify(exactly = 1) { display.remove() } }
            f.resting.forEach { display -> verify(exactly = 1) { display.showTo(other.uniqueId) } }
        }
    }

    "a wall or a distant click cannot choose a book and a wrong choice preserves the same order" {
        CharmFixture(layout).use { f ->
            val case = f.start()
            val book = case.parts().single { it.target == case.requested }
            f.aim(book.at)
            f.world.obstruction = RayTraceResult(f.player.eyeLocation.toVector().add(f.player.eyeLocation.direction))
            f.swing() shouldBe false
            f.world.obstruction = null
            f.aim(book.at, layout.table.offset(dz = -.56))
            f.swing() shouldBe false
            case.stage shouldBe CharmStage.BOOK
            f.aim(book.at)
            val eye = f.player.eyeLocation.jobPoint()
            val ray = book.at - eye
            val behind = book.at - ray * (4.1 / kotlin.math.sqrt(ray.dot(ray)))
            f.aim(book.at, behind.offset(dy = -1.62))
            f.swing() shouldBe true
            case.stage shouldBe CharmStage.BOOK
            f.aim(case.parts().first { it.target != null && it.target != case.requested }.at)
            f.swing() shouldBe true
            case.stage shouldBe CharmStage.BOOK
            f.paid.isEmpty() shouldBe true
            f.complete(case)
            f.paid shouldBe listOf(case.id)
        }
    }

    "a delayed final credit stays visible before practice and leaving the floor frees the shift" {
        CharmFixture(layout).use { f ->
            lateinit var receipt: (Int) -> Unit
            every { f.pay.completed(any(), any(), any(), any()) } answers { receipt = arg(3) }
            val case = f.start()
            f.complete(case)
            f.clock.tick(90)
            case.stage shouldBe CharmStage.DELIVERED
            while (f.player.nextActionBar() != null) { /* discard the task prompts */ }
            every { f.pay.training(f.id) } returns true
            receipt(20)
            receipt(20)
            TextUtils.plain(checkNotNull(f.player.nextActionBar())) shouldBe "Заказ передан · +20💰 к смене"
            f.player.nextActionBar() shouldBe null
            f.clock.tick(10)
            f.game.currentCase(f.id) shouldBe case
            f.clock.tick(layout.result.toLong())
            fun bar() = TextUtils.plain(f.player.bossBars.single().name())
            bar().contains("Тренировка") shouldBe true
            every { f.pay.training(f.id) } returns false
            f.clock.tick(12)
            bar().contains("Тренировка") shouldBe false
            f.player.teleport(layout.table.offset(dy = 5.0).inWorld(f.world))
            f.clock.tick(layout.frame.toLong())
            f.game.isWorking(f.id) shouldBe false
            f.player.bossBars.isEmpty() shouldBe true
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "plain F works during a pending receipt and a later callback cannot start another order" {
        CharmFixture(layout).use { f ->
            lateinit var receipt: (Int) -> Unit
            every { f.pay.completed(any(), any(), any(), any()) } answers { receipt = arg(3) }
            f.complete(f.start())
            f.swap(false) shouldBe true
            receipt(20)
            f.clock.tick(40)
            f.game.isWorking(f.id) shouldBe false
            f.player.bossBars.isEmpty() shouldBe true
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "Survival and Creative players can complete three enchantments, three books and the next batch with either button and keep their inventory" {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) for ((block, air) in jobClickActions) CharmFixture(layout).use { f ->
            failOnUnsupportedMockBukkitOperation {
                f.player.gameMode = mode
                val held = ItemStack(Material.LAPIS_LAZULI, 3)
                val off = ItemStack(Material.BOOK, 2)
                f.player.inventory.setItemInMainHand(held)
                f.player.inventory.setItemInOffHand(off)
                f.player.inventory.setItem(14, ItemStack(Material.OAK_PLANKS, 17))
                val inventory = f.player.inventory.contents.map { it?.clone() }
                f.start()
                val seen = mutableSetOf<CharmOrder>()
                repeat(CharmOrder.entries.size) { index ->
                    val case = checkNotNull(f.game.currentCase(f.id))
                    case.scribing shouldBe (index >= 3)
                    TextUtils.plain(f.player.bossBars.single().name()).contains("${index % 3 + 1}/3") shouldBe true
                    seen += case.order
                    f.prepareHandover(case, block, air)
                    f.paid.size shouldBe index
                    val handover = case.focus()
                    while (f.player.nextActionBar() != null) { /* discard earlier prompts */ }
                    f.handOver(case, if (index % 4 < 2) block else air)
                    f.swing()
                    f.clock.tick(layout.clickGap.toLong())
                    f.aim(handover, if (case.scribing) scribeReader else benchReader)
                    f.swing()
                    f.paid.size shouldBe index + 1
                    f.paid.last() shouldBe case.id
                    verify(exactly = 1) { f.pay.completed(f.id, any(), case.id, any()) }
                    val receipt = TextUtils.plain(layout.line("credited", 20))
                    generateSequence { f.player.nextActionBar() }.map(TextUtils::plain).count { it == receipt } shouldBe 1
                    f.clock.tick(layout.result + 3L)
                    (f.game.currentCase(f.id)?.order != case.order) shouldBe true
                }
                seen shouldBe CharmOrder.entries.toSet()
                f.paid.toSet().size shouldBe CharmOrder.entries.size
                checkNotNull(f.game.currentCase(f.id)).stage shouldBe CharmStage.BOOK
                f.swap(true) shouldBe false
                f.game.isWorking(f.id) shouldBe true
                f.swap(false) shouldBe true
                f.player.inventory.contents.toList() shouldBe inventory
                f.player.inventory.itemInMainHand shouldBe held
                f.player.inventory.itemInOffHand shouldBe off
                f.game.isWorking(f.id) shouldBe false
                f.swap(false) shouldBe false
                f.game.stop(f.player) shouldBe false
                for (display in f.resting) {
                    verify(exactly = 2) { display.hideFrom(f.id) }
                    verify(exactly = 2) { display.showTo(f.id) }
                }
                for (display in f.scribeResting) {
                    verify(exactly = 1) { display.hideFrom(f.id) }
                    verify(exactly = 1) { display.showTo(f.id) }
                }
                f.handles.forEach { display ->
                    verify(exactly = 1) { display.isVisibleByDefault = false }
                    verify(exactly = 1) { display.showTo(f.id) }
                    verify(exactly = 1) { display.remove() }
                }
                verify(exactly = 1) { f.pay.begin(f.player, any(), any(), any()) }
                verify(exactly = 1) { f.pay.finish(f.id, any()) }
            }
        }
    }
})

internal fun String.includesJobClickButtons() = contains("ЛКМ или ПКМ") || contains("ЛКМ/ПКМ")

private class CharmFixture(private val layout: OriginCharmsLayout) : AutoCloseable {
    private val paper = MockBukkitTestRuntime.open()
    val world = OddJobWorld().also { it.name = CHARMS_WORLD; paper.server.addWorld(it) }
    val player = paper.server.addPlayer()
    val id: UUID = player.uniqueId
    val clock = TestTaskScheduler()
    val pay = mockk<OriginCharmPay>(relaxed = true)
    private val renderer = mockk<PaperPacketDisplays>(relaxed = true)
    private val spawnPoints = mutableMapOf<PacketDisplay, JobPoint>()
    val handles = mutableListOf<PacketDisplay>()
    val shared: List<PacketDisplay>
    val resting get() = shared.takeLast(layout.bench.idle.size)
    val scribeResting: List<PacketDisplay>
    val paid = mutableListOf<UUID>()
    lateinit var admit: (Int) -> Unit
    var busy = false
    val game = OriginCharmsGame(layout, world, renderer, pay, LifecycleTaskScope(clock)) { busy }

    init {
        every { renderer.spawnItem(any(), any()) } answers { spawned(mockk<PacketItemDisplay>(relaxed = true), firstArg()) }
        every { renderer.spawnBlock(any(), any()) } answers { spawned(mockk<PacketBlockDisplay>(relaxed = true), firstArg()) }
        every { renderer.spawnText(any(), any()) } answers { spawned(mockk<PacketTextDisplay>(relaxed = true), firstArg()) }
        every { pay.begin(any(), any(), any(), any()) } answers { admit = thirdArg() }
        every { pay.completed(any(), any(), any(), any()) } answers {
            paid.add(thirdArg())
            arg<(Int) -> Unit>(3).invoke(20)
        }
        game.open()
        shared = handles.toList()
        val scribeIdlePoints = layout.scribe.idle.map { it.at }.toSet()
        scribeResting = shared.filter { position(it) in scribeIdlePoints }
        handles.clear()
    }

    private fun <T : PacketDisplay> spawned(display: T, at: Location): T {
        handles.add(display)
        spawnPoints[display] = at.jobPoint()
        return display
    }

    fun position(display: PacketDisplay) = spawnPoints.getValue(display)

    fun aim(at: JobPoint, from: JobPoint = benchReader) {
        val feet = from.inWorld(world)
        feet.direction = at.inWorld(world).toVector().subtract(feet.toVector().setY(feet.y + player.eyeHeight))
        player.teleport(feet)
    }

    fun otherPlayer() = paper.server.addPlayer().also { it.teleport(player.location) }

    fun start(): OriginCharmsCase {
        aim(layout.table)
        game.beginShift(player) shouldBe true
        admit(10)
        return checkNotNull(game.currentCase(id))
    }

    fun swing(hand: EquipmentSlot = EquipmentSlot.HAND) = PlayerArmSwingEvent(player, hand).also(game::onSwing).isCancelled

    fun interact(action: Action, hand: EquipmentSlot = EquipmentSlot.HAND, blocked: Boolean = false): Boolean {
        val block = when (action) {
            Action.LEFT_CLICK_BLOCK, Action.RIGHT_CLICK_BLOCK -> world.getBlockAt(45, 70, -30)
            else -> null
        }
        val item = if (hand == EquipmentSlot.HAND) player.inventory.itemInMainHand else player.inventory.itemInOffHand
        val event = PlayerInteractEvent(player, action, item.takeUnless { it.type.isAir }, block, BlockFace.UP, hand)
        event.isCancelled = blocked
        game.onInteract(event)
        return event.useItemInHand() == org.bukkit.event.Event.Result.DENY && event.useInteractedBlock() == org.bukkit.event.Event.Result.DENY
    }

    fun swap(sneaking: Boolean): Boolean {
        player.isSneaking = sneaking
        return PlayerSwapHandItemsEvent(player, player.inventory.itemInOffHand, player.inventory.itemInMainHand)
            .also(game::onSwap).isCancelled
    }

    fun strike(at: JobPoint, from: JobPoint = benchReader, action: Action = Action.LEFT_CLICK_BLOCK) {
        aim(at, from)
        val blocked = action == Action.LEFT_CLICK_BLOCK
        interact(action, blocked = blocked) shouldBe true
        if (blocked) swing() shouldBe true
    }

    fun prepareHandover(case: OriginCharmsCase, block: Action = Action.LEFT_CLICK_BLOCK, air: Action = Action.LEFT_CLICK_AIR) {
        game.currentCase(id) shouldBe case
        if (case.scribing) {
            clock.tick(layout.clickGap.toLong())
            strike(layout.scribe.ink, scribeReader, block)
            case.stage shouldBe CharmStage.PAGE
            for (index in listOf(1, 0)) {
                clock.tick(layout.clickGap.toLong())
                strike(layout.scribe.page(index), scribeReader, air)
                case.stage shouldBe CharmStage.WRITING
                clock.tick(WRITE_TICKS.toLong())
            }
            case.stage shouldBe CharmStage.BINDING
            clock.tick(BIND_TICKS.toLong())
        } else {
            val book = layout.bench.bays[case.requested]
            clock.tick(layout.clickGap.toLong())
            strike(OriginCharmsBench.inscription(book).offset(dy = .036), action = block)
            clock.tick(layout.clickGap.toLong())
            strike(case.parts().single { it.key == "lapis" }.at, action = air)
            clock.tick(layout.transfer.toLong())
        }
        case.stage shouldBe CharmStage.HANDOVER
    }

    fun handOver(case: OriginCharmsCase, action: Action = Action.LEFT_CLICK_BLOCK) {
        strike(case.focus(), if (case.scribing) scribeReader else benchReader, action)
        case.stage shouldBe CharmStage.DELIVERED
    }

    fun complete(case: OriginCharmsCase) {
        prepareHandover(case)
        handOver(case)
    }

    override fun close() {
        try { game.close() } finally { paper.close() }
        clock.timerCount() shouldBe 0
    }
}
