package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.joml.Vector3f
import ru.arc.config.ConfigManager
import java.nio.file.Files
import java.util.UUID
import kotlin.math.PI

class TheatreProgrammeTest : FreeSpec({
    val anna = UUID(1, 2)
    val igor = UUID(3, 4)
    val boundary = 600_000L

    "a visitor has one ballot, can change their mind, and cannot change an act in progress" {
        val clock = TheatreProgramme(10, 24)
        val next = clock.next(boundary - 100)
        next.startsAt shouldBe boundary
        next.vote(anna, false) shouldBe true
        next.vote(anna, false) shouldBe false
        next.vote(anna, true) shouldBe true
        next.gardenVotes shouldBe 1
        next.lanternVotes shouldBe 0
        next.voteOf(igor) shouldBe null
        next.deliver(igor, TheatreCraft.CURTAIN, 1) shouldBe true
        next.deliver(igor, TheatreCraft.CURTAIN, 1) shouldBe false
        next.by(TheatreCraft.CURTAIN, igor) shouldBe true
        next.by(TheatreCraft.CURTAIN, anna) shouldBe false
        clock.show(boundary - 1) shouldBe null
        val show = requireNotNull(clock.show(boundary))
        show.round shouldBe next
        show.garden shouldBe true
        show.wave shouldBe true
        val following = clock.next(boundary + 30)
        following.startsAt shouldBe 2 * boundary
        following.vote(anna, false)
        following.deliver(anna, TheatreCraft.MEAL, 0)
        following.has(TheatreCraft.CURTAIN) shouldBe false
        show.round.has(TheatreCraft.MEAL) shouldBe false
        clock.show(boundary + 23_999) shouldBe show
        clock.show(boundary + 24_000) shouldBe null
        clock.show(2 * boundary)?.garden shouldBe false
    }

    "a late viewer sees the same choices, a deserted town cannot stall the performance" {
        val clock = TheatreProgramme(10, 24)
        val next = clock.next(boundary - 1000)
        next.vote(anna, true)
        next.vote(igor, false)
        TheatreCraft.entries.forEach { next.deliver(anna, it, 1) }
        next.deliver(igor, TheatreCraft.CURTAIN, 0)
        val act = requireNotNull(clock.show(boundary + 12_500))
        act.wave shouldBe false
        act.garden shouldBe true
        clock.show(2 * boundary)?.garden shouldBe false
        val skipped = requireNotNull(clock.show(5 * boundary + 20_000))
        skipped.garden shouldBe true
        skipped.round.voteOf(anna) shouldBe null
        TheatreCraft.entries.none { skipped.round.has(it) } shouldBe true
        clock.show(8 * boundary + 25_001) shouldBe null
    }

    "only Origin in its configured world can expose the new jobs, with separate rollbacks" {
        val path = Files.createTempDirectory("origin-theatre")
        val dir = Files.createDirectories(path.resolve("modules"))
        val file = dir.resolve("origin-attractions.yml")
        val spawn = dir.resolve("origin-spawn.yml")
        val bundled = requireNotNull(javaClass.getResourceAsStream("/modules/origin-attractions.yml")).bufferedReader().use { it.readText() }
        fun refresh(world: String, on: Boolean, flags: String) {
            ConfigManager.clear()
            Files.writeString(file, flags)
            Files.writeString(spawn, "enabled: $on\nworld: $world\n")
            OriginAttractions.load(path)
        }
        try {
            refresh("rc_origin_spawn", true, bundled)
            TheatreCraft.entries.all(OriginAttractions::offers) shouldBe true
            OriginAttractions.auction shouldBe true
            val config = TheatreSettings(ConfigManager.ofModule(path, "origin-attractions.yml"), "rc_origin_spawn", true)
            config.stage shouldBe TheatreAnchor(-30.5, 67.0, 9.0, -90f)
            config.lantern.y shouldBe 71.0
            config.flower.y shouldBe 71.0
            TheatreProgramme(config.intervalMinutes, config.showSeconds).next(123_456).startsAt shouldBe boundary
            refresh("rc_origin_spawn", true, bundled.replace("forge: true", "forge: false"))
            OriginAttractions.forge shouldBe false
            OriginAttractions.workshop shouldBe true
            refresh("survival", true, bundled)
            TheatreCraft.entries.none(OriginAttractions::offers) shouldBe true
            OriginAttractions.auction shouldBe false
            refresh("rc_origin_spawn", false, bundled)
            TheatreCraft.entries.none(OriginAttractions::offers) shouldBe true
        } finally {
            ConfigManager.clear()
            path.toFile().deleteRecursively()
        }
    }

    "the block's rotated centre stays on the puppet, while an item already has a centred origin" {
        val part = TheatrePart("eye", Material.BLACK_CONCRETE, 1.0, 2.0, .6, .2, .4, .11, roll = PI / 3)
        val tx = part.transform()
        val actual = tx.leftRotation.transform(Vector3f(tx.scale).mul(.5f)).add(tx.translation)
        (actual.distance(Vector3f(1f, 2f, .6f)) < .00001) shouldBe true
        part.copy(item = true).transform().translation shouldBe Vector3f(1f, 2f, .6f)
    }

    "a broken programme cannot schedule an endless show" {
        shouldThrow<IllegalArgumentException> { TheatreProgramme(0, 24) }
        shouldThrow<IllegalArgumentException> { TheatreProgramme(7, 24) }
        shouldThrow<IllegalArgumentException> { TheatreProgramme(1, 70) }
    }
})
