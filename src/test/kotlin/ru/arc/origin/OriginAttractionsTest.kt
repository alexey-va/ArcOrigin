package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.config.ConfigManager
import java.nio.file.Files

class OriginAttractionsTest : FreeSpec({
    "only Origin in its configured world can expose the new activities, with separate rollbacks" {
        val path = Files.createTempDirectory("origin-attractions")
        val dir = Files.createDirectories(path.resolve("modules"))
        val file = dir.resolve("origin-attractions.yml")
        val spawn = dir.resolve("origin-spawn.yml")
        val bundled = requireNotNull(javaClass.getResourceAsStream("/modules/origin-attractions.yml"))
            .bufferedReader().use { it.readText() }
        fun refresh(world: String, on: Boolean, flags: String = bundled) {
            ConfigManager.clear()
            Files.writeString(file, flags)
            Files.writeString(spawn, "enabled: $on\nworld: $world\n")
            OriginAttractions.load(path)
        }
        fun enabled() = with(OriginAttractions) { listOf(restaurant, forge, stable, auction, workshop) }
        try {
            refresh("rc_origin_spawn", true)
            enabled() shouldBe List(5) { true }
            refresh("rc_origin_spawn", true, bundled.replace("forge: true", "forge: false"))
            enabled() shouldBe listOf(true, false, true, true, true)
            refresh("survival", true)
            enabled() shouldBe List(5) { false }
            refresh("rc_origin_spawn", false)
            enabled() shouldBe List(5) { false }
        } finally {
            ConfigManager.clear()
            path.toFile().deleteRecursively()
        }
    }
})
