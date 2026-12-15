package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.npc.NPCRegistry
import org.bukkit.Bukkit
import org.bukkit.plugin.PluginManager
import ru.arc.origin.scene.OriginSceneCoordinator

class OriginDiningLifeCitizensTest : StringSpec({
    "bartender lookup waits for Citizens and follows its availability on later ticks" {
        val plugins = mockk<PluginManager>()
        val registry = mockk<NPCRegistry>()
        val bar = DiningBar(439, OriginDiningPoint(1.0, 64.0, 2.0))
        val config = OriginDiningLifeConfig(bars = listOf(bar))
        mockkStatic(Bukkit::class, CitizensAPI::class)
        try {
            every { Bukkit.getWorld(OriginDiningLayout.WORLD) } returns null
            every { Bukkit.getPluginManager() } returns plugins
            every { plugins.isPluginEnabled("Citizens") } returns false
            every { CitizensAPI.hasImplementation() } returns false
            every { CitizensAPI.getNPCRegistry() } returns registry
            every { registry.getById(439) } returns null
            OriginDiningLife(config, OriginSceneCoordinator()).use { life ->
                life.tick()
                verify(exactly = 0) { CitizensAPI.hasImplementation() }
                every { plugins.isPluginEnabled("Citizens") } returns true
                life.tick()
                verify(exactly = 0) { CitizensAPI.getNPCRegistry() }
                every { CitizensAPI.hasImplementation() } returns true
                life.tick()
                every { plugins.isPluginEnabled("Citizens") } returns false
                life.tick()
                verify(exactly = 1) { registry.getById(439) }
            }
        } finally {
            unmockkStatic(Bukkit::class, CitizensAPI::class)
        }
    }
})
