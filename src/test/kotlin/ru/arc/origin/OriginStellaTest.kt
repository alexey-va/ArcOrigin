package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.RayTraceResult
import ru.arc.util.TextUtils
import kotlin.math.abs
import kotlin.random.Random

private fun OriginStellaCase.until(step: MintStep) {
    repeat(80) {
        if (this.step == step) return
        advance()
    }
    error("Did not reach $step from ${this.step}")
}

class OriginStellaTest : StringSpec({
    "each craft has one matching die and a distinct next job across shuffled rounds" {
        val labels: Map<String, String> = guildConfig().map("text")
        val deck = StellaDeck(Random(394))
        val orders = List(48) { deck.draw() }
        orders.chunked(StellaDie.entries.size).forEach { group ->
            group.map { it.requested }.toSet() shouldBe StellaDie.entries.toSet()
        }
        orders.zipWithNext().none { it.first.requested == it.second.requested } shouldBe true
        for (case in orders) {
            labels.getValue("die-${case.requested.name.lowercase()}").isNotBlank() shouldBe true
            case.dies.distinct().size shouldBe 3
            val wanted = case.dies.indexOf(case.requested)
            val first = case.parts()
            first.single { it.glow != null }.target shouldBe wanted
            first.count { it.target != null } shouldBe 3
            case.tap((wanted + 1) % 3) shouldBe false
            case.tap(STELLA_HANDLE) shouldBe false
            case.tap(STELLA_BADGE) shouldBe false
            case.parts() shouldBe first
            case.tap(wanted) shouldBe true
            case.parts().none { it.target != null || it.glow != null } shouldBe true
            case.until(MintStep.AIM)
            case.progress shouldBe .25f
        }
    }

    "press accepts exactly the visible gold pixels on both sweeps and never repeats a strike" {
        for (order in StellaDie.entries) for (reverse in listOf(false, true)) for (late in listOf(false, true)) {
            val case = OriginStellaCase(order, (listOf(order) + (StellaDie.entries - order).take(2)))
            case.tap(0) shouldBe true
            case.until(MintStep.AIM)
            for (hit in 1..2) {
                val zone = case.zone
                val boundary = if (late) zone.last else zone.first
                var previous = case.pointer
                var fired = false
                for (tick in 0..160) {
                    val frame = case.parts()
                    val pointer = frame.single { it.key == "pointer" }
                    val band = frame.single { it.key == "gold" }
                    val inside = abs(pointer.at.x - band.at.x) <= band.width / 2
                    inside shouldBe case.ready
                    val handle = frame.single { it.key == "grip" }
                    (handle.glow == OriginJobFocus.NOW) shouldBe inside
                    if (!inside) case.tap(STELLA_HANDLE) shouldBe false
                    if (case.pointer == boundary && (case.pointer < previous) == reverse) {
                        case.tap(STELLA_HANDLE) shouldBe true
                        fired = true
                        break
                    }
                    previous = case.pointer
                    case.advance()
                    abs(case.pointer - previous) shouldBe 1
                }
                fired shouldBe true
                repeat(12) {
                    case.tap(STELLA_HANDLE) shouldBe false
                    case.tap(STELLA_BADGE) shouldBe false
                    case.parts().none { it.target != null || it.glow != null } shouldBe true
                    if (case.elapsed == STELLA_CONTACT) {
                        val parts = case.parts().associateBy { it.key }
                        val die = parts.getValue("die0")
                        val blank = parts.getValue("badge")
                        (abs(die.at.y - die.height / 2 - blank.at.y - blank.height / 2) < 1e-8) shouldBe true
                        (abs(die.at.x - blank.at.x) < 1e-8) shouldBe true
                        (abs(die.at.z - blank.at.z) < 1e-8) shouldBe true
                        blank.material shouldBe Material.GOLD_BLOCK
                        case.strikes shouldBe hit
                    }
                    case.advance()
                }
            }
            case.until(MintStep.TAKE)
            case.done shouldBe false
            case.progress shouldBe .75f
            val output = case.parts()
            output.single { it.key == "imprint" }.material shouldBe order.icon
            output.single { it.target == STELLA_BADGE }.key shouldBe "badge"
            case.tap(STELLA_HANDLE) shouldBe false
            case.tap(STELLA_BADGE) shouldBe true
            case.tap(STELLA_BADGE) shouldBe false
            case.done shouldBe true
            case.progress shouldBe 1f
            repeat(20) { case.advance() }
            case.parts().none { it.target != null || it.glow != null || it.key == "badge" } shouldBe true
        }
    }

    "Stella shares the shift guard and pays only for the collected sign with either button in both game modes" {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) for ((block, air) in jobClickActions) GuildFixture().use { f ->
            val bench = GuildBench(guildConfig(), GuildStation.MINTING)
            f.player.gameMode = mode
            fun aim(point: JobPoint) = f.aim(point, 66.3, 19.82)
            aim(bench.table)
            f.game.start(f.player) shouldBe false
            f.game.start(f.player, GuildStation.MINTING) shouldBe true
            f.game.station(f.id) shouldBe GuildStation.MINTING
            f.game.freeForGesture() shouldBe true
            f.game.start(f.player, GuildStation.MINTING) shouldBe false
            f.admit(100)
            val case = f.game.currentCase(f.id) as OriginStellaCase
            fun part(key: String) = bench.frame(case.parts()).single { it.key == key }.at
            val target = "die${case.dies.indexOf(case.requested)}"
            aim(part(target))
            f.interact(block, EquipmentSlot.OFF_HAND) shouldBe false
            f.world.obstruction = RayTraceResult(f.player.eyeLocation.toVector().add(f.player.eyeLocation.direction))
            f.swing() shouldBe false
            f.world.obstruction = null
            f.interact(block) shouldBe true
            f.swing() shouldBe true
            case.step shouldBe MintStep.SEAT
            f.clock.tick(12)
            aim(part("grip"))
            f.interact(air) shouldBe true
            case.step shouldBe MintStep.AIM
            case.strikes shouldBe 0
            repeat(2) {
                f.clock.tick((case.zone.first + 4 - case.pointer).toLong())
                case.ready shouldBe true
                aim(part("grip"))
                f.interact(air) shouldBe true
                f.swing() shouldBe true
                case.step shouldBe MintStep.STRIKE
                f.clock.tick(12)
                f.paid.isEmpty() shouldBe true
            }
            f.clock.tick(12)
            case.step shouldBe MintStep.TAKE
            f.paid.isEmpty() shouldBe true
            aim(part("badge"))
            f.interact(block) shouldBe true
            f.swing() shouldBe true
            f.paid shouldBe listOf(case.id)
            f.receipt(20)
            f.receipt(20)
            f.clock.tick(26)
            val next = f.game.currentCase(f.id) as OriginStellaCase
            (case.requested != next.requested) shouldBe true
            TextUtils.plain(f.player.bossBars.single().name()).contains("Знаков 1") shouldBe true
            f.game.onChangeWorld(PlayerChangedWorldEvent(f.player, f.world))
            f.game.isWorking(f.id) shouldBe false
            verify(exactly = 1) { f.pay.completed(f.id, any(), case.id, any()) }
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }

    "leaving the press before pickup revokes all targets without a payment" {
        GuildFixture().use { f ->
            f.aim(JobPoint(66.3, 73.4, 17.72), 66.3, 19.82)
            f.game.start(f.player, GuildStation.MINTING) shouldBe true
            f.admit(100)
            f.swap(false) shouldBe true
            f.game.isWorking(f.id) shouldBe false
            f.player.bossBars.isEmpty() shouldBe true
            f.swing() shouldBe false
            verify(exactly = 0) { f.pay.completed(any(), any(), any(), any()) }
            verify(exactly = 1) { f.pay.finish(f.id, any()) }
        }
    }
})
