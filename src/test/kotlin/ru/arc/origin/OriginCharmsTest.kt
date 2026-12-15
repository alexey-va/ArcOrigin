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
import org.bukkit.util.RayTraceResult
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketItemDisplay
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
        layout.contains(CharmPoint(45.5, 71.0, -25.5)) shouldBe false
        layout.contains(layout.bottle.offset(dy = 5.0)) shouldBe false
        layout.floor.forEach { point -> layout.contains(point) shouldBe true }
        CharmStage.entries.forEach { layout.line(it.name.lowercase(), 99) }
    }

    "each four incidents cover every problem without a repeated deal at cycle boundaries" {
        val deck = CharmDeck(Random(19))
        val incidents = List(400) { deck.draw() }
        incidents.chunked(4).forEach { it.toSet() shouldBe CharmProblem.entries.toSet() }
        incidents.zipWithNext().none { it.first == it.second } shouldBe true
    }

    "books are distinct targets and a wrong twin leaves both the clue and the score intact" {
        val books = OriginCharmsCase(layout, CharmProblem.BOOKS)
        books.tap(1) shouldBe true
        books.tap(1) shouldBe false
        books.parts().map { it.target } shouldBe listOf(0, 2)
        books.tap(0)
        books.tap(2)
        books.stage shouldBe CharmStage.CATCH
        val twins = OriginCharmsCase(layout, CharmProblem.DOUBLES)
        twins.tap(0) shouldBe false
        twins.count shouldBe 0
        twins.parts().count { it.material == Material.NETHER_STAR } shouldBe 1
        twins.tap(1)
        twins.tap(2)
        twins.stage shouldBe CharmStage.CATCH
        for (case in listOf(books, twins)) {
            case.tap(0) shouldBe true
            case.stage shouldBe CharmStage.FLIGHT
            case.tap(0) shouldBe false
            repeat(40) { case.advance(layout.floor.first(), false) }
            case.stage shouldBe CharmStage.SEAL
            case.tap(0) shouldBe true
            case.stage shouldBe CharmStage.SEALED
            case.tap(0) shouldBe false
        }
    }

    "only actual footfalls advance the trail and only nearby crouching melts ice" {
        val trace = OriginCharmsCase(layout, CharmProblem.TRACE, layout.floor)
        val ice = OriginCharmsCase(layout, CharmProblem.FROST, layout.floor)
        val origin = layout.floor[0]
        repeat(90) {
            trace.advance(origin, false)
            ice.advance(layout.floor[1], true)
        }
        trace.count shouldBe 1
        trace.tap(0) shouldBe false
        layout.floor.drop(1).forEach { trace.advance(it, false) }
        trace.stage shouldBe CharmStage.CATCH
        ice.stage shouldBe CharmStage.EMBER
        ice.tap(0)
        repeat(90) {
            ice.advance(layout.floor[1], false)
            ice.advance(origin, true)
        }
        ice.count shouldBe 0
        repeat((layout.melt - 1) / layout.frame) { ice.advance(layout.floor[1], true) }
        ice.stage shouldBe CharmStage.THAW
        ice.advance(layout.floor[1], true)
        ice.stage shouldBe CharmStage.CATCH
    }

    "admission rechecks distance and stale replies cannot resurrect a cancelled shift" {
        CharmFixture(layout).use { f ->
            f.aim(layout.bottle)
            f.world.obstruction = RayTraceResult(f.player.eyeLocation.toVector().add(f.player.eyeLocation.direction))
            f.swing() shouldBe false
            f.world.obstruction = null
            f.busy = true
            f.swing() shouldBe true
            f.game.isWorking(f.id) shouldBe false
            f.busy = false
            f.swing() shouldBe true
            f.game.isWorking(f.id) shouldBe true
            val stale = f.admit
            f.player.teleport(layout.floor[1].inWorld(f.world))
            stale(10)
            f.game.isWorking(f.id) shouldBe false
            f.aim(layout.bottle)
            f.swing() shouldBe true
            stale(10)
            f.game.currentCase(f.id) shouldBe null
            f.swap(false) shouldBe true
            f.admit(10)
            f.game.isWorking(f.id) shouldBe false
            f.swing() shouldBe true
            f.player.teleport(layout.bottle.offset(dy = 5.0).inWorld(f.world))
            f.swap(false) shouldBe false
            f.game.isWorking(f.id) shouldBe false
            verify(exactly = 3) { f.pay.finish(f.id, any()) }
        }
    }

    "a delayed final credit stays visible before practice and leaving the floor frees the shift" {
        CharmFixture(layout).use { f ->
            lateinit var receipt: (Int) -> Unit
            every { f.pay.completed(any(), any(), any(), any()) } answers { receipt = arg(3) }
            every { f.pay.amount } returns 20
            f.aim(layout.bottle)
            f.swing() shouldBe true
            f.admit(1)
            val case = checkNotNull(f.game.currentCase(f.id))
            f.complete(case)
            f.clock.tick(90)
            case.stage shouldBe CharmStage.SEALED
            while (f.player.nextActionBar() != null) { /* discard the task prompts */ }
            every { f.pay.training(f.id) } returns true
            receipt(20)
            receipt(20)
            TextUtils.plain(checkNotNull(f.player.nextActionBar())) shouldBe "За дело +20💰 к смене"
            f.player.nextActionBar() shouldBe null
            f.clock.tick(10)
            f.game.currentCase(f.id) shouldBe case
            f.clock.tick(layout.result.toLong())
            fun bar() = TextUtils.plain(f.player.bossBars.single().name())
            bar().contains("Тренировка") shouldBe true
            every { f.pay.training(f.id) } returns false
            f.clock.tick(12)
            bar().contains("20💰 за дело") shouldBe true
            f.player.teleport(layout.bottle.offset(dy = 5.0).inWorld(f.world))
            f.clock.tick(layout.frame.toLong())
            f.game.isWorking(f.id) shouldBe false
            f.player.bossBars.isEmpty() shouldBe true
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "plain F can end the shift during a pending receipt and a later callback cannot start another case" {
        CharmFixture(layout).use { f ->
            lateinit var receipt: (Int) -> Unit
            every { f.pay.completed(any(), any(), any(), any()) } answers { receipt = arg(3) }
            f.aim(layout.bottle)
            f.swing() shouldBe true
            f.admit(1)
            f.complete(checkNotNull(f.game.currentCase(f.id)))
            f.game.currentCase(f.id)?.stage shouldBe CharmStage.SEALED
            f.swap(false) shouldBe true
            receipt(20)
            f.clock.tick(40)
            f.game.isWorking(f.id) shouldBe false
            f.player.bossBars.isEmpty() shouldBe true
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "ordinary and Creative players can complete all four cases, keep their hands and leave at once" {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) CharmFixture(layout).use { f ->
            failOnUnsupportedMockBukkitOperation {
                f.player.gameMode = mode
                f.aim(layout.bottle.offset(dy = layout.labelHeight + .12))
                f.swing() shouldBe true
                f.admit(10)
                val initial = mutableSetOf<CharmStage>()
                repeat(4) { index ->
                    val case = checkNotNull(f.game.currentCase(f.id))
                    initial += case.stage
                    f.complete(case)
                    f.paid.size shouldBe index + 1
                    f.paid.last() shouldBe case.id
                    f.clock.tick(layout.result + 3L)
                    (f.game.currentCase(f.id)?.id != case.id) shouldBe true
                }
                initial.size shouldBe 4
                f.paid.toSet().size shouldBe 4
                val held = ItemStack(Material.DIAMOND, 3)
                val off = ItemStack(Material.BOOK, 2)
                f.player.inventory.setItemInMainHand(held)
                f.player.inventory.setItemInOffHand(off)
                f.swap(true) shouldBe false
                f.game.isWorking(f.id) shouldBe true
                f.swap(false) shouldBe true
                f.player.inventory.itemInMainHand shouldBe held
                f.player.inventory.itemInOffHand shouldBe off
                f.game.isWorking(f.id) shouldBe false
                f.swap(false) shouldBe false
                f.game.stop(f.player) shouldBe false
                f.handles.drop(1).forEach { display ->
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
        every { pay.begin(any(), any(), any(), any()) } answers { admit = thirdArg() }
        every { pay.completed(any(), any(), any(), any()) } answers {
            paid.add(thirdArg())
            arg<(Int) -> Unit>(3).invoke(20)
        }
        game.open()
    }

    fun aim(at: CharmPoint) {
        val feet = Location(world, at.x, 71.0, at.z + if (at.z < -30) 1.65 else -1.65)
        feet.direction = at.inWorld(world).toVector().subtract(feet.toVector().setY(feet.y + player.eyeHeight))
        player.teleport(feet)
    }

    fun swing() = PlayerArmSwingEvent(player, EquipmentSlot.HAND).also(game::onSwing).isCancelled

    fun swap(sneaking: Boolean): Boolean {
        player.isSneaking = sneaking
        return PlayerSwapHandItemsEvent(player, player.inventory.itemInOffHand, player.inventory.itemInMainHand)
            .also(game::onSwap).isCancelled
    }

    fun complete(case: OriginCharmsCase) {
        repeat(20) {
            clock.tick(layout.clickGap.toLong())
            check(game.currentCase(id) === case)
            val goal = case.focus(case.parts(), player.eyeLocation.charmPoint())
            when (case.stage) {
                CharmStage.TRACE -> player.teleport(checkNotNull(goal).inWorld(world))
                CharmStage.THAW -> {
                    player.teleport(checkNotNull(goal).offset(dx = .75).inWorld(world))
                    player.isSneaking = true
                    clock.tick(layout.melt.toLong())
                    player.isSneaking = false
                }
                CharmStage.FLIGHT -> clock.tick(layout.flight.toLong())
                CharmStage.SEALED -> return
                else -> {
                    aim(checkNotNull(goal))
                    val event = PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, null,
                        world.getBlockAt(45, 70, -30), BlockFace.UP, EquipmentSlot.HAND)
                    event.isCancelled = true
                    game.onInteract(event)
                    swing() shouldBe true
                }
            }
        }
        error("Unable to complete ${case.stage}")
    }

    override fun close() {
        try { game.close() } finally { paper.close() }
        clock.timerCount() shouldBe 0
    }
}
