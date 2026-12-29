package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MainHand
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.RayTraceResult
import org.mockbukkit.mockbukkit.entity.ArmorStandMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.nio.file.Files
import java.util.UUID

class OriginPilloryTest : StringSpec({
    lateinit var f: PilloryFixture
    beforeEach { f = PilloryFixture() }
    afterEach { f.close() }

    "the three places share the raised stage while piles and exit stay on the plaza" {
        val plaza = f.settings.exit.y
        f.settings.exit.x shouldBe -22.0
        f.settings.piles.values.all { it.x == -24.25 } shouldBe true
        f.settings.feet.values.all { it.x == -27.0 } shouldBe true
        plaza shouldBe 67.0
        f.settings.piles.values.all { it.y == plaza } shouldBe true
        f.settings.feet.keys shouldBe PilloryKind.bays.toSet()
        f.settings.feet.values.map { it.y } shouldBe List(3) { plaza + 1.0 }
        val floor = f.settings.feet.getValue(PilloryKind.CAGE).block.getRelative(BlockFace.DOWN)
        floor.type = Material.AIR
        f.assign("cage", "Флуд") shouldContain "площадку"
        f.game.sentences.size shouldBe 0
    }

    "one static large notice contains literal evidence, only the prisoner sees a timer" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "1", "<red>обокрал", "новичка") shouldContain "1:00"
            val record = f.game.sentences.single()
            f.announcements.size shouldBe 0
            f.game.shown(PilloryKind.STOCKS) shouldBe true
            f.target.location shouldBe f.settings.feet.getValue(PilloryKind.STOCKS)
            f.notices.single() shouldBe "Offender\n" + "▌".repeat(12) + " 0%\n" + record.opener + "\n<red>обокрал новичка"
            verify { f.texts.single().viewRange = 56f / 64f }
            val anchor = PilloryKind.STOCKS.impactAnchor(f.target.location)
            verify { f.renderer.spawnText(anchor, any()) }
            verify { f.texts.single().transformation = match { it.translation.y == .82f && it.scale.y == 1.36f } }
            f.game.owns(f.target.uniqueId) shouldBe true
            f.game.owns(f.viewer.uniqueId) shouldBe false
            f.plain(f.target.nextComponentMessage()!!) shouldContain "1:00"
            val bar = f.target.activeBossBars().single()
            f.plain(bar.name()) shouldContain "1:00"
            bar.progress() shouldBe 1f
            f.viewer.activeBossBars().none() shouldBe true
            f.target.sendActionBar(Component.text("Other HUD"))
            f.viewer.nextActionBar() shouldBe null
            f.step(1000)
            f.notices.size shouldBe 1
            f.plain(bar.name()) shouldContain "0:59"
            f.target.nextComponentMessage() shouldBe null
            f.plain(f.target.nextActionBar()!!) shouldBe "Other HUD"
            val start = f.target.location
            PlayerMoveEvent(f.target, start, start.clone().add(1.0, .0, .0)).also(f.game::onMove).isCancelled shouldBe true
            PlayerTeleportEvent(f.target, start, f.settings.exit.clone()).also(f.game::onTeleport).isCancelled shouldBe true
            f.step(58_999)
            f.game.active(record.id) shouldBe true
            f.plain(bar.name()) shouldContain "0:01"
            f.step(1)
            f.game.owns(f.target.uniqueId) shouldBe false
            f.target.activeBossBars().none() shouldBe true
            f.game.sentences.size shouldBe 0
            f.scheduler.timerCount() shouldBe 1
            f.target.location shouldBe f.settings.exit
            f.world.persistentDataContainer.has(record.kind.key) shouldBe false
            verify(exactly = 0) { f.visuals.clearSupplies() }
        }
    }

    "each projectile has a short distinct callout without consecutive repeats" {
        for ((item, first) in mapOf(PilloryThrow.MANURE to "Обосран!", PilloryThrow.TOMATO to "Получай!")) {
            var phrase = f.settings.hitLine(item, null)
            phrase shouldBe first
            repeat(40) {
                val next = f.settings.hitLine(item, phrase)
                (next != phrase && next.length <= 12) shouldBe true
                phrase = next
            }
        }
        for (skeleton in listOf(false, true)) {
            var phrase = f.settings.retort(skeleton, null)
            repeat(40) {
                val next = f.settings.retort(skeleton, phrase)
                (next != phrase && next.length <= 23) shouldBe true
                phrase = next
            }
        }
    }

    "chat is opt-in and a standalone announcement flag is never displayed as part of the offence" {
        f.assign("stocks", "--announce") shouldContain "64"
        f.announcements.size shouldBe 0
        for (args in listOf(
            arrayOf("5", "--announce", "обокрал", "новичка"),
            arrayOf("обокрал", "новичка", "--announce"),
            arrayOf("--announce", "5", "обокрал новичка"),
        )) {
            f.assign("stocks", *args) shouldContain "5:00"
            f.game.sentences.single().crime shouldBe "обокрал новичка"
            f.announcements shouldBe listOf(f.target.uniqueId)
            f.announcements.clear()
            f.release()
        }
        f.assign("cage", "упомянул --announce") shouldContain "5:00"
        f.announcements.size shouldBe 0
    }

    "each impact costs one second and half a heart even at the stain limit, while only manure fills the meter" {
        f.game.execute("Mod", "ru", arrayOf("stocks", "offender", "Флуд"), f.target.uniqueId)
        f.notices.single().lines().first() shouldBe f.target.name
        val deadline = f.game.sentences.single().until
        val health = f.target.health
        val stains = mutableListOf(PilloryThrow.TOMATO)
        val notice = f.texts.single()
        f.hit(stains)
        f.game.sentences.single().until shouldBe deadline - 1000
        f.target.health shouldBe health - 1.0
        verify(exactly = 0) { notice.text(any()) }
        for (percent in listOf(8, 17, 25, 33, 42, 50, 58, 67, 75, 83, 92, 100)) {
            stains += PilloryThrow.MANURE
            f.hit(stains)
            f.target.health shouldBe health - stains.size
            verify { notice.text(match { f.plain(it).lines().take(2) == listOf(f.target.name, "▌".repeat(12) + " $percent%") }) }
        }
        f.game.sentences.single().until shouldBe deadline - 13_000
        f.hit(stains)
        f.step(1000)
        val updated = f.game.sentences.single()
        updated.until shouldBe deadline - 14_000
        f.target.health shouldBe health - 14.0
        f.hurts shouldBe List(14) { 0f }
        f.world.persistentDataContainer.get(updated.kind.key, PersistentDataType.STRING) shouldBe updated.encode()
        verify(exactly = 12) { notice.text(any()) }
        f.texts.size shouldBe 1
    }

    "impacts stop at one HP and never heal a prisoner already below it" {
        f.assign("stocks", "Флуд")
        val stains = mutableListOf(PilloryThrow.TOMATO)
        f.target.health = 1.5
        f.hit(stains)
        f.target.health shouldBe 1.0
        stains += PilloryThrow.MANURE
        f.hit(stains)
        f.target.health shouldBe 1.0
        f.target.health = .5
        stains += PilloryThrow.TOMATO
        f.hit(stains)
        f.target.health shouldBe .5
        f.hurts shouldBe listOf(0f)
        f.game.active(f.target.uniqueId) shouldBe true
    }

    "a prisoner can talk and throw the actual last shot back once without touching items or dealing damage" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            f.aimAtTarget()
            val other = f.paper.server.addPlayer("Other")
            other.teleport(f.viewer.location.clone().add(2.0, .0, .0))
            val before = f.viewer.health
            f.target.inventory.setItemInMainHand(ItemStack(Material.STICK))
            val inventory = f.target.inventory.contents.toList()
            f.replySwing()
            f.swap().isCancelled shouldBe false
            verify(exactly = 0) { f.visuals.throwAtPlayer(any(), any(), any(), any()) }
            val full = List(12) { PilloryThrow.MANURE } + PilloryThrow.TOMATO
            f.hit(full, source = other)
            f.hit(full, item = PilloryThrow.MANURE)
            val sentence = f.game.sentences.single()
            every { f.visuals.retort(PilloryKind.STOCKS, any()) } returns true
            repeat(2) { f.swap().isCancelled shouldBe true }
            verify(exactly = 1) { f.visuals.retort(PilloryKind.STOCKS, f.target.eyeLocation) }
            var contact: (() -> Unit)? = null
            every { f.visuals.throwAtPlayer(any(), any(), any(), any()) } answers { contact = lastArg() }
            f.replySwing(EquipmentSlot.OFF_HAND)
            contact shouldBe null
            f.replySwing()
            f.replySwing()
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.MANURE, originPilloryRelease(f.target),
                match { f.viewer.boundingBox.contains(it.toVector()) }, any()) }
            verify(exactly = 0) { f.renderer.spawnBlock(any(), any()) }
            checkNotNull(contact).invoke()
            f.step(50)
            verify(exactly = originPilloryStain(null, PilloryThrow.MANURE, 0).worn.size) {
                f.renderer.spawnBlock(any(), any())
            }
            f.viewer.health shouldBe before
            f.game.sentences.single() shouldBe sentence
            f.target.inventory.contents.toList() shouldBe inventory
            f.hurts.size shouldBe 2
        }
    }

    "a wall blocks a return, right click works up to the last millisecond and the thrower can dodge" {
        failOnUnsupportedMockBukkitOperation {
            f.target.gameMode = GameMode.CREATIVE
            f.assign("cage", "Флуд")
            f.aimAtTarget()
            f.hit(listOf(PilloryThrow.TOMATO))
            f.world.obstruction = RayTraceResult(f.viewer.eyeLocation.toVector())
            f.replySwing()
            verify(exactly = 0) { f.visuals.throwAtPlayer(any(), any(), any(), any()) }
            f.world.obstruction = null
            f.step(4_999)
            var contact: (() -> Unit)? = null
            every { f.visuals.throwAtPlayer(any(), any(), any(), any()) } answers { contact = lastArg() }
            val click = PlayerInteractEvent(f.target, Action.RIGHT_CLICK_AIR, null, null, BlockFace.UP, EquipmentSlot.HAND)
            f.game.spectators.onBlock(click)
            f.replySwing()
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.TOMATO, any(), any(), any()) }
            f.viewer.teleport(f.viewer.location.clone().add(1.0, .0, .0))
            checkNotNull(contact).invoke()
            f.step(1)
            f.swap().isCancelled shouldBe false
            verify(exactly = 0) { f.renderer.spawnBlock(any(), any()) }
            f.hit(listOf(PilloryThrow.MANURE))
            f.step(5_000)
            f.replySwing()
            verify(exactly = 1) { f.visuals.throwAtPlayer(any(), any(), any(), any()) }
        }
    }

    "no reply switches to a bystander, a hidden player, or another sentence" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            f.aimAtTarget()
            val mud = listOf(PilloryThrow.MANURE)
            f.hit(mud)
            f.viewer.isInvisible = true
            f.replySwing()
            f.viewer.isInvisible = false
            verify(exactly = 0) { f.visuals.throwAtPlayer(any(), any(), any(), any()) }
            f.hit(mud)
            f.release()
            f.assign("stocks", "Флуд")
            f.replySwing()
            f.swap().isCancelled shouldBe false
            verify(exactly = 0) { f.visuals.throwAtPlayer(any(), any(), any(), any()) }
            f.hit(mud)
            var contact: (() -> Unit)? = null
            every { f.visuals.throwAtPlayer(any(), any(), any(), any()) } answers { contact = lastArg() }
            val bystander = f.paper.server.addPlayer("Bystander")
            val attack = PrePlayerAttackEntityEvent(f.target, bystander, true)
            f.game.spectators.onAttack(attack)
            attack.isCancelled shouldBe true
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.MANURE, any(),
                match { f.viewer.boundingBox.contains(it.toVector()) }, any()) }
            f.release()
            f.assign("stocks", "Флуд")
            checkNotNull(contact).invoke()
            f.step(50)
            verify(exactly = 0) { f.renderer.spawnBlock(any(), any()) }
        }
    }

    "suppressed swings cannot extend the gesture guard indefinitely while a prisoner clicks a block" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            f.aimAtTarget()
            fun block() {
                val floor = f.target.location.block.getRelative(BlockFace.DOWN)
                val click = PlayerInteractEvent(f.target, Action.LEFT_CLICK_BLOCK, null, floor, BlockFace.UP, EquipmentSlot.HAND)
                f.game.spectators.onBlock(click)
                click.useInteractedBlock() shouldBe org.bukkit.event.Event.Result.DENY
                f.replySwing()
            }
            block()
            f.hit(listOf(PilloryThrow.MANURE), 100)
            block()
            f.step(100)
            block()
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.MANURE, any(), any(), any()) }
        }
    }

    "a fresh hit waits for each control to be ready and removes a hidden target from the hint" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            f.aimAtTarget()
            val mud = listOf(PilloryThrow.MANURE)
            var ready = true
            every { f.visuals.canRetort(PilloryKind.STOCKS) } answers { ready }
            every { f.visuals.retort(PilloryKind.STOCKS, any()) } answers { ready = false; true }
            f.hit(mud)
            val english = f.target.locale().language == "en"
            fun hint(throwBack: Boolean, speak: Boolean) {
                f.bars.last() shouldBe pilloryReplyHint(english, throwBack, speak)
            }
            hint(true, true)
            f.swap()
            hint(true, false)
            f.replySwing()
            f.hit(mud, 250)
            hint(false, false)
            f.step(949)
            hint(false, false)
            f.step(1)
            hint(true, false)
            f.viewer.isInvisible = true
            ready = true
            f.step(50)
            hint(false, true)
            f.step(4_000)
            hint(false, false)
        }
    }

    "a hit in the last second frees only its target at contact" {
        f.assign("stocks", "1", "Флуд")
        f.assignTo(f.viewer, "cage", "2", "Спам")
        val other = f.game.seated(f.viewer)
        f.step(59_250)
        val health = f.target.health
        val otherHealth = f.viewer.health
        f.game.active(f.target.uniqueId) shouldBe true
        f.hit(listOf(PilloryThrow.TOMATO))
        f.target.health shouldBe health - 1.0
        f.viewer.health shouldBe otherHealth
        f.game.active(f.target.uniqueId) shouldBe false
        f.game.sentences.single() shouldBe other
        f.target.location shouldBe f.settings.exit
        f.world.persistentDataContainer.has(PilloryKind.STOCKS.key) shouldBe false
    }

    "release leaves clothing marks for fifteen minutes across a reload, independently of street splashes" {
        failOnUnsupportedMockBukkitOperation {
            f.assignTo(f.viewer, "cage", "1", "Флуд")
            val bar = f.viewer.activeBossBars().single()
            val id = f.viewer.uniqueId
            val mud = PilloryThrow.MANURE
            val red = PilloryThrow.TOMATO
            val blocks = mutableListOf<PacketBlockDisplay>()
            every { f.renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
            every { f.visuals.tick(any()) } answers {
                firstArg<(PilloryKind, PilloryHit) -> Unit>()(PilloryKind.CAGE, PilloryHit(f.target, mud, listOf(mud), -90f))
            }
            f.step(50)
            f.plain(bar.name()) shouldContain "0:59"
            every { f.visuals.tick(any()) } returns Unit
            f.release(f.viewer)
            f.viewer.activeBossBars().none() shouldBe true
            f.step(1)
            val worn = originPilloryStain(null, mud, 0).worn.size
            blocks.size shouldBe worn
            blocks.forEach { display ->
                verify { display.attachTo(f.viewer) }
                verify(exactly = 0) { display.hideFrom(id) }
            }
            f.restart()
            blocks.forEach { display -> verify(exactly = 1) { display.remove() } }
            f.step(899_998)
            blocks.size shouldBe 2 * worn
            val last = blocks.last()
            verify(exactly = 0) { last.remove() }
            f.target.teleport(f.viewer.location.clone().add(3.0, .0, .0))
            var hit: (() -> Unit)? = null
            every { f.visuals.throwAtPlayer(any(), any(), any(), any()) } answers { hit = lastArg() }
            f.game.throwAtPlayer(f.target, f.viewer, red, f.target.eyeLocation, f.viewer.eyeLocation)
            checkNotNull(hit).invoke()
            f.step(1)
            verify(exactly = 1) { last.remove() }
            val fresh = blocks.last()
            verify(exactly = 0) { fresh.remove() }
            f.step(29_998)
            verify(exactly = 0) { fresh.remove() }
            f.step(1)
            blocks.forEach { display -> verify(exactly = 1) { display.remove() } }
            f.world.persistentDataContainer.keys.none { it.key.startsWith("pillory_stains_") } shouldBe true
        }
    }

    "a new hit on the exact expiry tick never renews the previous set of street stains" {
        failOnUnsupportedMockBukkitOperation {
            val id = f.viewer.uniqueId
            val blocks = mutableListOf<PacketBlockDisplay>()
            every { f.renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
            PillorySplashes(f.world, f.renderer).use { stains ->
                stains.hit(id, PilloryThrow.TOMATO, f.now)
                stains.tick(f.now) { false }
                val old = blocks.toList()
                old.isNotEmpty() shouldBe true
                stains.hit(id, PilloryThrow.MANURE, f.now + 30_000)
                stains.tick(f.now + 30_000) { false }
                old.forEach { display -> verify(exactly = 1) { display.remove() } }
                blocks.size - old.size shouldBe originPilloryStain(null, PilloryThrow.MANURE, 0).worn.size
            }
        }
    }

    "a temporary display failure retries independently and does not lose the expiry deadline" {
        failOnUnsupportedMockBukkitOperation {
            val blocks = mutableListOf<PacketBlockDisplay>()
            every { f.renderer.spawnBlock(any(), any()) } throws IllegalStateException("viewer unavailable")
            PillorySplashes(f.world, f.renderer).use { stains ->
                stains.hit(f.viewer.uniqueId, PilloryThrow.MANURE, f.now)
                stains.tick(f.now) { false }
                stains.active shouldBe true
                every { f.renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
                stains.tick(f.now + 4_999) { false }
                blocks.isEmpty() shouldBe true
                stains.tick(f.now + 5_000) { false }
                blocks.isNotEmpty() shouldBe true
                stains.tick(f.now + 30_000) { false }
                stains.active shouldBe false
                blocks.forEach { display -> verify(exactly = 1) { display.remove() } }
            }
        }
    }

    "a visitor who dodges the shot or leaves before impact stays clean and takes no damage" {
        failOnUnsupportedMockBukkitOperation {
            f.aimAtTarget()
            f.target.teleport(f.viewer.location.clone().add(3.0, .0, .0))
            val initial = f.viewer.health
            var hit: (() -> Unit)? = null
            every { f.visuals.throwAtPlayer(any(), any(), any(), any()) } answers { hit = lastArg() }
            for (shift in listOf(2.0, -2.0)) {
                f.game.throwAtPlayer(f.target, f.viewer, PilloryThrow.MANURE, f.target.eyeLocation, f.viewer.eyeLocation)
                f.viewer.teleport(f.viewer.location.clone().add(shift, .0, .0))
                checkNotNull(hit).invoke()
                f.step(350)
            }
            verify(exactly = 0) { f.renderer.spawnBlock(any(), any()) }
            f.viewer.health shouldBe initial
            f.game.sentences.isEmpty() shouldBe true
        }
    }

    "does not take a place on invalid input, blocked ground or an unresolved target" {
        for (duration in listOf("-1", "0", "61", "99999999999"))
            f.assign("stocks", duration, "Флуд") shouldContain "60"
        for (reason in listOf(" ", "x".repeat(65), "§c", "кик\nещё", "\u202e", "\u2029"))
            f.assign("cage", "1", reason) shouldContain "64"
        f.game.execute("Mod", "ru", arrayOf("cage", f.target.name, "Флуд"), null).message() shouldContain "онлайн"
        f.settings.feet.getValue(PilloryKind.STOCKS).block.type = Material.GRANITE
        f.assign("stocks", "Флуд") shouldContain "площадку"
        f.game.sentences.size shouldBe 0
        f.announcements.size shouldBe 0
        f.scheduler.timerCount() shouldBe 1
    }

    "a failed hanging scene clears the mount and restores the original position and pose" {
        failOnUnsupportedMockBukkitOperation {
            f.target.teleport(f.settings.exit.clone().add(3.0, .0, .0))
            val before = f.target.location
            f.target.isSneaking = true
            every { f.visuals.show(PilloryKind.HANGING, any(), any(), any()) } throws IllegalStateException("render failure")
            f.assign("hanging", "Флуд") shouldContain "площадку"
            f.target.location shouldBe before
            f.target.isSneaking shouldBe true
            f.target.vehicle shouldBe null
            f.game.sentences.size shouldBe 0
            f.announcements.size shouldBe 0
            f.scheduler.timerCount() shouldBe 1
        }
    }

    "distinct openers, shared piles and a frozen sentence returning to its free place" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("cage", "Флуд") shouldContain "5:00"
            f.assign("stocks", "Флуд") shouldContain "уже"
            f.assignTo(f.viewer, "cage", "Флуд") shouldContain "занято"
            f.assignTo(f.viewer, "stocks", "Флуд") shouldContain "5:00"
            verify(exactly = 1) { f.visuals.supplies(any(), any()) }
            f.game.sentences.map { it.opener }.toSet().size shouldBe 2
            val record = checkNotNull(f.game.seated(f.target))
            f.quit()
            f.game.shown(record.kind) shouldBe false
            f.game.active(record.id) shouldBe true
            f.game.sentences.single().id shouldBe f.viewer.uniqueId
            f.list().contains(f.target.name) shouldBe false
            f.step(10_000)
            f.join()
            f.game.seated(f.target) shouldBe record.copy(until = record.until + 10_000)
            f.quit()
            f.release() shouldContain f.target.name
            f.game.active(record.id) shouldBe false
            f.announcements.size shouldBe 0
            f.game.sentences.size shouldBe 1
        }
    }

    "reload restores the world record without a second public announcement and drops invalid data" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "10", "Обман", "--announce") shouldContain "10:00"
            val marks = List(12) { PilloryThrow.MANURE } + List(6) { PilloryThrow.TOMATO }
            f.hit(marks, 500)
            val previous = f.game.sentences.single()
            previous.stains shouldBe marks
            f.world.persistentDataContainer.set(PilloryKind.CAGE.key, PersistentDataType.STRING, "bad")
            f.restart()
            f.step(30_000)
            f.game.sentences.single() shouldBe previous
            f.notices.last().lines().take(2) shouldBe listOf(f.target.name, "▌".repeat(12) + " 100%")
            verify { f.visuals.show(PilloryKind.STOCKS, any(), f.target, marks) }
            f.game.shown(previous.kind) shouldBe true
            f.world.persistentDataContainer.has(PilloryKind.CAGE.key) shouldBe false
            f.announcements.size shouldBe 1
            f.release()
            f.assign("stocks", "Обман") shouldContain "5:00"
            (previous.opener == f.game.sentences.single().opener) shouldBe false
            f.game.sentences.single().stains shouldBe emptyList()
        }
    }

    "a legacy world record stops holding a place at startup and keeps its remaining time" {
        f.quit()
        val old = PillorySentence(PilloryKind.CAGE, f.target.uniqueId, f.target.name, f.now + 12_345, "Злодей", "Флуд")
        val storage = f.world.persistentDataContainer
        storage.set(old.kind.key, PersistentDataType.STRING, old.encode())
        f.restart()
        storage.has(old.kind.key) shouldBe false
        f.game.sentences.isEmpty() shouldBe true
        f.scheduler.timerCount() shouldBe 1
        f.step(20_000)
        f.join()
        f.game.seated(f.target) shouldBe old.copy(until = f.now + 12_345)
        f.announcements.size shouldBe 0
    }

    "an offline sentence survives restart and resumes in a free place with its stains and exact balance" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "1", "--announce", "Флуд")
            f.hit(listOf(PilloryThrow.MANURE), 4321)
            val saved = f.game.sentences.single()
            val remaining = saved.until - f.now
            f.quit()
            f.game.sentences.isEmpty() shouldBe true
            f.list() shouldContain "свободны"
            f.step(90_000)
            f.restart()
            f.game.active(saved.id) shouldBe true
            f.assignTo(f.viewer, "stocks", "Спам") shouldContain "5:00"
            val replacement = checkNotNull(f.game.seated(f.viewer))
            f.join()
            val resumed = checkNotNull(f.game.seated(f.target))
            (resumed.kind != saved.kind) shouldBe true
            resumed shouldBe saved.copy(kind = resumed.kind, until = f.now + remaining)
            f.game.seated(f.viewer) shouldBe replacement
            f.announcements shouldBe listOf(saved.id)
        }
    }

    "a returning prisoner waits while all three places are taken, even across a second quit and join" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "1", "--announce", "Флуд")
            f.step(2500)
            f.quit()
            val second = f.paper.server.addPlayer("Second")
            val third = f.paper.server.addPlayer("Third")
            f.assignTo(f.viewer, "stocks", "Спам")
            f.assignTo(second, "cage", "Спам")
            f.assignTo(third, "hanging", "Спам")
            val occupied = f.game.sentences.toSet()
            occupied.size shouldBe 3
            f.join()
            f.step(70_000)
            f.game.active(f.target.uniqueId) shouldBe true
            f.game.sentences.toSet() shouldBe occupied
            f.list().contains(f.target.name) shouldBe false
            f.quit()
            f.join()
            f.now += 1000
            f.release(second) shouldContain second.name
            f.scheduler.tick(2)
            val resumed = checkNotNull(f.game.seated(f.target))
            resumed.kind shouldBe PilloryKind.CAGE
            resumed.until shouldBe f.now + 57_500
            f.game.sentences.toSet() shouldBe occupied.filterNot { it.id == second.uniqueId }.toSet() + resumed
            f.announcements shouldBe listOf(f.target.uniqueId)
        }
    }

    "release while offline returns a former prisoner to the plaza without disturbing a new occupant" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("cage", "Флуд") shouldContain "5:00"
            f.quit()
            f.assignTo(f.viewer, "cage", "Флуд") shouldContain "5:00"
            f.release() shouldContain f.target.name
            f.restart()
            f.join()
            f.game.active(f.target.uniqueId) shouldBe false
            f.target.location shouldBe f.settings.exit
            f.game.seated(f.viewer)?.kind shouldBe PilloryKind.CAGE
        }
    }

    "a failed flight never releases other prisoners or cancels an arrival" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд") shouldContain "5:00"
            val remote = UUID.randomUUID()
            f.game.execute("Mod", "ru", arrayOf("cage", "Other", "Спам"), remote).transfer() shouldBe true
            every { f.visuals.tick(any()) } throws IllegalStateException("flight failed")
            f.step(500)
            verify(exactly = 1) { f.visuals.clearFlights() }
            f.game.active(f.target.uniqueId) shouldBe true
            f.game.active(remote) shouldBe true
            f.game.shown(PilloryKind.STOCKS) shouldBe true
        }
    }

    "a login teleport veto leaves a remote arrival pending until placement or its original deadline" {
        failOnUnsupportedMockBukkitOperation {
            val arriving = PlayerMock(f.paper.server, "Traveller")
            var veto = true
            f.paper.server.pluginManager.registerEvents(object : Listener {
                @EventHandler
                fun syncing(event: PlayerTeleportEvent) {
                    if (veto && event.player == arriving) event.isCancelled = true
                }
            }, f.paper.createSimplePlugin("PilloryArrivalVeto"))
            fun reserve() = f.game.execute("Mod", "ru", arrayOf("stocks", arriving.name, "1", "--announce", "Флуд"), arriving.uniqueId)
            reserve().transfer() shouldBe true
            f.paper.server.addPlayer(arriving)
            f.step(500)
            f.game.active(arriving.uniqueId) shouldBe true
            f.game.shown(PilloryKind.STOCKS) shouldBe false
            f.world.persistentDataContainer.has(PilloryKind.STOCKS.key) shouldBe false
            f.announcements.size shouldBe 0
            veto = false
            f.step(1000)
            f.game.seated(arriving)?.until shouldBe f.now + 60_000
            f.step(1000)
            f.announcements shouldBe listOf(arriving.uniqueId)
            f.release(arriving)
            arriving.disconnect() shouldBe true
            reserve().transfer() shouldBe true
            veto = true
            arriving.reconnect() shouldBe true
            f.step(19_999)
            f.game.active(arriving.uniqueId) shouldBe true
            f.step(1)
            f.game.active(arriving.uniqueId) shouldBe false
            f.game.sentences.size shouldBe 0
            f.announcements shouldBe listOf(arriving.uniqueId)
        }
    }

    "a failed display after a successful arrival teleport rolls back once and frees the bay" {
        failOnUnsupportedMockBukkitOperation {
            val arriving = PlayerMock(f.paper.server, "Traveller")
            f.game.execute("Mod", "ru", arrayOf("stocks", arriving.name, "1", "--announce", "Флуд"), arriving.uniqueId)
                .transfer() shouldBe true
            f.paper.server.addPlayer(arriving)
            every { f.visuals.show(PilloryKind.STOCKS, any(), arriving, any()) } throws IllegalStateException("render failed")
            f.step(1000)
            f.game.sentences.size shouldBe 0
            f.game.active(arriving.uniqueId) shouldBe false
            f.announcements.size shouldBe 0
            arriving.location shouldBe f.settings.exit
            f.step(1000)
            verify(exactly = 1) { f.visuals.show(PilloryKind.STOCKS, any(), arriving, any()) }
        }
    }

    "remote arrival is reserved by UUID, expires quietly and can be released before travel" {
        failOnUnsupportedMockBukkitOperation {
            val arriving = PlayerMock(f.paper.server, "Traveller")
            fun request() = f.game.execute("Mod", "ru", arrayOf("stocks", arriving.name, "1", "--announce", "Флуд"), arriving.uniqueId)
            request().transfer() shouldBe true
            f.game.active(arriving.uniqueId) shouldBe true
            f.game.execute("Mod", "ru", arrayOf("list"), null).message() shouldContain "В пути"
            f.world.persistentDataContainer.has(PilloryKind.STOCKS.key) shouldBe false
            f.assign("stocks", "Кража") shouldContain "занято"
            f.game.execute("Mod", "ru", arrayOf("release", arriving.name), null)
            f.game.active(arriving.uniqueId) shouldBe false
            request().transfer() shouldBe true
            f.step(20_001)
            f.game.sentences.size shouldBe 0
            f.announcements.size shouldBe 0
            request().transfer() shouldBe true
            f.paper.server.addPlayer(arriving)
            f.step(2000)
            f.announcements shouldBe listOf(arriving.uniqueId)
            f.game.sentences.single().until shouldBe f.now + 60_000
            f.game.shown(PilloryKind.STOCKS) shouldBe true
            f.game.execute("Mod", "ru", arrayOf("release", arriving.name), null)
            val quiet = PlayerMock(f.paper.server, "Quiet")
            f.game.execute("Mod", "ru", arrayOf("cage", quiet.name, "1", "Флуд"), quiet.uniqueId).transfer() shouldBe true
            f.paper.server.addPlayer(quiet)
            f.step(2000)
            f.game.shown(PilloryKind.CAGE) shouldBe true
            f.announcements shouldBe listOf(arriving.uniqueId)
        }
    }

    "suspended cage seats its player and removes the seat at release" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("hanging", "1", "Флуд") shouldContain "1:00"
            val chair = f.target.vehicle as ArmorStand
            chair.isMarker shouldBe true
            chair.isPersistent shouldBe false
            chair.isVisible shouldBe false
            f.step(2000)
            f.game.inPlace(f.target, PilloryKind.HANGING) shouldBe true
            f.release()
            chair.isValid shouldBe false
            f.target.vehicle shouldBe null
        }
    }

    "three mounted punishments use separate bays and a fourth assignment is refused until release" {
        failOnUnsupportedMockBukkitOperation {
            val spinner = f.paper.server.addPlayer("Spinner")
            val hanging = f.paper.server.addPlayer("Hanging")
            f.assign("dunk", "Флуд") shouldContain "Стул над чаном"
            f.assignTo(spinner, "spin", "Флуд") shouldContain "Вертушка"
            f.assignTo(hanging, "hanging", "Спам") shouldContain "5:00"
            val dunk = checkNotNull(f.game.seated(f.target))
            val spin = checkNotNull(f.game.seated(spinner))
            val fallback = checkNotNull(f.game.seated(hanging))
            dunk.bay shouldBe null
            spin.bay shouldBe null
            fallback.bay shouldBe PilloryKind.CAGE
            f.game.anchor(dunk) shouldBe f.settings.feet.getValue(PilloryKind.HANGING)
            f.game.anchor(spin) shouldBe f.settings.feet.getValue(PilloryKind.STOCKS)
            f.game.anchor(fallback) shouldBe f.settings.feet.getValue(PilloryKind.CAGE)
            listOf(f.target, spinner, hanging).map { checkNotNull(it.vehicle).uniqueId }.toSet().size shouldBe 3
            f.assignTo(f.viewer, "cage", "Спам") shouldContain "Все три места"
            f.game.active(f.viewer.uniqueId) shouldBe false
            f.game.sentences.toSet() shouldBe setOf(dunk, spin, fallback)
            f.release(hanging)
            f.assignTo(f.viewer, "cage", "Спам") shouldContain "5:00"
            f.game.seated(f.target) shouldBe dunk
            f.game.seated(spinner) shouldBe spin
            f.game.seated(f.viewer)?.kind shouldBe PilloryKind.CAGE
        }
    }

    "a displaced spinning chair skips an obstructed second bay" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд") shouldContain "5:00"
            f.settings.feet.getValue(PilloryKind.CAGE).block.type = Material.GRANITE
            f.assignTo(f.viewer, "spin", "Флуд") shouldContain "Вертушка"
            f.game.seated(f.viewer)?.slot shouldBe PilloryKind.HANGING
        }
    }

    "the same passenger dips into the tank and returns without losing health or time to the board" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("dunk", "Флуд")
            val record = f.game.sentences.single()
            val seat = checkNotNull(f.target.vehicle)
            val start = seat.location
            val health = f.target.health
            f.game.dunk(record.id)
            repeat(17) { f.step(50) }
            f.target.vehicle shouldBe seat
            (seat.location.y < start.y - 1.5) shouldBe true
            f.game.dunk(record.id)
            repeat(PilloryDunk.DURATION - 17) { f.step(50) }
            f.game.moving(record.kind) shouldBe false
            f.target.vehicle shouldBe seat
            seat.location shouldBe start
            f.game.sentences.single() shouldBe record
            f.target.health shouldBe health
            verify(exactly = 1) { f.visuals.animate(record.kind, any(), PilloryDunk.SPLASH) }
        }
    }

    "only a tomato hitting the board tips the chair on contact, even when thrown by right click" {
        failOnUnsupportedMockBukkitOperation {
            val kind = PilloryKind.DUNK
            f.assign("dunk", "Флуд")
            val record = f.game.sentences.single()
            val board = PilloryDunk.target(f.game.anchor(record))
            var contact: (() -> Unit)? = null
            every { f.visuals.throwAtBoard(any(), any(), any()) } answers { contact = thirdArg<() -> Unit>() }
            f.take(PilloryThrow.MANURE)
            f.aim(board)
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.miss(PilloryThrow.MANURE, any(), any()) }
            verify(exactly = 0) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
            f.game.moving(kind) shouldBe false
            f.step(1500)
            f.take(PilloryThrow.TOMATO)
            f.aim(f.game.bodyCentre(record))
            f.swing()
            verify(exactly = 1) { f.visuals.throwAt(kind, PilloryThrow.TOMATO, any(), any(), f.viewer) }
            f.hit(listOf(PilloryThrow.TOMATO))
            f.game.moving(kind) shouldBe false
            f.step(1500)
            f.take(PilloryThrow.TOMATO)
            f.aim(board)
            f.game.spectators.onBlock(PlayerInteractEvent(f.viewer, Action.RIGHT_CLICK_AIR, null, null,
                BlockFace.UP, EquipmentSlot.HAND))
            f.swing()
            verify(exactly = 1) { f.visuals.throwAtBoard(any(), any(), any()) }
            f.carry.held(f.viewer.uniqueId) shouldBe null
            f.game.moving(kind) shouldBe false
            checkNotNull(contact).invoke()
            f.game.moving(kind) shouldBe true
            f.release()
            f.game.moving(kind) shouldBe false
            f.target.vehicle shouldBe null
            f.scheduler.timerCount() shouldBe 1
        }
    }

    "the first body hit starts the spinner after a move and a reconnect restores a stationary seat" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "2", "--announce", "Флуд")
            val original = f.game.sentences.single()
            f.canManage = true
            f.manage()
            f.choose("spin")
            val kind = PilloryKind.SPIN
            val spin = f.game.sentences.single()
            spin shouldBe original.copy(kind = kind)
            val seat = checkNotNull(f.target.vehicle)
            f.take(PilloryThrow.MANURE)
            f.aim(f.game.bodyCentre(spin))
            f.swing()
            verify(exactly = 1) { f.visuals.throwAt(kind, PilloryThrow.MANURE, any(), any(), f.viewer) }
            f.game.moving(kind) shouldBe false
            f.hit(listOf(PilloryThrow.MANURE))
            f.game.moving(kind) shouldBe true
            val hit = f.game.sentences.single()
            hit.until shouldBe original.until - 1000
            repeat(PillorySpin.DURATION / 2) { f.step(50) }
            seat.location shouldBe PillorySpin.seat(f.game.anchor(hit), PillorySpin.DURATION / 2)
            f.quit()
            seat.isValid shouldBe false
            f.game.moving(kind) shouldBe false
            f.join()
            f.game.seated(f.target) shouldBe hit
            f.game.inPlace(f.target, kind) shouldBe true
            f.game.moving(kind) shouldBe false
            f.announcements shouldBe listOf(f.target.uniqueId)
        }
    }

    "an admin can move a stained prisoner through the original three places without a new sentence" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "2", "--announce", "обокрал", "новичка")
            f.manage().isCancelled shouldBe false
            f.dialog shouldBe null
            f.canManage = true
            f.manage(EquipmentSlot.OFF_HAND).isCancelled shouldBe false
            f.dialog shouldBe null
            f.manage().isCancelled shouldBe true
            val menu = checkNotNull(f.dialog)
            menu.buttons.map { it.id.value } shouldBe listOf("pillory_cage", "pillory_hanging", "pillory_dunk", "pillory_spin")
            val original = f.game.sentences.single()
            val stains = List(12) { PilloryThrow.MANURE }
            f.hit(stains, 18_000)
            f.choose("hanging")
            val expected = original.copy(kind = PilloryKind.HANGING, stains = stains, until = original.until - 1000)
            f.game.sentences.single() shouldBe expected
            f.notices.last().lines().take(2) shouldBe listOf(f.target.name, "▌".repeat(12) + " 100%")
            verify { f.texts.last().transformation = match { it.translation.y == .60f } }
            f.game.inPlace(f.target, expected.kind) shouldBe true
            val seat = f.target.vehicle as ArmorStand
            f.world.persistentDataContainer.has(PilloryKind.STOCKS.key) shouldBe false
            f.world.persistentDataContainer.get(expected.kind.key, PersistentDataType.STRING) shouldBe expected.encode()
            verify { f.visuals.show(PilloryKind.HANGING, any(), f.target, stains) }
            f.manage()
            f.choose("cage")
            f.target.vehicle shouldBe null
            seat.isValid shouldBe false
            f.game.sentences.single() shouldBe expected.copy(kind = PilloryKind.CAGE)
            f.choose("cage", menu)
            f.game.sentences.single().kind shouldBe PilloryKind.CAGE
            f.manage()
            f.choose("stocks")
            f.game.sentences.single() shouldBe expected.copy(kind = PilloryKind.STOCKS)
            f.choose("hanging", menu)
            f.game.sentences.single().kind shouldBe PilloryKind.STOCKS
            f.announcements shouldBe listOf(f.target.uniqueId)
            f.step(101_000)
            f.game.sentences.size shouldBe 0
            f.target.location shouldBe f.settings.exit
        }
    }

    "a vetoed change restores the original place even while all teleports are denied" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "2", "Флуд")
            val original = f.game.sentences.single()
            f.canManage = true
            f.manage()
            var vetoes = 0
            f.paper.server.pluginManager.registerEvents(object : Listener {
                @EventHandler
                fun veto(event: PlayerTeleportEvent) {
                    if (event.player == f.target) {
                        vetoes++
                        event.isCancelled = true
                    }
                }
            }, f.paper.createSimplePlugin("PilloryVeto"))
            f.choose("cage")
            f.step(1500)
            vetoes shouldBe 1
            f.game.seated(f.target) shouldBe original
            f.world.persistentDataContainer.get(original.kind.key, PersistentDataType.STRING) shouldBe original.encode()
        }
    }

    "switching rechecks admin rights and reservations, rolls back failed seating and ignores stale menus" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("cage", "Флуд")
            val original = f.game.sentences.single()
            f.canManage = true
            f.manage()
            f.canManage = false
            f.choose("stocks")
            f.game.sentences.single() shouldBe original
            f.canManage = true
            val other = f.paper.server.addPlayer("Second")
            f.assignTo(other, "stocks", "Флуд")
            f.choose("stocks")
            f.game.seated(f.target) shouldBe original
            f.game.seated(other)?.kind shouldBe PilloryKind.STOCKS
            f.manage()
            checkNotNull(f.dialog).buttons.map { it.id.value } shouldBe listOf("pillory_hanging", "pillory_dunk", "pillory_spin")
            every { f.visuals.show(PilloryKind.HANGING, any(), any(), any()) } throws IllegalStateException("render failure")
            f.choose("hanging")
            f.target.vehicle shouldBe null
            f.game.seated(f.target) shouldBe original
            f.game.inPlace(f.target, original.kind) shouldBe true
            f.world.persistentDataContainer.has(PilloryKind.HANGING.key) shouldBe false
            f.manage()
            f.release()
            f.choose("hanging")
            f.game.active(f.target.uniqueId) shouldBe false
            f.game.seated(other)?.kind shouldBe PilloryKind.STOCKS
        }
    }

    "the second skeleton works alone with both supplies and leaves every player bay available" {
        failOnUnsupportedMockBukkitOperation {
            f.settings.stocksSkeleton shouldBe false
            f.settings.winterAccessories shouldBe false
            f.restart(withoutRelic = true, standing = true)
            f.settings.relic shouldBe null
            val stocks = f.settings.feet.getValue(PilloryKind.STOCKS)
            verify(exactly = 1) { f.visuals.stocksSkeleton(stocks, true, any()) }
            every { f.visuals.stocksSkeletonVisible } returns true
            f.game.hasTargets shouldBe true
            f.scheduler.timerCount() shouldBe 1
            val reply = f.settings.stocksRetort(null)
            (f.settings.stocksRetort(reply) != reply) shouldBe true
            for ((mode, item) in listOf(GameMode.CREATIVE to PilloryThrow.TOMATO, GameMode.SURVIVAL to PilloryThrow.MANURE)) {
                f.viewer.gameMode = mode
                f.take(item)
                f.aim(stocks.clone().add(.38, 1.81, .0))
                f.swing()
                f.carry.held(f.viewer.uniqueId) shouldBe null
                verify(exactly = 1) { f.visuals.throwAtRelic(item, any(), any(), inStocks = true) }
                f.step(1500)
            }
            f.game.sentences.isEmpty() shouldBe true
            f.list() shouldContain "свободны"
            f.assign("stocks", "Флуд")
            f.assignTo(f.paper.server.addPlayer("Second"), "cage", "Спам")
            f.assignTo(f.paper.server.addPlayer("Third"), "hanging", "Спам")
            f.game.sentences.map { it.slot }.toSet() shouldBe PilloryKind.bays.toSet()
        }
    }

    "addscoren accepts both props in Creative and Survival with all three prisoner bays empty" {
        failOnUnsupportedMockBukkitOperation {
            val feet = checkNotNull(f.settings.relic)
            f.settings.relicName shouldBe "addscoren"
            val story = f.settings.monologue
            story.size shouldBe 18
            val pages = story.map(::pilloryPages)
            pages.sumOf { it.size } shouldBe 44
            pages.flatten().all { it.twoLines && it.text.lines().size == 2 } shouldBe true
            pages.map { group -> group.flatMap { it.text.lines() } } shouldBe story
            pages.first() shouldBe listOf(
                PilloryPage("«Я не знаю,\nпоймёшь ли ты меня,", true),
                PilloryPage("услышишь ли,\nно серьёзно…»", true),
                PilloryPage("Я, дурак, до сих пор\nжду, что она напишет.", false),
            )
            val excerpts = story.map { it.joinToString(" ") }
            excerpts.all { it.startsWith('«') && it.count { c -> c == '»' } == 1 } shouldBe true
            excerpts.first() shouldBe "«Я не знаю, поймёшь ли ты меня, услышишь ли, но серьёзно…» " +
                "Я, дурак, до сих пор жду, что она напишет."
            excerpts[2] shouldContain "и не видела, не собиралась ни в девушки тебе, ни в жёны»"
            excerpts.map { it.substringAfter('»').trim() }.filter(String::isNotEmpty) shouldBe listOf(
                "Я, дурак, до сих пор жду, что она напишет.",
                "А я всё о ней. Уже и мозгов-то нет.",
            )
            story.last().last() shouldBe "что мне, что тебе»"
            val head = PilloryRelic.head(feet)
            verify(exactly = 1) { f.visuals.relic(feet, "addscoren") }
            verify(exactly = 1) { f.visuals.supplies(any(), any()) }
            f.scheduler.timerCount() shouldBe 1
            val inventory = f.viewer.inventory.contents.toList()
            for ((index, mode) in listOf(GameMode.CREATIVE, GameMode.SURVIVAL).withIndex()) {
                f.viewer.gameMode = mode
                for (item in PilloryThrow.entries) {
                    f.viewer.inventory.itemInMainHand.type.isAir shouldBe true
                    f.take(item)
                    f.viewer.inventory.itemInMainHand.type.isAir shouldBe true
                    f.aim(head)
                    f.swing()
                    f.carry.held(f.viewer.uniqueId) shouldBe null
                    verify(exactly = index + 1) { f.visuals.throwAtRelic(item, any(), any()) }
                    f.viewer.inventory.contents.toList() shouldBe inventory
                    f.step(1500)
                }
            }
            verify(exactly = 0) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
            verify(atLeast = 1) { f.visuals.tick(any()) }
            f.game.sentences.isEmpty() shouldBe true
            f.list() shouldContain "свободны"
            f.announcements.isEmpty() shouldBe true
        }
    }

    "a miss or wall frees the hand and only an unobstructed hit reaches the intended target" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            val prisoner = f.game.sentences.single()
            val health = f.target.health
            f.take(PilloryThrow.TOMATO)
            f.aim(f.settings.exit.clone().add(3.0, 5.0, .0))
            val eye = f.viewer.eyeLocation
            f.click(Action.LEFT_CLICK_AIR).useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.miss(PilloryThrow.TOMATO, any(), match { it.distance(eye) in 9.99..10.01 }) }
            f.step(300)
            f.take(PilloryThrow.TOMATO)
            f.aim(PilloryRelic.head(checkNotNull(f.settings.relic)))
            val wall = f.viewer.eyeLocation.let { it.add(it.direction.multiply(1.7)) }
            f.world.obstruction = RayTraceResult(wall.toVector())
            f.viewer.gameMode = GameMode.CREATIVE
            val click = PlayerInteractEvent(f.viewer, Action.LEFT_CLICK_BLOCK, null, wall.block, BlockFace.UP, EquipmentSlot.HAND)
            f.game.spectators.onBlock(click)
            click.useInteractedBlock() shouldBe org.bukkit.event.Event.Result.DENY
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.miss(PilloryThrow.TOMATO, any(), match { it.distanceSquared(wall) < .0001 }) }
            verify(exactly = 2) { f.visuals.miss(any(), any(), any()) }
            verify(exactly = 0) { f.visuals.throwAtRelic(any(), any(), any()) }
            f.world.obstruction = null
            f.step(300)
            f.take(PilloryThrow.TOMATO)
            f.aim(PilloryRelic.head(checkNotNull(f.settings.relic)))
            f.swing()
            verify(exactly = 1) { f.visuals.throwAtRelic(PilloryThrow.TOMATO, any(), any()) }
            verify(exactly = 0) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
            f.step(1500)
            f.game.sentences.single() shouldBe prisoner
            f.target.health shouldBe health
            f.take(PilloryThrow.MANURE)
            f.aimAtTarget()
            f.swing()
            verify(exactly = 1) { f.visuals.throwAt(PilloryKind.STOCKS, PilloryThrow.MANURE, any(), any(), f.viewer) }
            f.hit(listOf(PilloryThrow.MANURE))
            f.game.sentences.single().until shouldBe prisoner.until - 1000
            f.target.health shouldBe health - 1.0
        }
    }

    "release and disconnect leave addscoren and both piles active until shutdown" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            f.release()
            f.take(PilloryThrow.TOMATO)
            f.assign("cage", "Спам")
            f.quit()
            f.game.sentences.isEmpty() shouldBe true
            f.aim(PilloryRelic.head(checkNotNull(f.settings.relic)))
            f.swing()
            verify(exactly = 1) { f.visuals.throwAtRelic(PilloryThrow.TOMATO, any(), any()) }
            verify(exactly = 1) { f.visuals.relic(any(), any()) }
            verify(exactly = 1) { f.visuals.supplies(any(), any()) }
            verify(exactly = 0) { f.visuals.clearSupplies() }
            verify(exactly = 0) { f.visuals.close() }
            f.scheduler.timerCount() shouldBe 1
            f.take(PilloryThrow.MANURE)
            f.game.close()
            verify(exactly = 1) { f.visuals.close() }
            f.scheduler.timerCount() shouldBe 0
            f.carry.held(f.viewer.uniqueId) shouldBe null
        }
    }

    "right clicking either pile takes once and an admin can still open the move menu without throwing" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            f.canManage = true
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                f.viewer.gameMode = mode
                for (item in PilloryThrow.entries) {
                    f.aimAtPile(item)
                    val floor = f.settings.piles.getValue(item).block.getRelative(BlockFace.DOWN)
                    for (action in listOf(Action.RIGHT_CLICK_BLOCK, Action.RIGHT_CLICK_AIR)) {
                        for (hand in listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
                            val event = PlayerInteractEvent(f.viewer, action, null,
                                if (action == Action.RIGHT_CLICK_BLOCK) floor else null, BlockFace.UP, hand)
                            f.game.spectators.onBlock(event)
                            event.useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
                            f.carry.held(f.viewer.uniqueId) shouldBe item
                        }
                    }
                    f.step(300)
                    f.viewer.teleport(f.target.location.clone().add(2.0, .0, .0))
                    val use = PlayerInteractEntityEvent(f.viewer, f.target, EquipmentSlot.HAND)
                    f.game.spectators.onUse(use)
                    f.game.onInteractEntity(use)
                    use.isCancelled shouldBe true
                    checkNotNull(f.dialog)
                    f.aimAtTarget()
                    f.click(Action.RIGHT_CLICK_AIR)
                    f.swing()
                    f.carry.held(f.viewer.uniqueId) shouldBe item
                    f.step(1500)
                    f.swing()
                    f.carry.held(f.viewer.uniqueId) shouldBe null
                }
            }
            verify(exactly = 4) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
        }
    }

    "a native pile click toggles once across block, swing and off-hand fallbacks and can swap props" {
        failOnUnsupportedMockBukkitOperation {
            val id = f.viewer.uniqueId
            val item = PilloryThrow.TOMATO
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                f.viewer.gameMode = mode
                f.aimAtPile(item)
                for (held in listOf(item, null)) {
                    f.game.spectators.onPile(f.viewer) shouldBe true
                    f.click(Action.LEFT_CLICK_BLOCK).useInteractedBlock() shouldBe org.bukkit.event.Event.Result.DENY
                    f.swing()
                    f.click(Action.RIGHT_CLICK_AIR)
                    f.click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND).useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
                    f.carry.held(id) shouldBe held
                    f.step(300)
                }
                f.take(item)
                f.take(PilloryThrow.MANURE)
                f.aimAtPile(PilloryThrow.MANURE)
                f.step(300)
                f.click(Action.RIGHT_CLICK_AIR)
                f.swing()
                f.carry.held(id) shouldBe null
                f.step(300)
            }
            verify(exactly = 0) { f.visuals.miss(any(), any(), any()) }
        }
    }

    "an off-hand-only use packet can throw a prop if the real main hand is empty" {
        failOnUnsupportedMockBukkitOperation {
            f.viewer.inventory.setItemInMainHand(ItemStack(Material.AIR))
            f.viewer.inventory.setItemInOffHand(ItemStack(Material.BREAD, 2))
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                f.viewer.gameMode = mode
                f.take(PilloryThrow.TOMATO)
                f.aim(f.settings.exit.clone().add(3.0, 5.0, .0))
                f.click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND).useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
                f.swing()
                f.carry.held(f.viewer.uniqueId) shouldBe null
                f.viewer.inventory.itemInOffHand.amount shouldBe 2
                f.step(300)
            }
            verify(exactly = 2) { f.visuals.miss(PilloryThrow.TOMATO, any(), any()) }
        }
    }

    "both modes can throw into open air, change slots or wait twelve seconds without touching real items" {
        failOnUnsupportedMockBukkitOperation {
            val id = f.viewer.uniqueId
            f.viewer.inventory.setItemInMainHand(ItemStack(Material.DIAMOND, 3))
            f.viewer.inventory.setItemInOffHand(ItemStack(Material.BREAD, 2))
            val before = f.viewer.inventory.contents.toList()
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                f.viewer.gameMode = mode
                f.take(PilloryThrow.TOMATO)
                f.aim(f.settings.exit.clone().add(3.0, 5.0, .0))
                f.click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND).useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
                f.carry.held(id) shouldBe PilloryThrow.TOMATO
                f.click(Action.RIGHT_CLICK_AIR).useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
                f.click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND).useItemInHand() shouldBe org.bukkit.event.Event.Result.DENY
                f.swing()
                f.carry.held(id) shouldBe null
                f.step(300)
                f.take(PilloryThrow.MANURE)
                val slot = PlayerItemHeldEvent(f.viewer, 0, 1)
                f.game.spectators.onHeld(slot)
                slot.isCancelled shouldBe false
                f.carry.held(id) shouldBe null
                f.step(300)
                f.take(PilloryThrow.MANURE)
                f.step(11_999)
                f.carry.held(id) shouldBe PilloryThrow.MANURE
                f.step(1)
                f.carry.held(id) shouldBe null
                f.viewer.inventory.contents.toList() shouldBe before
            }
            verify(exactly = 2) { f.visuals.miss(PilloryThrow.TOMATO, any(), any()) }
        }
    }

    "native attack and use throw at the player in front of the stocks without a second hit or damage" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд")
            val other = f.paper.server.addPlayer("Bystander")
            val before = other.health
            f.take(PilloryThrow.TOMATO)
            f.aimAtTarget()
            val eye = f.viewer.eyeLocation
            other.teleport(eye.clone().add(eye.direction.multiply(2.0)).subtract(.0, 1.0, .0))
            val attack = PrePlayerAttackEntityEvent(f.viewer, other, true)
            f.game.spectators.onAttack(attack)
            attack.isCancelled shouldBe true
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            other.health shouldBe before
            verify(exactly = 1) {
                f.visuals.throwAtPlayer(PilloryThrow.TOMATO, any(), match { it.distance(eye) in 1.4..2.0 }, any())
            }
            verify(exactly = 0) { f.visuals.miss(any(), any(), any()) }
            verify(exactly = 0) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
            f.step(300)
            f.take(PilloryThrow.MANURE)
            f.aimAtTarget()
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.miss(PilloryThrow.MANURE, any(), any()) }
            f.step(900)
            f.canManage = true
            f.viewer.gameMode = GameMode.CREATIVE
            f.take(PilloryThrow.MANURE)
            f.aimAtTarget()
            val use = PlayerInteractEntityEvent(f.viewer, other, EquipmentSlot.HAND)
            f.game.spectators.onUse(use)
            f.game.onInteractEntity(use)
            use.isCancelled shouldBe true
            f.dialog shouldBe null
            f.click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND)
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.MANURE, any(), any(), any()) }
            other.health shouldBe before
            f.step(1200)
            f.canManage = false
            other.teleport(eye.clone().add(eye.direction.multiply(8.0)).subtract(.0, 1.0, .0))
            f.take(PilloryThrow.MANURE)
            f.aimAtTarget()
            val prisonerUse = PlayerInteractEntityEvent(f.viewer, f.target, EquipmentSlot.HAND)
            f.game.spectators.onUse(prisonerUse)
            prisonerUse.isCancelled shouldBe true
            f.swing()
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.throwAt(PilloryKind.STOCKS, PilloryThrow.MANURE, any(), any(), f.viewer) }
            verify(exactly = 1) { f.visuals.miss(any(), any(), any()) }
        }
    }

    "a clicked visitor in front of a pile takes the throw before the pile receives input" {
        failOnUnsupportedMockBukkitOperation {
            val other = f.paper.server.addPlayer("Near")
            val pile = f.settings.piles.getValue(PilloryThrow.TOMATO)
            other.teleport(f.settings.exit.clone().add(pile.toVector().subtract(f.settings.exit.toVector()).multiply(.5)))
            f.take(PilloryThrow.MANURE)
            f.aimAtPile(PilloryThrow.TOMATO)
            val use = PlayerInteractEntityEvent(f.viewer, other, EquipmentSlot.HAND)
            f.game.spectators.onUse(use)
            use.isCancelled shouldBe true
            f.carry.held(f.viewer.uniqueId) shouldBe null
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.MANURE, any(), any(), any()) }
            f.step(1200)
            f.take(PilloryThrow.TOMATO)
            f.game.spectators.onAttack(PrePlayerAttackEntityEvent(f.viewer, other, true))
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.TOMATO, any(), any(), any()) }
        }
    }

    "both piles reach Santa from the plaza in either mode, once on contact and never through a wall or visitor" {
        failOnUnsupportedMockBukkitOperation {
            val actor = OriginPlazaProp("arc_frost:ded_moroz", -25.1, 67.53125, 8.74, 60f, 1.0625f, 1.0625f, false)
            val face = Location(f.world, actor.x, actor.y + actor.scale, actor.z)
            val santa = mockk<OriginSantaScene>(relaxUnitFun = true)
            every { santa.hitDistance(any(), any(), any()) } answers {
                OriginSantaPose.REST.hitDistance(actor, firstArg(), secondArg(), thirdArg())
            }
            val contacts = mutableListOf<() -> Unit>()
            val impacts = mutableListOf<Location>()
            every { f.visuals.throwAtPlayer(any(), any(), capture(impacts), capture(contacts)) } returns Unit
            f.santa = santa
            fun shoot(item: PilloryThrow) {
                f.step(1200)
                f.take(item)
                f.aim(face)
                f.click(if (item == PilloryThrow.TOMATO) Action.LEFT_CLICK_AIR else Action.RIGHT_CLICK_AIR)
                f.swing()
                f.carry.held(f.viewer.uniqueId) shouldBe null
            }
            for ((index, mode) in listOf(GameMode.SURVIVAL, GameMode.CREATIVE).withIndex()) {
                f.viewer.gameMode = mode
                for (item in PilloryThrow.entries) {
                    shoot(item)
                    contacts.size shouldBe 1
                    (impacts.last().distance(face) in 0.1..0.5) shouldBe true
                    verify(exactly = index) { santa.onHit(item, f.viewer) }
                    contacts.removeFirst().invoke()
                    verify(exactly = index + 1) { santa.onHit(item, f.viewer) }
                }
            }
            shoot(PilloryThrow.MANURE)
            f.santa = null
            contacts.removeFirst().invoke()
            verify(exactly = 4) { santa.onHit(any(), any()) }
            f.santa = santa
            val eye = f.viewer.eyeLocation
            val between = eye.clone().add(eye.direction.multiply(3.0))
            f.paper.server.addPlayer("Bystander").teleport(between.clone().subtract(.0, 1.0, .0))
            shoot(PilloryThrow.TOMATO)
            (impacts.last().distance(eye) in 2.5..3.0) shouldBe true
            contacts.removeFirst().invoke()
            f.step(1200)
            f.take(PilloryThrow.MANURE)
            f.aim(face)
            f.world.obstruction = RayTraceResult(eye.clone().add(eye.direction.multiply(1.5)).toVector())
            f.swing()
            verify(exactly = 1) { f.visuals.miss(PilloryThrow.MANURE, any(), any()) }
            contacts.size shouldBe 0
            verify(exactly = 4) { santa.onHit(any(), any()) }
        }
    }

    "air throws stop at the nearest visible player or wall and ignore spectators" {
        failOnUnsupportedMockBukkitOperation {
            val near = f.paper.server.addPlayer("Near")
            near.teleport(f.settings.exit.clone().add(5.0, .0, .0))
            f.target.teleport(f.settings.exit.clone().add(8.0, .0, .0))
            val aim = f.target.location.add(.0, 1.3, .0)
            f.take(PilloryThrow.TOMATO)
            f.aim(aim)
            val eye = f.viewer.eyeLocation
            f.click(Action.RIGHT_CLICK_AIR)
            verify(exactly = 1) {
                f.visuals.throwAtPlayer(PilloryThrow.TOMATO, any(), match { it.distance(eye) in 4.6..4.8 }, any())
            }
            f.step(1200)
            near.isInvisible = true
            f.take(PilloryThrow.MANURE)
            f.aim(aim)
            f.swing()
            verify(exactly = 1) {
                f.visuals.throwAtPlayer(PilloryThrow.MANURE, any(), match { it.distance(eye) in 7.6..7.8 }, any())
            }
            f.step(1200)
            f.take(PilloryThrow.TOMATO)
            f.aim(aim)
            val wall = eye.clone().add(eye.direction.multiply(2.0))
            f.world.obstruction = RayTraceResult(wall.toVector())
            f.swing()
            verify(exactly = 1) { f.visuals.miss(any(), any(), match { it.distanceSquared(wall) < .0001 }) }
            f.world.obstruction = null
            f.step(300)
            f.target.gameMode = GameMode.SPECTATOR
            f.take(PilloryThrow.TOMATO)
            f.aim(aim)
            f.swing()
            verify(exactly = 1) { f.visuals.miss(any(), any(), match { it.distance(eye) in 9.99..10.01 }) }
            verify(exactly = 2) { f.visuals.throwAtPlayer(any(), any(), any(), any()) }
        }
    }

    "two visitors can throw at each other in the same tick and keep ordinary clicks with empty hands" {
        failOnUnsupportedMockBukkitOperation {
            val other = object : PlayerMock(f.paper.server, "Other") {
                override fun getBodyYaw() = location.yaw
            }.also(f.paper.server::addPlayer)
            val at = f.settings.exit.clone().add(2.0, .0, .0)
            other.teleport(at.setDirection(f.settings.exit.toVector().subtract(at.toVector())))
            f.aim(other.eyeLocation)
            val attack = PrePlayerAttackEntityEvent(f.viewer, other, true)
            f.game.spectators.onAttack(attack)
            attack.isCancelled shouldBe false
            val use = PlayerInteractEntityEvent(f.viewer, other, EquipmentSlot.HAND)
            f.game.spectators.onUse(use)
            use.isCancelled shouldBe false
            f.step(300)
            f.take(PilloryThrow.TOMATO)
            f.aim(other.eyeLocation)
            f.carry.take(other, PilloryThrow.MANURE, f.now)
            f.swing()
            f.game.spectators.onSwing(PlayerArmSwingEvent(other, EquipmentSlot.HAND))
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.TOMATO, any(), any(), any()) }
            verify(exactly = 1) { f.visuals.throwAtPlayer(PilloryThrow.MANURE, any(), any(), any()) }
            verify(exactly = 0) { f.visuals.miss(any(), any(), any()) }
            f.carry.holders.isEmpty() shouldBe true
        }
    }

    "Creative and survival both take a single prop and throw the selected item without modifying inventory" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Флуд") shouldContain "5:00"
            f.viewer.inventory.setItemInMainHand(ItemStack(Material.DIAMOND, 3))
            val inventory = f.viewer.inventory.contents.toList()
            val id = f.viewer.uniqueId
            for ((index, mode) in listOf(GameMode.CREATIVE, GameMode.SURVIVAL).withIndex()) {
                f.viewer.gameMode = mode
                f.viewer.isSneaking = index == 0
                val item = PilloryThrow.entries[index]
                f.aimAtTarget()
                f.swing()
                verify(exactly = index) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
                f.aimAtPile(item)
                val ground = f.settings.piles.getValue(item).block.getRelative(BlockFace.DOWN)
                val click = PlayerInteractEvent(f.viewer, Action.LEFT_CLICK_BLOCK, null, ground, BlockFace.UP, EquipmentSlot.HAND)
                f.game.spectators.onBlock(click)
                click.useInteractedBlock() shouldBe org.bukkit.event.Event.Result.DENY
                f.swing()
                f.carry.held(id) shouldBe item
                f.aimAtTarget()
                f.swing()
                f.swing()
                f.carry.held(id) shouldBe null
                verify(exactly = 1) { f.visuals.throwAt(PilloryKind.STOCKS, item, any(), any(), f.viewer) }
                f.viewer.inventory.contents.toList() shouldBe inventory
                f.step(1500)
            }
        }
    }

    "Q discards the prop, protects the selected stack and never counts as a pickup or throw" {
        failOnUnsupportedMockBukkitOperation {
            f.assign("stocks", "Обман") shouldContain "5:00"
            f.viewer.inventory.setItemInMainHand(ItemStack(Material.DIAMOND, 16))
            val id = f.viewer.uniqueId
            f.aimAtPile(PilloryThrow.TOMATO)
            val drop = mockk<PlayerDropItemEvent>(relaxed = true) { every { player } returns f.viewer }
            f.game.spectators.onDrop(drop)
            f.swing()
            f.carry.held(id) shouldBe null
            f.step(200)
            f.swing()
            f.carry.held(id) shouldBe PilloryThrow.TOMATO
            f.aimAtTarget()
            f.game.spectators.onDrop(drop)
            f.swing()
            verify(exactly = 1) { drop.isCancelled = true }
            verify(exactly = 0) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
            f.carry.held(id) shouldBe null
            f.viewer.inventory.itemInMainHand.amount shouldBe 16
        }
    }

    "without a configured relic, solid blocks, distance and the last prisoner leaving prevent carrying props off site" {
        failOnUnsupportedMockBukkitOperation {
            f.restart(withoutRelic = true)
            f.settings.relic shouldBe null
            f.scheduler.timerCount() shouldBe 0
            f.assign("stocks", "Кража") shouldContain "5:00"
            val id = f.viewer.uniqueId
            f.aimAtPile(PilloryThrow.TOMATO)
            val ground = f.settings.piles.getValue(PilloryThrow.TOMATO).block.getRelative(BlockFace.DOWN)
            f.world.obstruction = RayTraceResult(f.viewer.eyeLocation.toVector())
            f.game.spectators.onBlock(PlayerInteractEvent(f.viewer, Action.RIGHT_CLICK_BLOCK, null,
                ground, BlockFace.UP, EquipmentSlot.HAND))
            f.swing()
            f.carry.held(id) shouldBe null
            f.step(150)
            f.swing()
            f.carry.held(id) shouldBe null
            f.world.obstruction = null
            f.swing()
            f.carry.held(id) shouldBe PilloryThrow.TOMATO
            f.aimAtTarget()
            f.world.obstruction = RayTraceResult(f.viewer.eyeLocation.toVector())
            f.swing()
            verify(exactly = 0) { f.visuals.throwAt(any(), any(), any(), any(), any()) }
            f.world.obstruction = null
            f.carry.held(id) shouldBe null
            f.step(300)
            f.take(PilloryThrow.TOMATO)
            f.viewer.teleport(f.settings.exit.clone().add(18.0, .0, .0))
            f.step(1000)
            f.carry.held(id) shouldBe null
            f.aimAtPile(PilloryThrow.MANURE)
            f.swing()
            f.carry.held(id) shouldBe PilloryThrow.MANURE
            f.release()
            f.carry.held(id) shouldBe null
            f.scheduler.timerCount() shouldBe 0
            verify(exactly = 1) { f.visuals.clearSupplies() }
            verify(exactly = 1) { f.visuals.clearFlights() }
        }
    }
})

