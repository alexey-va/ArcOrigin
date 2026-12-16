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

private fun guildConfig(): Config {
    val file = Files.createTempFile("origin-guild", ".yml")
    try {
        OriginGuildGame::class.java.getResourceAsStream("/modules/origin-guild.yml")!!.use { Files.write(file, it.readBytes()) }
        return Config(file.parent, file.fileName.toString())
    } finally {
        Files.deleteIfExists(file)
    }
}

class OriginGuildTest : StringSpec({

    "one glint at the next available sample or seal, never on a distraction, in flight or after sealing" {
        val game = OriginGuildCase(GuildOrder.JEWELLER, listOf(Material.BRUSH, Material.EMERALD, Material.GOLD_INGOT, Material.WHEAT))
        fun guide(aimed: Int? = null) = guildGlint(game.parts(GUILD_TABLE), aimed)
        fun sample(index: Int) = game.parts(GUILD_TABLE).first { it.key == "sample$index" }.at
        guide()?.x shouldBe sample(1).x
        guide(0) shouldBe guide()
        guide(1) shouldBe null
        guide(2) shouldBe null
        for (i in 1..2) {
            guide()?.x shouldBe sample(i).x
            game.tap(i) shouldBe true
            guide() shouldBe null
            repeat(10) { game.advance() }
        }
        game.ready shouldBe true
        checkNotNull(guide())
        guide(GUILD_SEAL) shouldBe null
        game.tap(GUILD_SEAL) shouldBe true
        guide() shouldBe null
    }

    "the far sample stays on its real ray and its right-click carrier fits survival reach" {
        val eye = JobPoint(50.0, 73.62, 23.5)
        val part = JobPoint(47.27, 73.42, 20.5)
        val survival = JobView(eye, 3.0)
        val (at, scale) = survival.carrier(part, .67, .67, 4.25)
        at.near(eye, 3.0) shouldBe true
        (scale in .50.. .90) shouldBe true
        (eye - (eye - at) * (1.0 / scale)).near(part, .00001) shouldBe true
        JobView(eye, 5.0).carrier(part, .67, .67, 4.25) shouldBe (part to 1.0)
        val far = part.offset(dz = -4.0)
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

    "each delivery round has all eight recipients and every shelf has four distinguishable items" {
        val labels: Map<String, String> = guildConfig().map("text")
        for (key in listOf("order", "seal")) {
            TextUtils.plain(TextUtils.mm(labels.getValue(key))).includesJobClickButtons() shouldBe true
        }
        val deck = GuildDeck(Random(121))
        val orders = List(160) { deck.draw() }
        orders.chunked(GuildOrder.entries.size).forEach { group -> group.map { it.order }.toSet() shouldBe GuildOrder.entries.toSet() }
        orders.zipWithNext().none { it.first.order == it.second.order } shouldBe true
        orders.forEach { case ->
            case.samples.size shouldBe 4
            case.samples.toSet().size shouldBe 4
            case.samples.containsAll(case.needed) shouldBe true
            labels.getValue(case.order.name.lowercase()).isNotBlank() shouldBe true
            case.samples.forEach { labels.getValue(it.name.lowercase()).isNotBlank() shouldBe true }
        }
    }

    "the counter stands on the carpet and each fixed sprite sits on its own pad beside the box" {
        val samples = listOf(Material.EMERALD, Material.BRUSH, Material.GOLD_INGOT, Material.WHEAT)
        val parts = OriginGuildCase(GuildOrder.JEWELLER, samples).parts(GUILD_TABLE).associateBy { it.key }
        for ((slot, rowsBelowCentre) in listOf(6, 7, 6, 8).withIndex()) {
            val side = if (slot < 2) -1 else 1
            val post = parts.getValue("post$side")
            val shelf = parts.getValue("shelf$side")
            val pad = parts.getValue("pad$slot")
            val sample = parts.getValue("sample$slot")
            (abs(post.bottom - 72.0625) < 1e-8) shouldBe true
            (abs(post.top - shelf.bottom) < 1e-8) shouldBe true
            (abs(shelf.top - pad.bottom) < 1e-8) shouldBe true
            (abs(pad.at.x - shelf.at.x) + pad.width / 2 <= shelf.width / 2) shouldBe true
            sample.fixed shouldBe true
            sample.target shouldBe slot
            sample.at.x shouldBe pad.at.x
            sample.at.z shouldBe pad.at.z
            (abs(sample.at.y - sample.height * rowsBelowCentre / 16 - pad.top) < 1e-8) shouldBe true
            (abs(sample.at.x - GUILD_TABLE.x) - sample.width / 2 > .5) shouldBe true
            for (x in listOf(47.0, 50.0)) sample.at.near(JobPoint(x, 73.62, 23.5), 4.25) shouldBe true
        }
    }

    "a sample moves into the box once and the seal only appears after both land" {
        val case = GuildDeck(Random(17)).draw()
        val slots = case.needed.map { case.samples.indexOf(it) }.reversed()
        val wrong = case.samples.indexOfFirst { it !in case.needed }
        fun frame() = case.parts(GUILD_TABLE)
        val start = frame()
        start.count { it.target != null } shouldBe 4
        case.tap(wrong) shouldBe false
        case.tap(GUILD_SEAL) shouldBe false
        frame() shouldBe start
        for (slot in slots) {
            frame().filter { it.glow != null }.map { it.key }.toSet() shouldBe
                case.needed.map { "sample${case.samples.indexOf(it)}" }.toSet()
            val item = frame().single { it.target == slot }
            case.tap(slot) shouldBe true
            frame().single { it.key == item.key }.at shouldBe item.at
            frame().none { it.target != null } shouldBe true
            repeat(3) {
                frame().none { it.glow != null } shouldBe true
                case.tap(GUILD_SEAL) shouldBe false
                case.advance()
            }
            val inBox = frame().single { it.key == item.key }
            inBox.material shouldBe item.material
            (inBox.at.y in GUILD_TABLE.y..GUILD_TABLE.y + .3) shouldBe true
            (inBox.at.z > GUILD_TABLE.z) shouldBe true
            case.tap(slot) shouldBe false
            case.tap(wrong) shouldBe false
        }
        val stamp = frame().single { it.target != null }
        val pad = frame().single { it.key == "pad1" }
        stamp.target shouldBe GUILD_SEAL
        val grip = frame().single { it.key == "knob" }
        grip.focusTarget shouldBe stamp.target
        frame().filter { it.glow != null } shouldBe listOf(stamp, grip)
        stamp.at.x shouldBe pad.at.x
        stamp.at.z shouldBe pad.at.z
        (abs(stamp.bottom - pad.top) < 1e-8) shouldBe true
        case.tap(GUILD_SEAL) shouldBe true
        repeat(13) {
            case.tap(GUILD_SEAL) shouldBe false
            frame().none { it.target != null } shouldBe true
            frame().none { it.glow != null } shouldBe true
            if (case.elapsed == 8) {
                val parts = frame().associateBy { it.key }
                val wax = parts.getValue("wax")
                val press = parts.getValue("stamp")
                (abs(parts.getValue("front").top - parts.getValue("lid").bottom) < 1e-8) shouldBe true
                (abs(wax.top - press.bottom) < 1e-8) shouldBe true
                (abs(wax.at.x - press.at.x) < 1e-8) shouldBe true
                wax.at.z shouldBe press.at.z
            }
            if (case.elapsed == 16) frame().single { it.key == "stamp" }.at shouldBe stamp.at
            case.advance()
        }
        frame() shouldBe start.filter { it.key.startsWith("shelf") || it.key.startsWith("post") || it.key.startsWith("pad") }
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
            f.aim(GUILD_TABLE, z = 25.0)
            f.admit(5)
            f.game.isWorking(f.id) shouldBe false
            f.game.start(p) shouldBe false
            f.aim(GUILD_TABLE, z = 18.5)
            f.game.start(p) shouldBe true
            f.admit(5)
            val case = checkNotNull(f.game.currentCase(f.id))
            f.swing() shouldBe false
            case.progress shouldBe 0f
            f.aim(GUILD_TABLE, z = 25.0)
            f.clock.tick(2)
            f.game.isWorking(f.id) shouldBe false
            verify(exactly = 3) { f.pay.finish(f.id, any()) }
        }
    }

    "only a main-hand hit packs a sample with either button on a block or in the air" {
        for ((block, air) in jobClickActions) for (action in listOf(block, air)) GuildFixture().use { f ->
            val case = f.begin()
            val target = case.parts(GUILD_TABLE).first { it.target != null && it.material in case.needed }
            f.aim(target.at)
            f.interact(action, EquipmentSlot.OFF_HAND) shouldBe false
            f.swing(EquipmentSlot.OFF_HAND) shouldBe false
            case.progress shouldBe 0f
            f.aim(GUILD_TABLE.offset(dy = 5.0))
            f.interact(action) shouldBe false
            case.progress shouldBe 0f
            f.aim(target.at)
            f.interact(action) shouldBe true
            case.progress shouldBe 1f / 3
            f.swing()
            case.progress shouldBe 1f / 3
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
                f.aim(case.parts(GUILD_TABLE).first { it.target != null }.at)
                f.world.obstruction = RayTraceResult(p.eyeLocation.toVector().add(p.eyeLocation.direction))
                f.swing() shouldBe false
                f.world.obstruction = null
                f.aim(case.parts(GUILD_TABLE).first { it.target != null && it.material !in case.needed }.at)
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
                (f.game.currentCase(f.id)?.order != case.order) shouldBe true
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
            val first = f.begin()
            val n = f.handles.size
            val other = f.paper.server.addPlayer()
            other.teleport(f.player.location)
            f.game.start(other) shouldBe true
            f.admit(10)
            val second = checkNotNull(f.game.currentCase(other.uniqueId))
            val m = f.handles.size
            (m > n && n > 0) shouldBe true
            f.handles.forEachIndexed { index, handle ->
                val owner = if (index < n) f.id else other.uniqueId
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

private class GuildFixture : AutoCloseable {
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
    val game = OriginGuildGame(guildConfig(), world, renderer, pay, LifecycleTaskScope(clock)) { busy }

    init {
        every { renderer.spawnItem(any(), any()) } answers { mockk<PacketItemDisplay>(relaxed = true).also(handles::add) }
        every { renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(handles::add) }
        every { pay.amount } returns 20
        every { pay.begin(any(), any(), any(), any()) } answers { admit = thirdArg() }
        every { pay.completed(any(), any(), any(), any()) } answers { paid.add(thirdArg()); receipt = arg(3) }
        game.open()
    }

    fun aim(at: JobPoint, x: Double = 48.5, z: Double = 22.5) {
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
        aim(GUILD_TABLE)
        game.start(player) shouldBe true
        admit(10)
        return checkNotNull(game.currentCase(id))
    }

    fun complete(case: OriginGuildCase, block: Action = Action.LEFT_CLICK_BLOCK, air: Action = Action.LEFT_CLICK_AIR) {
        for ((i, good) in case.needed.reversed().withIndex()) {
            clock.tick(6)
            val target = case.parts(GUILD_TABLE).single { it.target != null && it.material == good }
            aim(target.at, x = if (i == 0) 47.15 else 49.85, z = 21.65)
            val action = if (i == 0) block else air
            val blocked = action == Action.LEFT_CLICK_BLOCK
            interact(action, blocked = blocked) shouldBe true
            if (blocked) swing() shouldBe true
            case.moving shouldBe true
            paid.isEmpty() shouldBe true
        }
        clock.tick(6)
        aim(case.parts(GUILD_TABLE).single { it.key == "knob" }.at)
        interact(air) shouldBe true
        swing()
        case.sealed shouldBe true
    }

    override fun close() {
        try { game.close() } finally { paper.close() }
        clock.timerCount() shouldBe 0
    }
}
