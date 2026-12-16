package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs

class OriginYardTemperTest : StringSpec({
    "only a calm approach can fasten the bells, retreat and sprint reset the signal" {
        val catalog = oddJobTestYardCatalog()
        val buran = catalog.animals.first { it.npcId == 422 }
        val approach = OriginYardApproach(buran, false)
        approach.fasten(false) shouldBe false
        approach.mood shouldBe OriginYardMood.STARTLED
        repeat(5) { approach.observe(true, false, false) shouldBe OriginYardMood.LISTENING }
        approach.pitch shouldBe 34f
        approach.readyToFasten(false) shouldBe false
        approach.observe(true, false, false) shouldBe OriginYardMood.TRUSTING
        approach.readyToFasten(false) shouldBe true
        approach.readyToFasten(true) shouldBe false
        approach.mood shouldBe OriginYardMood.TRUSTING
        approach.fasten(true) shouldBe false
        approach.observe(true, false, true) shouldBe OriginYardMood.LISTENING
        approach.observe(false, false, false) shouldBe OriginYardMood.DISTANT
        approach.pitch shouldBe 0f
        repeat(4) { approach.observe(true, false, true) }
        approach.fasten(false) shouldBe true
        fun patience(id: Int, familiar: Boolean): Int {
            val a = OriginYardApproach(catalog.animals.first { it.npcId == id }, familiar)
            return (1..10).first { a.observe(true, false, false) == OriginYardMood.TRUSTING }
        }
        (patience(422, true) < patience(422, false)) shouldBe true
        (patience(423, false) < patience(422, false)) shouldBe true
        (patience(445, false) < patience(442, false)) shouldBe true
        catalog.animals.first { it.npcId == 443 }.reactions shouldBe emptyMap()
    }

    "a stable animal remembers only the same player and persistent Citizens identity" {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("BuranFriend")
            val visitor = paper.addPlayer("Visitor")
            val buran = oddJobTestYardCatalog().animals.first { it.npcId == 422 }
            buran.recognizes(owner) shouldBe false
            buran.remember(owner)
            buran.copy().recognizes(owner) shouldBe true
            buran.copy(npcUuid = UUID.randomUUID()).recognizes(owner) shouldBe false
            buran.recognizes(visitor) shouldBe false
        }
    }

    "cloth fits under native saddle, bells clear the torso and ornamental layers have no coincident exposed faces" {
        val parts = originYardFineryPieces
        (parts.size in 20..40) shouldBe true
        val top = parts.first()
        top.material shouldBe Material.CYAN_WOOL
        (abs(top.center.y - top.size.y / 2 + .020) < .000001) shouldBe true
        (top.center.y + top.size.y / 2 + .020 < (.5 - .05) * 1.1 / 16) shouldBe true
        val bells = parts.filter { it.material == Material.GOLD_BLOCK && it.center.z < -.75 }
        bells.size shouldBe 4
        bells.all { it.center.z + it.size.z / 2 - .08 < -12.05 * 1.1 / 16 } shouldBe true
        fun OriginWorkshopWorkpiecePiece.faces(axis: Int) : Pair<Double, Double> {
            val c = listOf(center.x, center.y, center.z)[axis]
            val radius = listOf(size.x, size.y, size.z)[axis] / 2
            return c - radius to c + radius
        }
        for ((i, part) in parts.withIndex()) for (other in parts.drop(i + 1)) for (axis in 0..2) {
            val (a, b) = part.faces(axis)
            val (c, d) = other.faces(axis)
            if (abs(a - c) > .0001 && abs(b - d) > .0001) continue
            val overlapping = (0..2).filter { it != axis }.all {
                val (lo, hi) = part.faces(it)
                val (u, v) = other.faces(it)
                minOf(hi, v) - maxOf(lo, u) > .0001
            }
            check(!overlapping) { "Coplanar faces on axis $axis: $part and $other" }
        }
    }
})