private class PilloryFixture : AutoCloseable {
    val paper = MockBukkitTestRuntime.open()
    val world = OddJobWorld().also {
        it.name = "rc_origin_spawn"
        paper.server.addWorld(it)
    }
    val hurts = mutableListOf<Float>()
    val bars = mutableListOf<Component>()
    val target = object : PlayerMock(paper.server, "Offender") {
        override fun playHurtAnimation(yaw: Float) { hurts += yaw }
        override fun sendActionBar(message: Component) { bars += message; super.sendActionBar(message) }
        override fun getBodyYaw() = location.yaw
        override fun getHeight() = if (isSneaking) 1.5 else 1.8
        override fun getMainHand() = MainHand.RIGHT
    }.also(paper.server::addPlayer)
    var canManage = false
    var dialog: PaperDialogScreen? = null
    val viewer = object : PlayerMock(paper.server, "Viewer") {
        override fun getYaw() = location.yaw
        override fun playHurtAnimation(yaw: Float) { hurts += yaw }
        override fun hasPermission(name: String) = if (name == "arc.origin.pillory.admin") canManage else super.hasPermission(name)
        override fun getBodyYaw() = location.yaw
        override fun getPitch() = location.pitch
        override fun getHeight() = if (isSneaking) 1.5 else 1.8
        override fun getMainHand() = MainHand.RIGHT
    }.also(paper.server::addPlayer)
    private fun loadSettings(withoutRelic: Boolean = false, standing: Boolean = false) = Files.createTempFile("pillory", ".yml").let { path ->
        try {
            val yaml = checkNotNull(javaClass.getResource("/modules/origin-pillory.yml")).readText()
                .replace("stocks-skeleton: false", "stocks-skeleton: $standing")
                .replace("winter-accessories: false", "winter-accessories: $standing")
            Files.writeString(path, if (withoutRelic) yaml.lineSequence()
                .filterNot { it.startsWith("relic:") || it.startsWith("relic-name:") }.joinToString("\n") else yaml)
            PillorySettings(Config(path.parent, path.fileName.toString()), world)
        } finally { Files.deleteIfExists(path) }
    }
    var settings = loadSettings()
        private set
    val scheduler = TestTaskScheduler()
    var now = 1_800_000_000_000L
    val notices = mutableListOf<String>()
    val texts = mutableListOf<PacketTextDisplay>()
    val announcements = mutableListOf<UUID>()
    val visuals = mockk<OriginPilloryVisuals>(relaxed = true)
    val renderer = mockk<PaperPacketDisplays>(relaxed = true)
    val carry = PilloryCarry(renderer)

