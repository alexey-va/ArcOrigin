package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PlayerArmSwingEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.world.WorldUnloadEvent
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
import kotlin.math.abs
import kotlin.random.Random

private val JobPart.top get() = at.y + height / 2
private val JobPart.bottom get() = at.y - height / 2

internal fun guildConfig(): Config {
    val file = Files.createTempFile("origin-guild", ".yml")
    try {
        OriginGuildGame::class.java.getResourceAsStream("/modules/origin-guild.yml")!!.use { Files.write(file, it.readBytes()) }
        return Config(file.parent, file.fileName.toString())
    } finally {
        Files.deleteIfExists(file)
    }
}

class OriginGuildTest : StringSpec({

    "one glint guides a listed good or either spool, never a distraction or moving item" {
        val game = OriginGuildCase(GuildOrder.JEWELLER, listOf(Material.BRUSH, Material.EMERALD, Material.GOLD_INGOT,
            Material.IRON_INGOT, Material.WHEAT, Material.STRING), GuildRibbon.RED)
        fun guide(aimed: Int? = null) = guildGlint(game.parts(), aimed)
        fun sample(index: Int) = game.parts().first { it.key == "sample$index" }.at
        guide()?.x shouldBe sample(1).x
        guide(0) shouldBe guide()
        for (i in 1..3) {
            guide()?.x shouldBe sample(i).x
            guide(i) shouldBe null
            game.tap(i) shouldBe true
            guide() shouldBe null
            repeat(4) { game.advance() }
        }
        game.step shouldBe PackingStep.RIBBON
        checkNotNull(guide())
        GuildRibbon.entries.forEach { guide(it.slot) shouldBe null }
        game.tap(game.ribbon.slot) shouldBe true
        guide() shouldBe null
        repeat(5) { game.advance() }
        game.step shouldBe PackingStep.SEAL
        checkNotNull(guide())
        guide(GUILD_SEAL) shouldBe null
        game.tap(GUILD_SEAL) shouldBe true
        guide() shouldBe null
    }

    "the far sample stays on its real ray and its right-click carrier fits survival reach" {
        val eye = JobPoint(51.0, 73.62, 22.5)
        val part = JobPoint(48.28, 73.42, 25.595)
        val survival = JobView(eye, 3.0)
        val (at, scale) = survival.carrier(part, .67, .67, 4.25)
        at.near(eye, 3.0) shouldBe true
        (scale in .50.. .90) shouldBe true
        (eye - (eye - at) * (1.0 / scale)).near(part, .00001) shouldBe true
        JobView(eye, 5.0).carrier(part, .67, .67, 4.25) shouldBe (part to 1.0)
        val far = part.offset(dz = 4.0)
        survival.carrier(far, .67, .67, 4.25) shouldBe (far to 1.0)
    }

    "both Spawn switches and the exact world are required" {
        val spawn = guildConfig().apply { setBoolean("enabled", true) }
        val guild = guildConfig()
        OriginGuildModule.enabled(spawn, guild) shouldBe false
        guild.setBoolean("enabled", true)
        OriginGuildModule.enabled(spawn, guild) shouldBe true
        spawn.setBoolean("enabled", false)
        OriginGuildModule.enabled(spawn, guild) shouldBe false
        spawn.setBoolean("enabled", true)
        guild.setString("world", "world")
        OriginGuildModule.enabled(spawn, guild) shouldBe false
        spawn.setString("world", "world")
        OriginGuildModule.enabled(spawn, guild) shouldBe false
    }

    "one translated mouse icon marks equivalent gestures and exits have the key fallback" {
        val labels: Map<String, String> = guildConfig().map("text")
        fun Component.keys(): List<String> = listOfNotNull((this as? TranslatableComponent)?.key()) + children().flatMap { it.keys() }
        for (key in listOf("order", "ribbon", "seal", "mint-order", "mint-ready", "mint-take")) {
            guildText(labels.getValue(key)).keys() shouldBe listOf("arc.ui.control.rmb")
        }
        for (key in listOf("pending", "exit")) guildText(labels.getValue(key)).keys() shouldBe listOf("arc.ui.control.f")
        for (key in listOf("packing", "wrapping", "mint-seat", "mint-strike", "mint-present")) {
            guildText(labels.getValue(key)).keys() shouldBe emptyList()
        }
    }

    "each delivery round visits all recipients, with three goods, three distractions and both ribbon patterns" {
        val labels: Map<String, String> = guildConfig().map("text")
        val deck = GuildDeck(Random(121))
        val orders = List(160) { deck.draw() }
        orders.chunked(GuildOrder.entries.size).forEach { group -> group.map { it.order }.toSet() shouldBe GuildOrder.entries.toSet() }
        orders.zipWithNext().none { it.first.order == it.second.order } shouldBe true
        orders.map { it.ribbon }.toSet() shouldBe GuildRibbon.entries.toSet()
        orders.forEach { case ->
            case.samples.size shouldBe 6
            case.samples.toSet().size shouldBe 6
            case.samples.containsAll(case.needed) shouldBe true
            case.needed.size shouldBe 3
            labels.getValue(case.order.name.lowercase()).isNotBlank() shouldBe true
            case.samples.forEach { labels.getValue(it.name.lowercase()).isNotBlank() shouldBe true }
        }
    }

    "both full-size cabinets stand on the measured floors, point into clear aisles and use world light" {
        val config = guildConfig()
        for (station in GuildStation.entries) {
            val bench = GuildBench(config, station)
            val packing = station == GuildStation.PACKING
            val x = if (packing) 47.89..51.31 else 64.86..67.74
            val z = if (packing) 24.66..25.86 else 17.13..18.33
            val parts = bench.furniture + bench.idle
            parts.map { it.key }.distinct().size shouldBe parts.size
            for (p in parts) {
                p.worldLight shouldBe true
                p.brightness shouldBe null
                p.target shouldBe null
                p.glow shouldBe null
                (p.at.x - p.width / 2 in x && p.at.x + p.width / 2 in x) shouldBe true
                (p.at.z - p.depth / 2 in z && p.at.z + p.depth / 2 in z) shouldBe true
                if (p.key.startsWith("foot")) (abs(p.bottom - 72.0) < 1e-8) shouldBe true
            }
            val front = bench.place(JobPoint(.0, -.94, 2.1))
            (front.z < bench.floor.z) shouldBe packing
            bench.directionHint(front, bench.table - front) shouldBe null
            bench.directionHint(front, front - bench.table) shouldBe if (packing) "look" else "mint-front"
            bench.directionHint(bench.place(JobPoint(.0, .0, .7)), bench.table - front) shouldBe "back"
        }
    }

    "the six fixed sprites are seated on their pads, visible from both ends of the aisle" {
        val bench = GuildBench(guildConfig(), GuildStation.PACKING)
        val samples = listOf(Material.EMERALD, Material.BRUSH, Material.GOLD_INGOT, Material.WHEAT,
            Material.IRON_INGOT, Material.CARROT)
        val case = OriginGuildCase(GuildOrder.JEWELLER, samples, GuildRibbon.RED)
        val parts = (bench.furniture + bench.frame(case.parts())).associateBy { it.key }
        for ((slot, rowsBelowCentre) in listOf(6, 7, 6, 8, 6, 7).withIndex()) {
            val pad = parts.getValue("pad$slot")
            val sample = parts.getValue("sample$slot")
            sample.fixed shouldBe true
            sample.target shouldBe slot
            sample.at.x shouldBe pad.at.x
            sample.at.z shouldBe pad.at.z
            (abs(sample.at.y - sample.height * rowsBelowCentre / 16 - pad.top) < 1e-8) shouldBe true
            for (x in listOf(48.1, 51.1)) sample.at.near(JobPoint(x, 73.62, 23.05), 4.25) shouldBe true
        }
    }

    "three goods land, a matching ribbon reaches the box and the old stamp meets the lid once" {
        for (ribbon in GuildRibbon.entries) {
            val draw = GuildDeck(Random(17)).draw()
            val case = OriginGuildCase(draw.order, draw.samples, ribbon)
            val slots = case.needed.map { case.samples.indexOf(it) }.reversed()
            val wrong = case.samples.indexOfFirst { it !in case.needed }
            fun frame() = case.parts()
            val start = frame()
            start.count { it.target != null } shouldBe 6
            case.tap(wrong) shouldBe false
            case.tap(GUILD_SEAL) shouldBe false
            case.tap(ribbon.slot) shouldBe false
            frame() shouldBe start
            for (slot in slots) {
                frame().filter { it.glow != null }.map { it.key }.toSet() shouldBe
                    case.needed.map { "sample${case.samples.indexOf(it)}" }.toSet()
                val item = frame().single { it.target == slot }
                case.tap(slot) shouldBe true
                frame().single { it.key == item.key }.at shouldBe item.at
                repeat(4) {
                    frame().none { it.target != null || it.glow != null } shouldBe true
                    case.tap(GUILD_SEAL) shouldBe false
                    case.advance()
                }
                val inBox = frame().single { it.key == item.key }
                inBox.material shouldBe item.material
                (inBox.at.y in .0.. .3) shouldBe true
                (inBox.at.z > .0) shouldBe true
                case.tap(slot) shouldBe false
                case.tap(wrong) shouldBe false
            }
            frame().filter { it.target != null }.map { it.target } shouldBe GuildRibbon.entries.map { it.slot }
            frame().count { it.key.startsWith("swatch-stripe") } shouldBe ribbon.bands
            for (roll in GuildRibbon.entries) frame().count { it.key.startsWith("roll${roll.slot}-stripe") } shouldBe roll.bands
            case.tap(GUILD_SEAL) shouldBe false
            case.tap(GuildRibbon.entries.first { it != ribbon }.slot) shouldBe false
            case.step shouldBe PackingStep.RIBBON
            case.tap(ribbon.slot) shouldBe true
            repeat(5) {
                frame().none { it.target != null || it.glow != null } shouldBe true
                case.tap(GUILD_SEAL) shouldBe false
                case.advance()
            }
            val stamp = frame().single { it.target != null }
            stamp.target shouldBe GUILD_SEAL
            val grip = frame().single { it.key == "knob" }
            grip.focusTarget shouldBe stamp.target
            frame().filter { it.glow != null } shouldBe listOf(stamp, grip)
            (abs(stamp.bottom) < 1e-8) shouldBe true
            case.tap(GUILD_SEAL) shouldBe true
            repeat(13) {
                case.tap(GUILD_SEAL) shouldBe false
                frame().none { it.target != null || it.glow != null } shouldBe true
                if (case.elapsed == 8) {
                    val parts = frame().associateBy { it.key }
                    val wax = parts.getValue("wax")
                    val press = parts.getValue("stamp")
                    parts.getValue("ribbon").material shouldBe ribbon.cloth
                    (abs(parts.getValue("front").top - parts.getValue("lid").bottom) < 1e-8) shouldBe true
                    (abs(wax.top - press.bottom) < 1e-8) shouldBe true
                    (abs(wax.at.x - press.at.x) < 1e-8) shouldBe true
                    wax.at.z shouldBe press.at.z
                }
                if (case.elapsed == 16) frame().single { it.key == "stamp" }.at shouldBe stamp.at
                case.advance()
            }
            frame().isEmpty() shouldBe true
        }
    }

    "the NPC can admit from behind but a stale reply cannot resurrect a cancelled or distant shift" {
        GuildFixture().use { f ->
            val p = f.player
            f.aim(GUILD_TABLE, z = 18.5)
            f.busy = true
            f.game.start(p) shouldBe false
            f.busy = false
            f.game.start(p) shouldBe true
            f.game.start(p) shouldBe false
            val stale = f.admit
            f.swap(false) shouldBe true
            f.game.start(p) shouldBe true
            stale(5)
            f.game.currentCase(f.id) shouldBe null
            f.aim(GUILD_TABLE, z = 30.0)
            f.admit(5)
            f.game.isWorking(f.id) shouldBe false
            f.game.start(p) shouldBe false
            f.aim(GUILD_TABLE, z = 18.5)
            f.game.start(p) shouldBe true
            f.admit(5)
            val case = checkNotNull(f.game.currentCase(f.id))
            f.swing() shouldBe false
            case.progress shouldBe 0f
            f.aim(GUILD_TABLE, z = 30.0)
            f.clock.tick(2)
            f.game.isWorking(f.id) shouldBe false
            verify(exactly = 3) { f.pay.finish(f.id, any()) }
        }
    }

    "only a main-hand hit packs a sample with either button on a block or in the air" {
        for ((block, air) in jobClickActions) for (action in listOf(block, air)) GuildFixture().use { f ->
            val case = f.begin()
            val target = f.frame(case).first { it.target != null && it.material in case.needed }
            f.aim(target.at)
            f.interact(action, EquipmentSlot.OFF_HAND) shouldBe false
            f.swing(EquipmentSlot.OFF_HAND) shouldBe false
            case.progress shouldBe 0f
            f.aim(f.bench.table.offset(dy = 5.0))
            f.interact(action) shouldBe false
            case.progress shouldBe 0f
            f.aim(target.at)
            f.interact(action) shouldBe true
            case.progress shouldBe 1f / 5
            f.swing()
            case.progress shouldBe 1f / 5
        }
    }

    "Survival and Creative pack and dispatch exactly once with either button and keep both hands intact" {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) for ((block, air) in jobClickActions) GuildFixture().use { f ->
            failOnUnsupportedMockBukkitOperation {
                val p = f.player
                p.gameMode = mode
                if (mode == GameMode.CREATIVE) {
                    p.inventory.setItemInMainHand(ItemStack(Material.DIAMOND, 3))
                    p.inventory.setItemInOffHand(ItemStack(Material.BOOK, 2))
                }
                val main = p.inventory.itemInMainHand.clone()
                val off = p.inventory.itemInOffHand.clone()
                val case = f.begin()
                f.aim(f.frame(case).first { it.target != null }.at)
                f.world.obstruction = RayTraceResult(p.eyeLocation.toVector().add(p.eyeLocation.direction))
                f.swing() shouldBe false
                f.world.obstruction = null
                f.aim(f.frame(case).first { it.target != null && it.material !in case.needed }.at)
                f.swing() shouldBe true
                case.progress shouldBe 0f
                f.complete(case, block, air)
                f.paid shouldBe listOf(case.id)
                verify(exactly = 1) { f.pay.completed(f.id, any(), case.id, any()) }
                f.receipt(20)
                f.receipt(20)
                f.clock.tick(24)
                f.game.currentCase(f.id) shouldBe case
                f.clock.tick(2)
                ((f.game.currentCase(f.id) as OriginGuildCase).order != case.order) shouldBe true
                TextUtils.plain(p.bossBars.single().name()).contains("Посылок 1") shouldBe true
                f.swap(true) shouldBe false
                f.swap(false) shouldBe true
                f.swap(false) shouldBe false
                p.inventory.itemInMainHand shouldBe main
                p.inventory.itemInOffHand shouldBe off
                p.bossBars.isEmpty() shouldBe true
                verify(exactly = 1) { f.pay.finish(f.id, any()) }
            }
        }
    }

    "two workers share the table but neither their props nor pending receipts" {
        GuildFixture().use { f ->
            val shared = f.handles.size
            val first = f.begin()
            val n = f.handles.size
            val other = f.paper.server.addPlayer()
            other.teleport(f.player.location)
            f.game.start(other) shouldBe true
            f.admit(10)
            val second = checkNotNull(f.game.currentCase(other.uniqueId))
            val m = f.handles.size
            (m > n && n > 0) shouldBe true
            f.handles.drop(shared).forEachIndexed { index, handle ->
                val owner = if (index + shared < n) f.id else other.uniqueId
                verify(exactly = 1) { handle.isVisibleByDefault = false }
                verify(exactly = 1) { handle.showTo(owner) }
                verify(exactly = 1) { handle.showTo(any<UUID>()) }
            }
            f.complete(first)
            f.clock.tick(60)
            f.game.currentCase(f.id) shouldBe first
            second.progress shouldBe 0f
            f.swap(false) shouldBe true
            f.receipt(20)
            f.clock.tick(40)
            f.game.isWorking(f.id) shouldBe false
            f.game.currentCase(other.uniqueId) shouldBe second
            f.game.onUnload(WorldUnloadEvent(f.world))
            f.game.closed shouldBe true
            f.game.start(other) shouldBe false
            f.handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
            verify(exactly = 2) { f.pay.finish(any(), any()) }
        }
    }

    "a delayed receipt has its own display time and training refreshes at the day boundary" {
        GuildFixture().use { f ->
            val case = f.begin()
            f.complete(case)
            f.clock.tick(90)
            every { f.pay.training(f.id) } returns true
            f.receipt(20)
            f.clock.tick(16)
            f.game.currentCase(f.id) shouldBe case
            f.clock.tick(2)
            fun bar() = TextUtils.plain(f.player.bossBars.single().name())
            bar().contains("Тренировка") shouldBe true
            every { f.pay.training(f.id) } returns false
            f.clock.tick(16)
            bar().contains("20💰 за заказ") shouldBe true
        }
    }

    "exiting immediately after stamping counts the sealed parcel while credit is still in flight" {
        GuildFixture().use { f ->
            f.complete(f.begin())
            f.swap(false) shouldBe true
            val lines = generateSequence { f.player.nextActionBar() }.map { TextUtils.plain(it) }.toList()
            lines.last().contains("Посылок — 1") shouldBe true
            f.receipt(20)
            f.game.isWorking(f.id) shouldBe false
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "a lost confirmation closes the shift once and a late reply cannot touch its replacement" {
        GuildFixture().use { f ->
            f.complete(f.begin())
            f.clock.tick(298)
            f.game.isWorking(f.id) shouldBe true
            f.clock.tick(2)
            f.game.isWorking(f.id) shouldBe false
            val newCase = f.begin()
            f.receipt(20)
            f.clock.tick(40)
            f.game.currentCase(f.id) shouldBe newCase
            TextUtils.plain(f.player.bossBars.single().name()).contains("Посылок 0") shouldBe true
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }
})

internal class GuildFixture : AutoCloseable {
    val paper = MockBukkitTestRuntime.open()
    val world = OddJobWorld().also { it.name = GUILD_WORLD; paper.server.addWorld(it) }
    val player = paper.server.addPlayer()
    val id: UUID = player.uniqueId
    val clock = TestTaskScheduler()
    val pay = mockk<OriginCharmPay>(relaxed = true)
    private val renderer = mockk<PaperPacketDisplays>(relaxed = true)
    val handles = mutableListOf<PacketDisplay>()
    val paid = mutableListOf<UUID>()
    lateinit var admit: (Int) -> Unit
    lateinit var receipt: (Int) -> Unit
    var busy = false
    val bench = GuildBench(guildConfig(), GuildStation.PACKING)
    fun frame(case: OriginGuildCase) = bench.frame(case.parts())
    val game = OriginGuildGame(guildConfig(), world, renderer, pay, LifecycleTaskScope(clock)) { busy }

    init {
        every { renderer.spawnItem(any(), any()) } answers { mockk<PacketItemDisplay>(relaxed = true).also(handles::add) }
        every { renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(handles::add) }
        every { pay.amount } returns 20
        every { pay.begin(any(), any(), any(), any()) } answers { admit = thirdArg() }
        every { pay.completed(any(), any(), any(), any()) } answers { paid.add(thirdArg()); receipt = arg(3) }
        game.open()
    }

    fun aim(at: JobPoint, x: Double = 49.60, z: Double = 23.20) {
        val feet = Location(world, x, 72.0, z)
        feet.direction = at.inWorld(world).toVector().subtract(feet.toVector().setY(feet.y + player.eyeHeight))
        player.teleport(feet)
    }

    fun swing(hand: EquipmentSlot = EquipmentSlot.HAND) = PlayerArmSwingEvent(player, hand).also(game::onSwing).isCancelled

    fun interact(action: Action, hand: EquipmentSlot = EquipmentSlot.HAND, blocked: Boolean = false): Boolean {
        val block = when (action) {
            Action.LEFT_CLICK_BLOCK, Action.RIGHT_CLICK_BLOCK -> world.getBlockAt(48, 72, 20)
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

    fun begin(): OriginGuildCase {
        aim(bench.table)
        game.start(player) shouldBe true
        admit(10)
        return game.currentCase(id) as OriginGuildCase
    }

    fun complete(case: OriginGuildCase, block: Action = Action.LEFT_CLICK_BLOCK, air: Action = Action.LEFT_CLICK_AIR) {
        for ((i, good) in case.needed.reversed().withIndex()) {
            clock.tick(8)
            val target = frame(case).single { it.target != null && it.material == good }
            aim(target.at, x = if (i == 0) 48.17 else 50.97, z = 23.30)
            val action = if (i == 0) block else air
            val blocked = action == Action.LEFT_CLICK_BLOCK
            interact(action, blocked = blocked) shouldBe true
            if (blocked) swing() shouldBe true
            case.step shouldBe PackingStep.LOADING
            paid.isEmpty() shouldBe true
        }
        clock.tick(8)
        aim(frame(case).single { it.target == case.ribbon.slot }.at)
        interact(block) shouldBe true
        paid.isEmpty() shouldBe true
        clock.tick(10)
        aim(frame(case).single { it.key == "knob" }.at)
        interact(air) shouldBe true
        swing()
        case.done shouldBe true
    }

    override fun close() {
        try { game.close() } finally { paper.close() }
        clock.timerCount() shouldBe 0
    }
}
