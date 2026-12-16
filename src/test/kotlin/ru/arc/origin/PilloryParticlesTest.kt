package ru.arc.origin

import dev.esophose.playerparticles.particles.PPlayer
import dev.esophose.playerparticles.particles.ParticleGroup
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.net.URLClassLoader
import java.util.UUID

class PilloryParticlesTest : StringSpec({
    "late profile and periodic region refresh stop only this emitter without changing preferences or groups" {
        val f = ParticleStage()
        val spectator = f.load(UUID.randomUUID())
        f.particles.suppress(f.player)
        val actor = f.load()
        val active = actor.activeParticleGroup
        repeat(2) {
            actor.isInAllowedRegion = true
            f.particles.suppress(f.player)
            actor.isInAllowedRegion shouldBe false
            spectator.isInAllowedRegion shouldBe true
        }
        f.particles.release(f.id)
        actor.isInAllowedRegion shouldBe true
        actor.canSeeParticles() shouldBe false
        actor.canSeeOwnParticles() shouldBe true
        (actor.activeParticleGroup === active) shouldBe true
    }

    "release respects a denied exit, a preexisting block and a replaced profile" {
        val f = ParticleStage()
        val actor = f.load()
        f.particles.suppress(f.player)
        f.allowed = false
        f.particles.release(f.id)
        actor.isInAllowedRegion shouldBe false
        f.allowed = true
        f.particles.suppress(f.player)
        f.particles.release(f.id)
        actor.isInAllowedRegion shouldBe false
        actor.isInAllowedRegion = true
        f.particles.suppress(f.player)
        val replacement = f.load().apply { isInAllowedRegion = false }
        f.particles.release(f.id)
        replacement.isInAllowedRegion shouldBe false
    }

    "provider downtime does not access its cache and shutdown restores only owned blocks" {
        val f = ParticleStage()
        val actor = f.load()
        f.enabled = false
        f.particles.suppress(f.player)
        actor.isInAllowedRegion shouldBe true
        f.enabled = true
        f.particles.suppress(f.player)
        actor.isInAllowedRegion shouldBe false
        f.particles.close()
        f.particles.suppress(f.player)
        actor.isInAllowedRegion shouldBe true
    }

    "host discovery and seating work without PlayerParticles classes" {
        val plugin = mockk<Plugin>()
        every { plugin.server.pluginManager.getPlugin("PlayerParticles") } returns null
        val api = PilloryParticles::class.java
        val loader = object : URLClassLoader(arrayOf(api.protectionDomain.codeSource.location), api.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name.startsWith("dev.esophose.playerparticles.")) throw ClassNotFoundException(name)
                if (name.startsWith(api.name)) {
                    return findLoadedClass(name) ?: findClass(name).also { if (resolve) resolveClass(it) }
                }
                return super.loadClass(name, resolve)
            }
        }
        loader.use {
            val type = it.loadClass(api.name)
            val instance = type.getConstructor(Plugin::class.java).newInstance(plugin)
            type.declaredMethods.single { method -> method.name == "suppress" }.invoke(instance, mockk<Player>())
            (instance as AutoCloseable).close()
        }
    }
})

private class ParticleStage {
    val id: UUID = UUID.randomUUID()
    val player = mockk<Player> { every { uniqueId } returns id }
    private val profiles = mutableMapOf<UUID, PPlayer>()
    var enabled = true
    var allowed = true
    private val provider = mockk<Plugin> {
        every { isEnabled } answers { enabled }
        every { server.getPlayer(id) } returns player
    }
    val particles = PilloryParticles(PilloryParticles.Native(provider, { key ->
        check(enabled)
        profiles[key]
    }) { allowed })

    fun load(key: UUID = id) =
        PPlayer(key, mutableMapOf("active" to ParticleGroup.getDefaultGroup()), mutableMapOf(), true, false)
            .also { profiles[key] = it }
}