    init {
        for (at in settings.feet.values + settings.piles.values + settings.exit + listOfNotNull(settings.relic)) {
            world.getChunkAt(at.blockX shr 4, at.blockZ shr 4)
            at.block.getRelative(BlockFace.DOWN).type = Material.GRANITE
        }
        every { renderer.spawnText(any(), any()) } answers {
            notices += plain(secondArg())
            mockk<PacketTextDisplay>(relaxed = true).also(texts::add)
        }
        every { renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true) }
    }
    var santa: OriginSantaScene? = null
    var game = createGame()
    fun createGame() = OriginPillory(world, settings, renderer, { announcements.add(it.uniqueId) },
        LifecycleTaskScope(scheduler), { now }, visuals, carry, santa = { santa }, busy = { false },
        // MockBukkit 4.116 rejects same-world teleports with passengers, unlike Paper 1.21.11.
        moveChair = { seat, at -> (seat as ArmorStandMock).setLocation(at); true },
        openMenu = { _, screen -> dialog = screen }).also { it.open() }

    fun manage(hand: EquipmentSlot = EquipmentSlot.HAND): PlayerInteractEntityEvent {
        viewer.teleport(target.location.clone().add(2.0, .0, .0))
        return PlayerInteractEntityEvent(viewer, target, hand).also(game::onInteractEntity)
    }
    fun choose(kind: String, screen: PaperDialogScreen = checkNotNull(dialog)) {
        val context = mockk<PaperDialogClickContext> { every { player } returns viewer }
        screen.buttons.single { it.id.value == "pillory_$kind" }.onClick.handle(context)
    }

    fun step(millis: Long) { now += millis; scheduler.tick() }
    fun hit(stains: List<PilloryThrow>, millis: Long = 50, source: Player = viewer, item: PilloryThrow = stains.last()) {
        val kind = checkNotNull(game.seated(target)).kind
        every { visuals.tick(any()) } answers {
            firstArg<(PilloryKind, PilloryHit) -> Unit>()(kind, PilloryHit(source, item, stains.toList(), -90f))
        }
        step(millis)
        every { visuals.tick(any()) } returns Unit
    }
    fun quit() {
        game.onQuit(mockk<PlayerQuitEvent> { every { player } returns target })
        target.disconnect() shouldBe true
    }
    fun join() {
        target.reconnect() shouldBe true
        game.onJoin(mockk<PlayerJoinEvent> { every { player } returns target })
        scheduler.tick(2)
    }
    fun restart(withoutRelic: Boolean = false, standing: Boolean = false) {
        game.close()
        if (withoutRelic || standing) settings = loadSettings(withoutRelic, standing)
        game = createGame()
    }
    fun plain(text: Component) = PlainTextComponentSerializer.plainText().serialize(text)
    fun assignTo(player: Player, mode: String, vararg args: String) =
        game.execute("Mod", "ru", arrayOf(mode, player.name, *args), player.uniqueId).message()
    fun assign(mode: String, vararg args: String) = assignTo(target, mode, *args)
    fun list() = game.execute("Mod", "ru", arrayOf("list"), null).message()
    fun release(player: Player = target) = game.execute("Mod", "ru", arrayOf("release", player.name), null).message()
    fun aim(at: Location) {
        val start = settings.exit.clone()
        start.setDirection(at.toVector().subtract(start.toVector().add(org.bukkit.util.Vector(.0, viewer.eyeHeight, .0))))
        viewer.teleport(start)
    }
    fun aimAtPile(item: PilloryThrow) = aim(settings.piles.getValue(item).clone().add(.0, .40, .0))
    fun click(action: Action, hand: EquipmentSlot = EquipmentSlot.HAND): PlayerInteractEvent {
        val block = if (action == Action.LEFT_CLICK_BLOCK || action == Action.RIGHT_CLICK_BLOCK)
            settings.piles.getValue(PilloryThrow.TOMATO).block.getRelative(BlockFace.DOWN) else null
        return PlayerInteractEvent(viewer, action, null, block, BlockFace.UP, hand).also(game.spectators::onBlock)
    }
    fun take(item: PilloryThrow) {
        aimAtPile(item)
        swing()
        carry.held(viewer.uniqueId) shouldBe item
    }
    fun aimAtTarget() = aim(settings.feet.getValue(PilloryKind.STOCKS).clone().add(.0, 1.31, .0))
    fun swing() = game.spectators.onSwing(PlayerArmSwingEvent(viewer, EquipmentSlot.HAND))
    fun replySwing(hand: EquipmentSlot = EquipmentSlot.HAND) =
        game.spectators.onSwing(PlayerArmSwingEvent(target, hand))
    fun swap() = PlayerSwapHandItemsEvent(target, target.inventory.itemInOffHand, target.inventory.itemInMainHand)
        .also(game.spectators::onSwap)

    override fun close() {
        game.close()
        paper.close()
    }
}
