package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PlayerArmSwingEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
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
import kotlin.random.Random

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

    val reader = JobPoint(46.5, 71.0, -29.5)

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
        layout.contains(reader) shouldBe true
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
            val case = OriginCharmsCase(layout, order, reader, random)
            positions += case.requested
            val initial = case.parts()
            val books = initial.filter { it.label != null }
            books.size shouldBe 3
            books.map { TextUtils.plain(checkNotNull(it.label)) }.toSet().size shouldBe 3
            val eye = reader.offset(dy = 1.62)
            for (book in books) {
                val slot = checkNotNull(book.target)
                val toCaption = book.at.offset(dy = .41) - eye
                books.filter { it.hit(eye, toCaption, layout.reach) != null }.single() shouldBe book
                if (slot != case.requested) case.tap(slot) shouldBe false
            }
            case.parts() shouldBe initial
            case.tap(CHARM_LAPIS) shouldBe false
            case.tap(case.requested) shouldBe true
            case.tap(case.requested) shouldBe false
            case.parts().none { it.label != null } shouldBe true
            val chosen = case.parts().single { it.material == Material.ENCHANTED_BOOK }
            chosen.at shouldBe books[case.requested].at
            case.advance()
            val inTransit = case.parts().single { it.key == chosen.key }
            case.tap(CHARM_LAPIS) shouldBe true
            case.parts().single { it.key == chosen.key }.at shouldBe inTransit.at
            case.stage shouldBe CharmStage.ENCHANTING
            repeat((layout.transfer - 1) / layout.frame) {
                case.advance()
                case.tap(CHARM_ITEM) shouldBe false
                case.parts().none { it.target != null } shouldBe true
            }
            case.advance()
            repeat(50) { case.advance() }
            case.stage shouldBe CharmStage.HANDOVER
            case.parts().single { it.target == CHARM_ITEM }.material shouldBe order.material
            case.tap(case.requested) shouldBe false
            case.tap(CHARM_ITEM) shouldBe true
            case.stage shouldBe CharmStage.DELIVERED
            case.tap(CHARM_ITEM) shouldBe false
        }
        positions shouldBe setOf(0, 1, 2)
    }

    "each display book stores the actual enchantment that appears on its finished tool" {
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
            f.aim(JobPoint(48.5, 72.5, -28.7))
            f.player.gameMode = GameMode.SPECTATOR
            f.game.beginShift(f.player) shouldBe false
            f.player.gameMode = GameMode.ADVENTURE
            f.game.beginShift(f.player) shouldBe true
            f.admit(10)
            val order = checkNotNull(f.game.currentCase(f.id)).order
            fun lastCue() = generateSequence { f.player.nextActionBar() }.map(TextUtils::plain).last()
            lastCue() shouldBe "Стол слева · F — выход"
            f.aim(layout.table)
            f.clock.tick(12)
            lastCue() shouldBe "ЛКМ по книге «${layout.text.getValue("book-${order.key}")}» · F — выход"
            f.game.stop(f.player) shouldBe true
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
            for (display in otherDisplays) {
                verify(exactly = 1) { display.showTo(other.uniqueId) }
                verify(exactly = 0) { display.showTo(f.id) }
                verify(exactly = 0) { display.remove() }
            }
            f.game.stop(other) shouldBe true
            otherDisplays.forEach { display -> verify(exactly = 1) { display.remove() } }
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
            val eye = f.player.eyeLocation.jobPoint()
            val behind = eye - (book.at - eye) * .38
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

    "ordinary and Creative players complete every order with private props and keep both hands intact" {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) CharmFixture(layout).use { f ->
            failOnUnsupportedMockBukkitOperation {
                f.player.gameMode = mode
                val held = ItemStack(Material.LAPIS_LAZULI, 3)
                val off = ItemStack(Material.BOOK, 2)
                f.player.inventory.setItemInMainHand(held)
                f.player.inventory.setItemInOffHand(off)
                f.start()
                val seen = mutableSetOf<CharmOrder>()
                repeat(CharmOrder.entries.size) { index ->
                    val case = checkNotNull(f.game.currentCase(f.id))
                    seen += case.order
                    f.complete(case)
                    f.paid.size shouldBe index + 1
                    f.paid.last() shouldBe case.id
                    f.clock.tick(layout.result + 3L)
                    (f.game.currentCase(f.id)?.order != case.order) shouldBe true
                }
                seen shouldBe CharmOrder.entries.toSet()
                f.paid.toSet().size shouldBe CharmOrder.entries.size
                f.swap(true) shouldBe false
                f.game.isWorking(f.id) shouldBe true
                f.swap(false) shouldBe true
                f.player.inventory.itemInMainHand shouldBe held
                f.player.inventory.itemInOffHand shouldBe off
                f.game.isWorking(f.id) shouldBe false
                f.swap(false) shouldBe false
                f.game.stop(f.player) shouldBe false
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

private class CharmFixture(private val layout: OriginCharmsLayout) : AutoCloseable {
    private val paper = MockBukkitTestRuntime.open()
    val world = OddJobWorld().also { it.name = CHARMS_WORLD; paper.server.addWorld(it) }
    val player = paper.server.addPlayer()
    val id: UUID = player.uniqueId
    val clock = TestTaskScheduler()
    val pay = mockk<OriginCharmPay>(relaxed = true)
    private val renderer = mockk<PaperPacketDisplays>(relaxed = true)
    val handles = mutableListOf<PacketDisplay>()
    val paid = mutableListOf<UUID>()
    lateinit var admit: (Int) -> Unit
    var busy = false
    val game = OriginCharmsGame(layout, world, renderer, pay, LifecycleTaskScope(clock)) { busy }

    init {
        every { renderer.spawnItem(any(), any()) } answers { mockk<PacketItemDisplay>(relaxed = true).also(handles::add) }
        every { renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(handles::add) }
        every { renderer.spawnText(any(), any()) } answers { mockk<PacketTextDisplay>(relaxed = true).also(handles::add) }
        every { pay.begin(any(), any(), any(), any()) } answers { admit = thirdArg() }
        every { pay.completed(any(), any(), any(), any()) } answers {
            paid.add(thirdArg())
            arg<(Int) -> Unit>(3).invoke(20)
        }
        game.open()
    }

    fun aim(at: JobPoint, from: JobPoint = JobPoint(46.5, 71.0, -29.5)) {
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

    fun swing() = PlayerArmSwingEvent(player, EquipmentSlot.HAND).also(game::onSwing).isCancelled

    fun swap(sneaking: Boolean): Boolean {
        player.isSneaking = sneaking
        return PlayerSwapHandItemsEvent(player, player.inventory.itemInOffHand, player.inventory.itemInMainHand)
            .also(game::onSwap).isCancelled
    }

    fun complete(case: OriginCharmsCase) {
        for (target in listOf(case.requested, CHARM_LAPIS, CHARM_ITEM)) {
            clock.tick(layout.clickGap.toLong())
            check(game.currentCase(id) === case)
            if (case.stage == CharmStage.ENCHANTING) clock.tick(layout.transfer.toLong())
            val part = case.parts().single { it.target == target }
            aim(if (part.label == null) part.at else part.at.offset(dy = .41))
            val event = PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, null,
                world.getBlockAt(45, 70, -30), BlockFace.UP, EquipmentSlot.HAND)
            event.isCancelled = true
            game.onInteract(event)
            swing() shouldBe true
        }
        case.stage shouldBe CharmStage.DELIVERED
    }

    override fun close() {
        try { game.close() } finally { paper.close() }
        clock.timerCount() shouldBe 0
    }
}
