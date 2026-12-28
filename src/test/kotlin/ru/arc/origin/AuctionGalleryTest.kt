package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.configuration.MemoryConfiguration
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.origin.api.ArcOriginAuctions
import ru.arc.origin.menu.OriginMenus
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.npc.PacketPlayerNpc
import ru.arc.paper.npc.PaperPacketNpcs
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture

class AuctionGalleryTest : FreeSpec({
    "four pedestal silhouettes keep the nameplate in front and the stock inside a turning stand" {
        AuctionStand.entries.map { it.layers }.distinct().size shouldBe 4
        AuctionStand.entries.forEach { stand ->
            val top = stand.layers.last()
            top.bottom + top.height shouldBe (AuctionStand.TOP plusOrMinus .00001f)
            (stand.card.translation.z > top.width * .70711f) shouldBe true
        }
        AuctionLotView.classify(null, true).stand shouldBe AuctionStand.BLOCK
        AuctionLotView.classify(EquipmentSlot.HAND, false).stand shouldBe AuctionStand.ITEM
        AuctionLotView.classify(EquipmentSlot.BODY, false).stand shouldBe AuctionStand.ITEM
        AuctionLotView.classify(EquipmentSlot.HEAD, true).stand shouldBe AuctionStand.GEAR
        for (entry in OriginWorkshopRewardPool.entries) {
            val shape = AuctionLotView(AuctionStand.FURNITURE, furniture = entry.bounds)
            shape.stand shouldBe AuctionStand.FURNITURE
            val bounds = entry.bounds
            val centerBottom = Vector3f(
                ((bounds.min.x + bounds.max.x) * .5).toFloat(),
                bounds.min.y.toFloat(),
                ((bounds.min.z + bounds.max.z) * .5).toFloat(),
            )
            for (angle in listOf(0f, .8f, 3.14f, 6.28f)) {
                val pose = shape.pose(angle, inspecting = false)
                val center = Vector3f(centerBottom).mul(pose.scale).rotate(pose.leftRotation).add(pose.translation)
                center.x shouldBe (0f plusOrMinus .00001f)
                center.y shouldBe (AuctionStand.TOP plusOrMinus .00001f)
                center.z shouldBe (0f plusOrMinus .00001f)
                (kotlin.math.hypot(bounds.width, bounds.depth) * pose.scale.x <= 1.48001) shouldBe true
            }
            val full = shape.pose(0f, inspecting = true)
            full.scale shouldBe Vector3f(1f)
            centerBottom.add(full.translation).y shouldBe (0f plusOrMinus .00001f)
        }
    }

    "an IA billiards table outside the workshop pool uses its own furniture entry and a full-size model" {
        val id = "casino_decoration_v1_table_billiards"
        OriginWorkshopRewardPool.entries.none { it.itemId == "elitecreatures:$id" } shouldBe true
        val file = MemoryConfiguration().apply {
            set("items.$id.behaviours.furniture.entity", "item_display")
            set("items.ticket.resource.material", "PAPER")
        }
        AuctionLotView.isFurniture(file, id) shouldBe true
        AuctionLotView.isFurniture(file, "ticket") shouldBe false
        AuctionLotView.isFurniture(file, "ticket.other") shouldBe false
        val model = AuctionLotView(AuctionStand.FURNITURE)
        val preview = model.pose(0f, inspecting = true)
        model.pose(1.7f, inspecting = true).leftRotation shouldBe preview.leftRotation
        preview.scale shouldBe Vector3f(1f)
        preview.translation.y - .5f shouldBe (0f plusOrMinus .00001f)
    }

    "winter moves only the named stands, leaves the entrance clear and respects later admin edits" {
        val dir = Files.createTempDirectory("auction-winter")
        try {
            val file = Files.createDirectories(dir.resolve("modules")).resolve("origin-spawn.yml")
            val config = """
                plaza-decor:
                  new-year:
                    enabled: true
                auction-showcase:
                  winter-pedestals:
                    - {id: left, x: -42.5, y: 71, z: -1.75, yaw: 90}
                    - {id: right, x: -42.5, y: 71, z: 2.75, yaw: 90}
            """.trimIndent()
            Files.writeString(file, config)
            val winter = OriginSpawnConfig.load(dir).winterPedestals
            val left = AuctionPedestalSpec("left", -41.5, 71.0, -2.5, 91f)
            val right = AuctionPedestalSpec("right", -41.5, 71.0, 3.5, 94f)
            val third = AuctionPedestalSpec("indoor", -58.5, 72.08, 4.5, 180f)
            val authored = listOf(right, left, third)
            val visible = AuctionPedestalRules.withWinterLayout(authored, winter)
            visible shouldBe listOf(right.copy(x = -42.5, z = 2.75, yaw = 90f), left.copy(x = -42.5, z = -1.75, yaw = 90f), third)
            (visible[0].z - visible[1].z - AuctionPedestalRules.INTERACTION_WIDTH >= 1.65) shouldBe true
            AuctionPedestalRules.withWinterLayout(listOf(third), winter) shouldBe listOf(third)
            val edited = authored + left.copy(id = "new", x = -44.5)
            AuctionPedestalRules.withWinterLayout(edited, winter) shouldBe edited
            ConfigManager.clear()
            Files.writeString(file, config.replace("enabled: true", "enabled: false"))
            AuctionPedestalRules.withWinterLayout(authored, OriginSpawnConfig.load(dir).winterPedestals) shouldBe authored
        } finally {
            ConfigManager.clear()
            dir.toFile().deleteRecursively()
        }
    }

    "the card keeps lot count and exact formatted price, escapes markup and bounds user lines" {
        val dir = Files.createTempDirectory("auction-card")
        try {
            val config = OriginSpawnConfig.load(dir)
            val card = config.priceCard("<red>Камень\n", 64, "<gold>Иван", "25 000,50")
            val plain = PlainTextComponentSerializer.plainText()
            plain.serialize(card) shouldBe "ПКМ  <red>Камень ×64\n25 000,50💰 · <gold>Иван"
            val long = plain.serialize(config.priceCard("Очень длинное название товара", 1, "Seller", "90"))
            long.lines().size shouldBe 2
            val json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(card)
            json.split("arc.ui.control.rmb").size shouldBe 2
            json.contains('\uE53C') shouldBe true
            json.contains("осмотр", ignoreCase = true) shouldBe false
            long.lines().first().endsWith("…") shouldBe true
        } finally {
            ConfigManager.clear()
            dir.toFile().deleteRecursively()
        }
    }

    "only gear and furniture have private previews and a normal lot opens its own confirmation directly" {
        MockBukkitTestRuntime.open().use {
            val scheduler = TestTaskScheduler()
            Tasks.withScheduler(scheduler) {
                val interaction = mockk<Interaction>(relaxed = true) {
                    every { uniqueId } returns UUID.randomUUID()
                    every { isValid } returns true
                }
                val world = mockk<World>(relaxed = true) {
                    every { name } returns "showcase"
                    every { getChunkAtAsync(any<Int>(), any<Int>(), false) } returns
                        CompletableFuture.completedFuture(mockk<Chunk>())
                    every { isChunkLoaded(any<Int>(), any<Int>()) } returns false
                    every { spawn(any<Location>(), Interaction::class.java) } returns interaction
                }
                val worn = slot<ItemStack>()
                val actor = mockk<PacketPlayerNpc>(relaxed = true) {
                    every { setEquipment(EquipmentSlot.CHEST, capture(worn)) } returns Unit
                }
                val npcs = mockk<PaperPacketNpcs>(relaxed = true) {
                    every { spawnPlayer(any(), any()) } returns actor
                }
                val base = mockk<PacketBlockDisplay>(relaxed = true) {
                    every { location } answers { Location(world, .5, 65.0, .5) }
                }
                val stock = mockk<PacketItemDisplay>(relaxed = true)
                val enlarged = mockk<PacketItemDisplay>(relaxed = true)
                val seesStock = slot<(Player) -> Boolean>()
                val detail = slot<PaperVisualAudience>()
                val itemGroup = mockk<PacketDisplayAudienceGroup>(relaxed = true)
                val standGroup = mockk<PacketDisplayAudienceGroup>(relaxed = true)
                val displays = mockk<PaperPacketDisplays>(relaxed = true) {
                    every { spawnBlock(any(), any()) } returns base
                    every { spawnItem(any(), any()) } returnsMany listOf(stock, enlarged)
                    every { createDetailGroup(capture(detail), any(), any(), null, capture(seesStock)) } returns itemGroup
                    every { createAudienceGroup(any()) } returns standGroup
                }
                val store = mockk<AuctionPedestalStore> {
                    every { load() } returns CompletableFuture.completedFuture(null)
                    every { closeAsync() } returns CompletableFuture.completedFuture(Unit)
                }
                val config = mockk<OriginSpawnConfig>(relaxed = true) {
                    every { enabled } returns true
                    every { showcaseEnabled } returns true
                    every { worldName } returns "showcase"
                    every { pedestals } returns listOf(AuctionPedestalSpec("test", .5, 65.0, .5, 0f))
                    every { cycleTicks } returns 20L
                    every { pageTicks } returns 100L
                    every { rotationTicks } returns 2L
                    every { clickDebounceMillis } returns 0L
                    every { message(any(), any()) } answers { Component.text(firstArg<String>()) }
                    every { adminDialogText(any(), any()) } answers { Component.text(firstArg<String>()) }
                    every { listingText(any(), any(), any(), any()) } returns Component.text("Камень")
                }
                val auctions = mockk<ArcOriginAuctions>(relaxed = true)
                val gear = ItemStack(Material.DIAMOND_CHESTPLATE)
                val other = ItemStack(Material.STONE, 32)
                val nextLot = ArcOriginAuctions.Listing(18, other, "Камень", "Bob", "200")
                var lots = listOf(ArcOriginAuctions.Listing(17, gear, "Броня", "Alice", "300"), nextLot)
                every { auctions.showcaseListings() } answers { lots }
                var sneaking = true
                var distance = 3.5
                val viewer = mockk<Player>(relaxed = true) {
                    every { uniqueId } returns UUID.randomUUID()
                    every { isOnline } returns true
                    every { isDead } returns false
                    every { isSneaking } answers { sneaking }
                    every { gameMode } returns GameMode.CREATIVE
                    every { location } answers { Location(world, .5, 65.0, distance) }
                    every { this@mockk.world } returns world
                    every { locale() } returns Locale.ROOT
                    every { playerProfile.properties } returns emptySet()
                }
                val bystander = mockk<Player> { every { uniqueId } returns UUID.randomUUID() }
                mockkStatic(Bukkit::class)
                mockkObject(OriginServices, OriginMenus, AuctionLotView.Companion)
                try {
                    every { OriginMenus.beginDialogFlow(any()) } returns Unit
                    every { OriginMenus.openDialog(any(), any(), any(), any()) } returns Unit
                    every { Bukkit.getWorld("showcase") } returns world
                    every { OriginServices.auctions } returns auctions
                    every { OriginServices.caseFiles } returns null
                    every { AuctionLotView.resolve(any()) } answers {
                        if (firstArg<ItemStack>().type == Material.DIAMOND_CHESTPLATE)
                            AuctionLotView(AuctionStand.GEAR, slot = EquipmentSlot.CHEST)
                        else if (firstArg<ItemStack>().type == Material.BARREL) AuctionLotView(AuctionStand.FURNITURE)
                        else AuctionLotView(AuctionStand.BLOCK)
                    }
                    val manager = AuctionShowcaseManager(displays, store, { true }, { npcs })
                    fun click() {
                        val event = PlayerInteractEntityEvent(viewer, interaction, EquipmentSlot.HAND)
                        manager.handle(event) shouldBe true
                        event.isCancelled shouldBe true
                    }
                    try {
                        manager.apply(config)
                        scheduler.tick(2)
                        verify { stock.audienceGroup = itemGroup; base.audienceGroup = standGroup }
                        detail.captured.atOffset(12.0, .0, .0) shouldBe VisualDetail.FULL
                        detail.captured.atOffset(24.0, .0, .0) shouldBe VisualDetail.REDUCED
                        detail.captured.atOffset(96.0, .0, .0) shouldBe VisualDetail.STATIC
                        detail.captured.atOffset(96.01, .0, .0) shouldBe VisualDetail.HIDDEN
                        scheduler.tick(99)
                        click()
                        scheduler.tick(2) // cross the page boundary immediately after starting the fitting
                        verify { actor.isVisibleByDefault = false; actor.showTo(viewer) }
                        // MockK hashes equality arguments while recording. ItemStackMock.hashCode calls Bukkit.getItemFactory.
                        (worn.captured === gear) shouldBe false
                        worn.captured.type shouldBe gear.type
                        worn.captured.amount shouldBe 1
                        seesStock.captured(viewer) shouldBe false
                        seesStock.captured(bystander) shouldBe true
                        verify(exactly = 0) { auctions.openShowcaseListing(any(), any(), any()) }
                        sneaking = false
                        click()
                        verify(exactly = 1) { actor.remove(); auctions.openShowcaseListing(viewer, 17, any()) }
                        seesStock.captured(viewer) shouldBe true

                        sneaking = true
                        every { viewer.gameMode } returns GameMode.SURVIVAL
                        click()
                        lots = listOf(nextLot)
                        scheduler.tick(20)
                        verify(exactly = 2) { actor.remove() }
                        verify { viewer.sendActionBar(Component.text("stale")) }
                        seesStock.captured(viewer) shouldBe true
                        click()
                        verify(exactly = 1) { auctions.openShowcaseListing(viewer, 18, any()) }
                        verify(exactly = 0) { enlarged.showTo(any<Player>()) }
                        seesStock.captured(viewer) shouldBe true
                        lots = listOf(ArcOriginAuctions.Listing(19, ItemStack(Material.BARREL), "Шкаф", "Alice", "300"))
                        scheduler.tick(20)
                        click()
                        verify { enlarged.isVisibleByDefault = false; enlarged.showTo(viewer) }
                        distance = 12.0
                        scheduler.tick(2)
                        verify(exactly = 1) { enlarged.remove() }
                        seesStock.captured(viewer) shouldBe true
                        distance = 2.0
                        click()
                        manager.forget(viewer)
                        verify(exactly = 2) { enlarged.remove() }
                        click()
                        click()
                        verify(exactly = 3) { enlarged.remove() }
                        click()
                        scheduler.tick(240)
                        verify(exactly = 4) { enlarged.remove() }
                        every { viewer.hasPermission(AuctionShowcaseManager.ADMIN_PERMISSION) } returns true
                        click()
                        sneaking = false
                        click()
                        verify(exactly = 5) { enlarged.remove() }
                        verify(exactly = 1) { OriginMenus.openDialog(viewer, match { it.id == "auction.pedestal" }, any(), any()) }
                        verify(exactly = 2) { auctions.openShowcaseListing(any(), any(), any()) }
                        other.amount shouldBe 32
                        gear.amount shouldBe 1
                        sneaking = true
                        click()
                    } finally {
                        manager.shutdown()
                    }
                    verify(exactly = 1) { itemGroup.close(); standGroup.close() }
                    verify(exactly = 0) { enlarged.audienceGroup = any() }
                    verify(exactly = 6) { enlarged.remove() }
                    scheduler.pendingCount() shouldBe 0
                    scheduler.timerCount() shouldBe 0
                } finally {
                    unmockkObject(OriginServices, OriginMenus, AuctionLotView.Companion)
                    unmockkStatic(Bukkit::class)
                }
            }
        }
    }
})
