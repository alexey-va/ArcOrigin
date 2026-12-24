package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Interaction
import org.bukkit.event.HandlerList
import org.bukkit.plugin.PluginManager
import ru.arc.config.ConfigManager
import ru.arc.origin.menu.applyEscapeBehavior
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path

class OriginSlimefunTerminalTest : FreeSpec({
    val islandsOpen = "enabled: true\norigin-portals:\n  anchors:\n    slimefun:\n      enabled: true\n"

    "only an enabled Origin and an open Islands portal require the terminal world" {
        withTerminalModule { profile, plugin ->
            for (disabled in listOf(
                islandsOpen.replaceFirst("enabled: true", "enabled: false"),
                islandsOpen.replace("origin-portals:", "origin-portals:\n  enabled: false"),
                "enabled: true\n",
            )) {
                Files.writeString(profile, disabled)
                ConfigManager.reloadAll()
                OriginSlimefunTerminalModule.init()
            }
            verify(exactly = 0) { Bukkit.getWorld("rc_origin_spawn") }

            Files.writeString(profile, islandsOpen)
            ConfigManager.reloadAll()
            shouldThrow<IllegalArgumentException> { OriginSlimefunTerminalModule.reload() }
                .message shouldBe "Terminal world 'rc_origin_spawn' is unavailable"
            verify(exactly = 0) { plugin.propDisplays() }
        }
    }

    "closing Islands on reload retires the active terminal and its listeners once" {
        withTerminalModule { profile, plugin ->
            Files.writeString(profile, islandsOpen)
            val world = mockk<World>(relaxed = true)
            val hitbox = mockk<Interaction>(relaxed = true)
            val plugins = mockk<PluginManager>(relaxed = true)
            every { Bukkit.getPluginManager() } returns plugins
            every { Bukkit.getWorld("rc_origin_spawn") } returns world
            every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
            every { world.spawn(any<Location>(), Interaction::class.java) } returns hitbox
            OriginSlimefunTerminalModule.init()
            verify(exactly = 1) { plugins.registerEvents(OriginSlimefunTerminalModule, plugin) }
            verify(exactly = 1) { hitbox.isPersistent = false }

            Files.writeString(profile, islandsOpen.replace("      enabled: true", "      enabled: false"))
            ConfigManager.reloadAll()
            OriginSlimefunTerminalModule.reload()
            OriginSlimefunTerminalModule.reload()
            verify(exactly = 1) { hitbox.remove() }
            verify(exactly = 1) { HandlerList.unregisterAll(OriginSlimefunTerminalModule) }
            verify(exactly = 1) { Bukkit.getWorld("rc_origin_spawn") }
        }
    }

    "reload replaces terminal coordinates and copy while retaining the old snapshot" {
        withTerminalConfig { path ->
            val file = path.resolve("modules/origin-slimefun-terminal.yml")
            val before = SlimefunTerminalSettings.load(path)
            PlainTextComponentSerializer.plainText().serialize(before.line("screen")) shouldBe "ОСТРОВА\nПКМ"
            Files.writeString(file, Files.readString(file).replace("x: -17.25", "x: -16.25")
                .replace("Перейти на острова", "Открыть острова"))
            ConfigManager.reloadAll()
            val after = SlimefunTerminalSettings.load(path)
            before.x shouldBe -17.25
            after.x shouldBe -16.25
            PlainTextComponentSerializer.plainText().serialize(after.line("enter")) shouldBe "Открыть острова"
        }
    }

    "menu enters only through its primary action and has a native close footer" {
        withTerminalConfig { path ->
            var calls = 0
            val screen = slimefunTerminalDialog(SlimefunTerminalSettings.load(path)) { calls++ }
            SlimefunTerminalPreviewExport.exportDialog(screen)
            screen.buttons.single().id.value shouldBe "enter_islands"
            screen.buttons.single().closeDialogBeforeAction shouldBe true
            screen.buttons.single().onClick.handle(mockk())
            calls shouldBe 1
            val close = requireNotNull(screen.exitButton)
            val label = Component.translatable("mco.notification.dismiss", "Закрыть", NamedTextColor.WHITE)
            close.label shouldBe label
            close.id.value shouldBe "close"
            close.closeDialogBeforeAction shouldBe true
            close.onClick.handle(mockk())
            calls shouldBe 1
            applyEscapeBehavior(screen, goesBack = false).exitButton shouldBe close
            val child = screen.copy(exitButton = null)
            applyEscapeBehavior(child, goesBack = true).exitButton shouldBe null
            val footer = requireNotNull(applyEscapeBehavior(child, goesBack = false).exitButton)
            footer.id.value shouldBe "close_menu"
            footer.label shouldBe label
            footer.closeDialogBeforeAction shouldBe true
            screen.canCloseWithEscape shouldBe true
            screen.body.single().width shouldBe 310
        }
    }

    "the configured console rests on its platform and leaves the portal centerline clear" {
        withTerminalConfig { path ->
            val settings = SlimefunTerminalSettings.load(path)
            val world = mockk<World>(relaxed = true)
            val parts = slimefunTerminalParts()
            parts.minOf { it.y - it.height / 2 } shouldBe (0.0 plusOrMinus 1e-9)
            val corners = parts.flatMap { part ->
                listOf(-1, 1).flatMap { a -> listOf(-1, 1).map { b ->
                    settings.location(world, part.x + a * part.width / 2, part.y, part.z + b * part.depth / 2)
                } }
            }
            corners.minOf { it.z } shouldBe (-50.65 plusOrMinus 1e-9)
            corners.maxOf { it.z } shouldBe (-49.55 plusOrMinus 1e-9)
            (corners.minOf { it.z } - -52.5 > 1.8) shouldBe true
        }
    }

    "closing a console retires its one nonpersistent native input and every borrowed display once" {
        withTerminalConfig { path ->
            val settings = SlimefunTerminalSettings.load(path)
            val world = mockk<World>(relaxed = true)
            val owner = mockk<PaperPacketDisplays>()
            val hitbox = mockk<Interaction>(relaxed = true)
            val text = mockk<PacketTextDisplay>(relaxed = true)
            val blocks = mutableListOf<PacketBlockDisplay>()
            every { owner.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
            every { owner.spawnText(any(), any()) } returns text
            every { world.spawn(any<Location>(), Interaction::class.java) } returns hitbox
            val runtime = SlimefunTerminalRuntime(settings, world, owner)
            runtime.start()
            verify(exactly = 1) { hitbox.isPersistent = false }
            runtime.close()
            runtime.close()
            verify(exactly = 1) { hitbox.remove() }
            verify(exactly = 1) { text.remove() }
            blocks.size shouldBe 9
            blocks.forEach { block -> verify(exactly = 1) { block.remove() } }
            verify(exactly = 0) { owner.close() }
        }
    }
})

private fun withTerminalModule(action: (Path, ArcOriginPlugin) -> Unit) = withTerminalConfig { path ->
    val plugin = mockk<ArcOriginPlugin>(relaxed = true)
    mockkObject(ArcOriginPlugin.Companion) {
        mockkStatic(Bukkit::class, HandlerList::class) {
            every { ArcOriginPlugin.instance } returns plugin
            every { plugin.legacyDataPath } returns path
            try {
                action(path.resolve("modules/origin-spawn.yml"), plugin)
            } finally {
                OriginSlimefunTerminalModule.shutdown()
            }
        }
    }
}

private fun withTerminalConfig(action: (Path) -> Unit) {
    val paper = MockBukkitTestRuntime.open()
    val path = Files.createTempDirectory("slimefun-terminal-test")
    try {
        val file = path.resolve("modules/origin-slimefun-terminal.yml")
        Files.createDirectories(file.parent)
        val source = requireNotNull(OriginSlimefunTerminalTest::class.java.classLoader
            .getResourceAsStream("modules/origin-slimefun-terminal.yml")).bufferedReader().use { it.readText() }
        Files.writeString(file, source)
        action(path)
    } finally {
        ConfigManager.clear()
        paper.close()
        path.toFile().deleteRecursively()
    }
}
