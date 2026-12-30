package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.npc.NPCRegistry
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.PluginManager
import ru.arc.origin.scene.OriginSceneCoordinator
import java.net.URLClassLoader

class OriginDiningLifeCitizensTest : StringSpec({
    "conversation snapshots work on a server with no Citizens jar" {
        val plugins = mockk<PluginManager>()
        val api = OriginDiningConversationEffects::class.java
        val adapter = object : URLClassLoader(arrayOf(api.protectionDomain.codeSource.location), api.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name.startsWith("net.citizensnpcs.")) throw ClassNotFoundException(name)
                if (name.startsWith(api.name) || name == "ru.arc.origin.OriginDiningActorsKt") {
                    return findLoadedClass(name) ?: findClass(name).also { if (resolve) resolveClass(it) }
                }
                return super.loadClass(name, resolve)
            }
        }
        mockkStatic(Bukkit::class)
        try {
            every { Bukkit.getPluginManager() } returns plugins
            every { plugins.isPluginEnabled("Citizens") } returns false
            adapter.use {
                OriginDiningLife(OriginDiningLifeConfig(), OriginSceneCoordinator()).use { life ->
                    val constructor = it.loadClass(api.name).constructors.single()
                    val available = { _: Int -> true }
                    val effects = constructor.newInstance(life, mapOf(439 to "bar"), emptyMap<Int, Set<Int>>(), available)
                        as OriginDiningConversations.Effects
                    effects.snapshot(439) shouldBe null
                }
            }
        } finally {
            unmockkStatic(Bukkit::class)
        }
    }

    "bartender and conversation lookups follow Citizens availability on later ticks" {
        val plugins = mockk<PluginManager>()
        val registry = mockk<NPCRegistry>()
        val world = mockk<World>()
        val viewer = mockk<Player>()
        val bar = DiningBar(439, OriginDiningPoint(1.0, 64.0, 2.0))
        val config = OriginDiningLifeConfig(bars = listOf(bar))
        mockkStatic(Bukkit::class, CitizensAPI::class)
        try {
            every { Bukkit.getWorld(OriginDiningLayout.WORLD) } returns world
            every { world.players } returns listOf(viewer)
            every { viewer.isDead } returns false
            every { viewer.hasMetadata("NPC") } returns false
            every { Bukkit.getPluginManager() } returns plugins
            every { plugins.isPluginEnabled("Citizens") } returns false
            every { CitizensAPI.hasImplementation() } returns false
            every { CitizensAPI.getNPCRegistry() } returns registry
            every { registry.getById(439) } returns null
            OriginDiningLife(config, OriginSceneCoordinator()).use { life ->
                val effects = OriginDiningConversationEffects(life, mapOf(439 to "bar"), emptyMap()) { true }
                fun observe() {
                    life.tick()
                    effects.snapshot(439) shouldBe null
                }
                observe()
                verify(exactly = 0) { CitizensAPI.hasImplementation() }
                every { plugins.isPluginEnabled("Citizens") } returns true
                observe()
                verify(exactly = 0) { CitizensAPI.getNPCRegistry() }
                every { CitizensAPI.hasImplementation() } returns true
                every { viewer.hasMetadata("NPC") } returns true
                life.tick()
                life.hasViewers shouldBe false
                verify(exactly = 0) { registry.getById(439) }
                every { viewer.hasMetadata("NPC") } returns false
                observe()
                life.hasViewers shouldBe true
                every { viewer.hasMetadata("NPC") } returns true
                life.tick()
                life.hasViewers shouldBe false
                every { viewer.hasMetadata("NPC") } returns false
                every { world.players } returns emptyList()
                life.tick()
                every { world.players } returns listOf(viewer)
                every { plugins.isPluginEnabled("Citizens") } returns false
                observe()
                verify(exactly = 2) { registry.getById(439) }
            }
        } finally {
            unmockkStatic(Bukkit::class, CitizensAPI::class)
        }
    }
})
