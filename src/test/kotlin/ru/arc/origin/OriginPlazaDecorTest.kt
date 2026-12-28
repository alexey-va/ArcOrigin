package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.config.ConfigManager
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files

class OriginPlazaDecorTest : FreeSpec({
    afterTest { ConfigManager.clear() }

    "native festive models select their exact resource path on plain paper" {
        MockBukkitTestRuntime.open().use {
            for (name in listOf("path_lantern", "wreath", "candy_cane", "stocking_pair", "bells")) {
                val stack = winterModel("arc_frost:$name")
                stack.type shouldBe Material.PAPER
                stack.itemMeta.itemModel.toString() shouldBe "arc_frost:$name"
            }
        }
    }

    "the seasonal switch is independent of the closed portal and never enables a route" {
        val closed = plazaConfig()
        val anchor = closed.anchors.single { it.id == OriginPortalId.SURVIVAL }
        anchor.enabled shouldBe false
        anchor.contains(Location(mockk<World> { every { name } returns GUILD_WORLD }, anchor.x, anchor.y, anchor.z)) shouldBe false
        closed.plazaProps.map { it.item } shouldBe listOf("winter:lights", "works:screen")
        closed.plazaProps.first().scaleX shouldBe 4.25f
        closed.plazaProps.first().scale shouldBe 3f
        val sign = closed.plazaProps.last().signLocation(null)
        sign.x shouldBe 12.025
        sign.y shouldBe 72.3125
        sign.z shouldBe 0.5
        sign.yaw shouldBe 90f
        plazaConfig(winter = false).plazaProps.single().repair shouldBe true
        plazaConfig(repair = false).plazaProps.single().repair shouldBe false
        plazaConfig(open = true).plazaProps.single().repair shouldBe false
        plazaConfig(open = true, winter = false).plazaProps shouldBe emptyList()
        plazaConfig(world = "elsewhere").plazaProps.single().repair shouldBe false
        plazaConfig(portalX = 25.0).plazaProps.single().repair shouldBe false
    }

    "bad placements cannot disable live portals or leave floating text" {
        val config = plazaConfig(scale = -1.0)
        config.anchors.single { it.id == OriginPortalId.MINING }.enabled shouldBe true
        config.plazaProps shouldBe emptyList()
        val owner = mockk<PaperPacketDisplays>()
        val decor = OriginPlazaDecor()
        val world = mockk<World> { every { name } returns GUILD_WORLD }
        decor.show(world, plazaConfig().plazaProps, { owner }) { null }
        decor.size shouldBe 0
        verify(exactly = 0) { owner.spawnText(any(), any()) }
    }

    "a static Santa follows the ambient light while the lantern remains bright" {
        MockBukkitTestRuntime.open().use {
            val owner = mockk<PaperPacketDisplays>()
            val world = mockk<World> { every { name } returns GUILD_WORLD }
            val model = mockk<PacketItemDisplay>(relaxed = true)
            val lamp = mockk<PacketItemDisplay>(relaxed = true)
            val santa = OriginPlazaProp("arc_frost:ded_moroz", -25.1, 67.53125, 8.74, 60f, 1f, 1f, false)
            val lantern = santa.copy(item = "arc_frost:path_lantern", x = -17.5)
            every { owner.spawnItem(match { it.x == santa.x }, any()) } returns model
            every { owner.spawnItem(match { it.x == lantern.x }, any()) } returns lamp
            OriginPlazaDecor().show(world, listOf(santa, lantern), { owner }) { ItemStack(Material.PAPER) }
            verify {
                model.brightness = null
                lamp.brightness = Display.Brightness(14, 15)
            }
        }
    }

    "side firs keep their range and the gift mesh stays on its original interaction" {
        val owner = mockk<PaperPacketDisplays>()
        val world = mockk<World> { every { name } returns GUILD_WORLD }
        val tree = mockk<PacketItemDisplay>(relaxed = true)
        val parcel = mockk<PacketItemDisplay>(relaxed = true)
        val stack = mockk<ItemStack>()
        val fir = OriginPlazaProp("arc_frost:fir_tree", -4.05, 72.0, 9.55, -20f, 2.75f, 2.75f, false, 4f)
        val gift = fir.copy(item = "arc_frost:presents", x = -3.01, dailyGift = true)
        every { owner.spawnItem(match { it.x == fir.x && it.y == 69.875 && it.z == fir.z }, stack) } returns tree
        every { owner.spawnItem(match { it.x == gift.x && it.y == gift.y - 2.125 && it.z == gift.z }, stack) } returns parcel

        val decor = OriginPlazaDecor()
        decor.show(world, listOf(fir, gift), { owner }) { stack }
        decor.size shouldBe 2
        verify {
            tree.viewRange = 0.5625f
            tree.displayWidth = 5.5f
            tree.displayHeight = 8.25f
            tree.transformation = match {
                it.translation == Vector3f(0f, 2.125f, 0f) && it.scale == Vector3f(2.75f, 4f, 2.75f)
            }
            parcel.viewRange = 1f
            parcel.displayWidth = 6.1875f
            parcel.displayHeight = 4.45f
            parcel.transformation = match { it.translation == Vector3f(0f, 2.125f, 0f) }
        }
    }

    "the central fir remains visible at the entrance with 75 percent entity distance" {
        val owner = mockk<PaperPacketDisplays>()
        val world = mockk<World> { every { name } returns GUILD_WORLD }
        val tree = mockk<PacketItemDisplay>(relaxed = true)
        val stack = mockk<ItemStack>()
        val fir = plazaConfig(repair = false, prop = "arc_frost:fir_tree", range = ", view-range: 48").plazaProps.single()
        fir.viewRangeBlocks shouldBe 48f
        every { owner.spawnItem(any(), stack) } returns tree
        OriginPlazaDecor().show(world, listOf(fir), { owner }) { stack }
        verify { tree.viewRange = 0.75f }
        plazaConfig(repair = false, range = ", view-range: 0").plazaProps.single().viewRangeBlocks shouldBe null
    }

    "stretched garlands cover both ends and the sag without moving the cable joints" {
        val owner = mockk<PaperPacketDisplays>()
        val world = mockk<World> { every { name } returns GUILD_WORLD }
        val stack = mockk<ItemStack>()
        for (item in listOf("arc_frost:garland", "arc_frost:garland_long")) {
            val cable = mockk<PacketItemDisplay>(relaxed = true)
            val prop = OriginPlazaProp(item, 5.0, 76.0, -28.0, 47f, 2f, 4f, false)
            val lift = if (item.endsWith("_long")) 0.725f else 0.925f
            every { owner.spawnItem(match { it.y == prop.y - lift }, stack) } returns cable
            OriginPlazaDecor().show(world, listOf(prop), { owner }) { stack }
            verify {
                cable.viewRange = 1f
                cable.displayWidth = match { it > 8f }
                cable.displayHeight = match { it >= lift + 0.10f }
                cable.transformation = match {
                    it.translation == Vector3f(0f, lift, 0f) && it.scale == Vector3f(4f, 2f, 2f)
                }
            }
        }
    }

    "rebuild removes only owned models and puts a bright caption on the repair panel" {
        val owner = mockk<PaperPacketDisplays>()
        val decor = OriginPlazaDecor()
        val world = mockk<World> { every { name } returns GUILD_WORLD }
        val model = mockk<PacketItemDisplay>(relaxed = true)
        val text = mockk<PacketTextDisplay>(relaxed = true)
        val stack = mockk<ItemStack>()
        every { owner.spawnItem(any(), stack) } returns model
        every { owner.spawnText(any(), any()) } returns text
        decor.show(world, plazaConfig(winter = false).plazaProps, { owner }) { stack }
        decor.size shouldBe 2
        verify { model.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED }
        verify {
            model.transformation = match {
                val forward = it.leftRotation.transform(Vector3f(0f, 0f, -1f))
                forward.distance(Vector3f(-1f, 0f, 0f)) < 0.00001f && it.scale == Vector3f(3f)
            }
        }
        verify { text.brightness = Display.Brightness(15, 15) }
        verify { owner.spawnText(any(), match {
            PlainTextComponentSerializer.plainText().serialize(it) == "Новые биомы\nИдёт ремонт"
        }) }
        decor.show(world, plazaConfig(winter = false, open = true).plazaProps, { owner }) { stack }
        decor.size shouldBe 0
        decor.clear()
        verify(exactly = 1) { model.remove() }
        verify(exactly = 1) { text.remove() }
        verify(exactly = 0) { owner.close() }
    }
})

private fun plazaConfig(
    open: Boolean = false, winter: Boolean = true, repair: Boolean = true,
    world: String = GUILD_WORLD, portalX: Double = 13.56, scale: Double = 3.0,
    prop: String = "winter:lights", range: String = "",
): OriginPortalsConfig {
    val directory = Files.createTempDirectory("origin-plaza")
    try {
        val file = Files.createDirectories(directory.resolve("modules")).resolve("origin-spawn.yml")
        Files.writeString(file, """
            origin-portals:
              anchors:
                survival:
                  enabled: $open
                  world: $world
                  x: $portalX
                  y: 73.99
                  z: 0.498
                  entry: {width: 4, height: 7, depth: 0.65}
            plaza-decor:
              new-year:
                enabled: $winter
                props:
                  - {item: '$prop', x: 5, y: 75.5, z: 0.5, yaw: 90, scale: $scale, scale-x: 4.25$range}
              new-biomes-repair:
                enabled: $repair
                item: 'works:screen'
                x: 12.375
                y: 71.5
                z: 0.5
                yaw: -90
                scale: $scale
        """.trimIndent())
        return OriginPortalsConfig.load(directory, mergeDefaults = false)
    } finally {
        directory.toFile().deleteRecursively()
    }
}
