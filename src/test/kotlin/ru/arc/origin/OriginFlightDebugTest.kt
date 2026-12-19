package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.PluginCommand
import org.bukkit.command.PluginCommandYamlParser
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginDescriptionFile
import ru.arc.observability.RuntimeHealthContribution
import ru.arc.observability.RuntimeHealthState
import ru.arc.paper.testing.MockBukkitTestRuntime

class OriginFlightDebugTest : FreeSpec({
    val command = mockk<Command>()
    val label = "arcorigin"
    val alias = "arcorigin:arcorigin"
    val degraded = RuntimeHealthContribution(RuntimeHealthState.DEGRADED,
        dependencies = mapOf("originambientscenes" to true, "originpillory" to false))

    "local console sees blocked modules and flight counters until recovery" {
        val console = mockk<ConsoleCommandSender>(relaxUnitFun = true)
        var health = degraded
        val handler = OriginAdminCommand("test", { health }, { 2 }) { "ticker=true airborne=3" }
        handler.onTabComplete(console, command, label, arrayOf("")) shouldBe listOf("admin", "debug")
        handler.onTabComplete(console, command, label, arrayOf("De")) shouldBe listOf("debug")
        handler.onTabComplete(console, command, label, arrayOf("debug", "")) shouldBe emptyList()
        repeat(2) { handler.onCommand(console, command, label, arrayOf("DeBuG")) shouldBe true }
        verify(exactly = 2) { console.sendMessage("ArcOrigin build=test modules=DEGRADED modules_ready=1/2 " +
            "modules_blocked=originpillory active_cycles=2 ticker=true airborne=3") }
        health = RuntimeHealthContribution(dependencies = mapOf("originpillory" to true))
        handler.onCommand(console, command, alias, arrayOf("debug")) shouldBe true
        verify { console.sendMessage("ArcOrigin build=test modules=UP modules_ready=1/1 modules_blocked=none " +
            "active_cycles=2 ticker=true airborne=3") }
        handler.onCommand(console, command, label, arrayOf("admin")) shouldBe true
        verify { console.sendMessage("Origin · готово модулей 1 из 1") }
    }

    "admin summary only suggests available actions and never exposes diagnostics" {
        val admin = mockk<Player>(relaxUnitFun = true)
        every { admin.isOnline } returns true
        every { admin.hasPermission("arc.origin.admin") } returns true
        every { admin.hasPermission("arc.admin") } returns false
        var cycles: Int? = null
        val handler = OriginAdminCommand("test", { degraded }, { cycles }) { error("Unexpected snapshot") }
        handler.onTabComplete(admin, command, alias, arrayOf("")) shouldBe listOf("admin")
        handler.onCommand(admin, command, alias, arrayOf("ADMIN")) shouldBe true
        verify { admin.sendMessage("Origin · готово модулей 1 из 2") }
        verify(exactly = 0) { admin.sendMessage("/arc npccycle list — список сцен") }
        every { admin.hasPermission("arc.admin") } returns true
        handler.onCommand(admin, command, label, arrayOf("admin")) shouldBe true
        verify(exactly = 0) { admin.sendMessage("/arc npccycle list — список сцен") }
        cycles = 0
        handler.onCommand(admin, command, label, arrayOf("admin")) shouldBe true
        verify { admin.sendMessage("/arc npccycle list — список сцен") }
    }

    "debug is hidden even for OP and legacy debug holders before reading state" {
        val admin = mockk<Player>(relaxUnitFun = true)
        every { admin.isOnline } returns true
        every { admin.isOp } returns true
        every { admin.hasPermission(any<String>()) } returns true
        val visitor = mockk<Player>(relaxUnitFun = true)
        every { visitor.isOnline } returns true
        every { visitor.hasPermission(any<String>()) } returns false
        every { visitor.hasPermission("arc.origin.debug") } returns true
        val offline = mockk<Player>(relaxUnitFun = true)
        every { offline.isOnline } returns false
        val handler = OriginAdminCommand("test", { error("Unexpected health") }, { error("Unexpected cycles") }) {
            error("Unexpected details")
        }
        val denied = listOf<CommandSender>(visitor, offline, mockk<RemoteConsoleCommandSender>(), mockk<BlockCommandSender>())
        for (sender in denied + admin) {
            for (root in listOf(label, alias)) {
                handler.onTabComplete(sender, command, root, arrayOf("de")) shouldBe emptyList()
                handler.onTabComplete(sender, command, root, arrayOf("DEBUG", "")) shouldBe emptyList()
                for (args in listOf(emptyArray(), arrayOf("help"), arrayOf("DEBUG"), arrayOf("debug", "extra"),
                        arrayOf("admin", "debug"))) handler.onCommand(sender, command, root, args) shouldBe true
                if (sender !== admin) {
                    handler.onCommand(sender, command, root, arrayOf("admin")) shouldBe true
                    handler.onTabComplete(sender, command, root, arrayOf("")) shouldBe emptyList()
                }
            }
            verify(exactly = 0) { sender.sendMessage(match<String> { it.contains("debug", true) }) }
        }
    }

    "descriptor lets the default local console reach the registered command" {
        MockBukkitTestRuntime.open().use { paper ->
            val descriptor = checkNotNull(OriginAdminCommand::class.java.getResourceAsStream("/plugin.yml"))
                .use(::PluginDescriptionFile)
            val plugin = mockk<Plugin>(relaxed = true)
            every { plugin.name } returns descriptor.name
            @Suppress("DEPRECATION") // PluginCommandYamlParser still obtains the command map from getDescription().
            every { plugin.description } returns descriptor
            every { plugin.pluginMeta } returns descriptor
            every { plugin.server } returns paper.server
            every { plugin.isEnabled } returns true
            val route = PluginCommandYamlParser.parse(plugin).single { it.name == label } as PluginCommand
            route.permission shouldBe "arc.origin.admin"
            route.usage shouldBe "/<command> admin"
            route.setExecutor(OriginAdminCommand(descriptor.version, { degraded }, { null }) { "ticker=true" })
            paper.server.commandMap.register(label, route)
            val console = paper.server.consoleSender
            paper.server.commandMap.dispatch(console, "$alias debug") shouldBe true
            console.nextMessage() shouldBe "ArcOrigin build=${descriptor.version} modules=DEGRADED " +
                "modules_ready=1/2 modules_blocked=originpillory active_cycles=unavailable ticker=true"
        }
    }
})
