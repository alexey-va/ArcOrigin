package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import ru.arc.config.ConfigManager
import ru.arc.origin.OriginWinterAtmosphere.Settings
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files

class OriginWinterAtmosphereTest : FreeSpec({
    "the fixed clock needs both switches, and precipitation requires explicit opt-in" {
        val directory = Files.createTempDirectory("origin-winter")
        try {
            val file = Files.createDirectories(directory.resolve("modules")).resolve("origin-spawn.yml")
            Files.writeString(file, "plaza-decor: {new-year: {enabled: true}}")
            val source = ConfigManager.ofModule(directory, "origin-spawn.yml")
            val path = "plaza-decor.new-year.atmosphere"
            Settings.read(source) shouldBe null
            source.setBoolean("$path.enabled", true)
            Settings.read(source) shouldBe Settings(13_000, false)
            source.setBoolean("$path.enabled", false)
            Settings.read(source) shouldBe null
            source.setBoolean("$path.enabled", true)
            source.setBoolean("plaza-decor.new-year.enabled", false)
            Settings.read(source) shouldBe null
            source.setBoolean("plaza-decor.new-year.enabled", true)
            source.setInt("$path.time", 23_999)
            source.setBoolean("$path.snowfall", true)
            Settings.read(source) shouldBe Settings(23_999, true)
            source.setString("$path.snowfall", "yes")
            Settings.read(source) shouldBe null
            source.setBoolean("$path.snowfall", false)
            source.setInt("$path.time", 24_000)
            Settings.read(source) shouldBe null
            source.setInt("$path.time", 0)
            Settings.read(source) shouldBe Settings(0, false)
            source.setString("$path.time", "1.5")
            Settings.read(source) shouldBe null
        } finally {
            ConfigManager.clear()
            directory.toFile().deleteRecursively()
        }
    }

    "fixed twilight follows the spawn visit and only resets a clock still owned by this scene" {
        MockBukkitTestRuntime.open().use { paper ->
            // MockBukkit 4.134.1 includes world time in getPlayerTimeOffset, unlike CraftPlayer.
            val world = paper.addSimpleWorld(GUILD_WORLD).apply { fullTime = 0L }
            val other = paper.addSimpleWorld("other").apply { fullTime = 0L }
            val at = Location(world, .5, 72.0, .5)
            val player = paper.addPlayer("Visitor").apply { teleport(at); resetPlayerTime() }
            val personal = paper.addPlayer("Personal").apply { teleport(at); setPlayerTime(13_000L, false) }
            val shifted = paper.addPlayer("Shifted").apply { teleport(at); setPlayerTime(100L, true) }
            var opens = 0
            val winter = OriginWinterAtmosphere {
                opens++
                throw NoSuchMethodException("Biome codec unavailable")
            }
            val settings = Settings(13_000, false)
            winter.start(settings, other)
            winter.update(player)
            player.isPlayerTimeRelative shouldBe true
            winter.start(settings, world)
            player.isPlayerTimeRelative shouldBe false
            player.playerTimeOffset shouldBe 13_000L
            shifted.isPlayerTimeRelative shouldBe true
            shifted.playerTimeOffset shouldBe 100L
            player.teleport(Location(other, .5, 72.0, .5))
            winter.update(player)
            player.isPlayerTimeRelative shouldBe true
            player.playerTimeOffset shouldBe 0L
            player.teleport(at)
            winter.update(player)
            winter.start(Settings(12_800, false), world)
            player.playerTimeOffset shouldBe 12_800L
            personal.playerTimeOffset shouldBe 13_000L
            player.setPlayerTime(6_000L, false)
            winter.update(player)
            winter.clear()
            player.playerTimeOffset shouldBe 6_000L
            personal.isPlayerTimeRelative shouldBe false
            personal.playerTimeOffset shouldBe 13_000L
            shifted.playerTimeOffset shouldBe 100L
            world.fullTime shouldBe 0L
            player.resetPlayerTime()
            winter.start(settings, world)
            winter.leave(player)
            player.isPlayerTimeRelative shouldBe true
            winter.clear()
            opens shouldBe 0
            winter.start(Settings(12_900, true), world)
            repeat(20, winter::tick)
            opens shouldBe 1
            player.playerTimeOffset shouldBe 12_900L
            player.playerWeather shouldBe null
            winter.clear()
            player.isPlayerTimeRelative shouldBe true
        }
    }
})
