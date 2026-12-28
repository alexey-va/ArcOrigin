package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.arc.origin.OriginSantaGift.Result
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private val giftDay = LocalDate.of(2026, 12, 27).toEpochDay()
private val giftClaimKey = NamespacedKey("arc", "origin_santa_gift_day")

class OriginSantaGiftTest : StringSpec({
    "the gift date changes at midnight in Moscow" {
        OriginSantaGift.today(Instant.parse("2026-12-27T20:59:59.999Z")) shouldBe giftDay
        OriginSantaGift.today(Instant.parse("2026-12-27T21:00:00Z")) shouldBe giftDay + 1
    }

    "grant three decorated cookies once per date and allow the following date" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Collector")
            OriginSantaGift.claimed(player, giftDay) shouldBe false
            OriginSantaGift.give(player, giftDay) shouldBe Result.GIVEN
            val gift = player.inventory.storageContents.filterNotNull().single()
            gift.type shouldBe Material.COOKIE
            gift.amount shouldBe 3
            gift.itemMeta?.displayName() shouldBe
                Component.text("Пряник Санты", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false)
            gift.itemMeta?.lore() shouldBe listOf(
                Component.text("С корицей и мёдом", TextColor.color(0xFFF1CC)).decoration(TextDecoration.ITALIC, false)
            )
            player.persistentDataContainer.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay
            OriginSantaGift.claimed(player, giftDay) shouldBe true
            OriginSantaGift.give(player, giftDay) shouldBe Result.CLAIMED
            player.inventory.storageContents.filterNotNull().single().amount shouldBe 3

            OriginSantaGift.claimed(player, giftDay + 1) shouldBe false
            OriginSantaGift.give(player, giftDay + 1) shouldBe Result.GIVEN
            player.inventory.storageContents.filterNotNull().single().amount shouldBe 6
        }
    }

    "merge across compatible storage stacks and preserve vanilla cookies and equipment" {
        MockBukkitTestRuntime.open().use { paper ->
            val gift = existingGift(paper)
            val player = paper.addPlayer("StackCollector")
            val inventory = player.inventory
            val full = Array<ItemStack?>(inventory.storageContents.size) { ItemStack(Material.COBBLESTONE, 64) }
            full[0] = gift.clone().also { it.amount = 63 }
            full[1] = ItemStack(Material.COOKIE, 40)
            full[2] = gift.clone().also { it.amount = 62 }
            inventory.storageContents = full
            inventory.setItemInOffHand(gift.clone())
            inventory.setHelmet(ItemStack(Material.LEATHER_HELMET))

            OriginSantaGift.give(player, giftDay) shouldBe Result.GIVEN
            val stored = inventory.storageContents
            stored.take(3).map { it?.amount } shouldBe listOf(64, 40, 64)
            stored[1] shouldBe full[1]
            stored.drop(3) shouldBe full.drop(3)
            inventory.itemInOffHand shouldBe gift
            inventory.helmet.type shouldBe Material.LEATHER_HELMET
        }
    }

    "less than three spaces in storage preserves every stack and the previous date" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("FullCollector")
            val inventory = player.inventory
            val full = Array<ItemStack?>(inventory.storageContents.size) { ItemStack(Material.COBBLESTONE, 64) }
            full[0] = existingGift(paper).also { it.amount = 62 }
            inventory.storageContents = full
            player.persistentDataContainer.set(giftClaimKey, PersistentDataType.LONG, giftDay - 1)

            OriginSantaGift.give(player, giftDay) shouldBe Result.FULL
            inventory.storageContents.toList() shouldBe full.toList()
            player.persistentDataContainer.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay - 1
            OriginSantaGift.claimed(player, giftDay) shouldBe false

            inventory.setItem(1, null)
            OriginSantaGift.give(player, giftDay) shouldBe Result.GIVEN
            inventory.getItem(0)?.amount shouldBe 64
            inventory.getItem(1)?.amount shouldBe 1
            inventory.getItem(1)?.isSimilar(inventory.getItem(0)) shouldBe true
        }
    }

    "an inventory stack limit below three splits the gift across empty storage slots" {
        MockBukkitTestRuntime.open().use { paper ->
            val fixture = GiftInventory(paper.addPlayer("LowStackLimit").persistentDataContainer, stackLimit = 2)
            fixture.contents[0] = ItemStack(Material.STONE, 2)
            OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.GIVEN
            fixture.contents.drop(1).filterNotNull().map { it.amount } shouldBe listOf(2, 1)
            fixture.writes shouldBe listOf(1, 2)
        }
    }

    "future and corrupt claim records deny delivery without changing the stored record" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("InvalidClaim")
            val data = player.persistentDataContainer
            data.set(giftClaimKey, PersistentDataType.LONG, giftDay + 1)
            OriginSantaGift.claimed(player, giftDay) shouldBe true
            OriginSantaGift.give(player, giftDay) shouldBe Result.CLAIMED
            data.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay + 1

            for (day in listOf(-1L, Long.MAX_VALUE)) {
                data.set(giftClaimKey, PersistentDataType.LONG, day)
                OriginSantaGift.claimed(player, giftDay) shouldBe true
                OriginSantaGift.give(player, giftDay) shouldBe Result.UNAVAILABLE
                data.get(giftClaimKey, PersistentDataType.LONG) shouldBe day
            }

            data.set(giftClaimKey, PersistentDataType.STRING, "bad")
            OriginSantaGift.claimed(player, giftDay) shouldBe true
            OriginSantaGift.give(player, giftDay) shouldBe Result.UNAVAILABLE
            data.get(giftClaimKey, PersistentDataType.STRING) shouldBe "bad"
            player.inventory.storageContents.filterNotNull() shouldBe emptyList<ItemStack>()
        }
    }

    "a claim write error prevents any inventory write" {
        MockBukkitTestRuntime.open().use {
            val data = mockk<PersistentDataContainer>()
            every { data.has(giftClaimKey) } returns false
            every { data.set(giftClaimKey, PersistentDataType.LONG, giftDay) } throws IllegalStateException("claim write failed")
            val fixture = GiftInventory(data)

            OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.UNAVAILABLE
            verify(exactly = 0) { fixture.inventory.setItem(any<Int>(), any()) }
            fixture.contents.filterNotNull() shouldBe emptyList<ItemStack>()
        }
    }

    "a confirmed restoration reinstates the previous claim and allows a retry" {
        MockBukkitTestRuntime.open().use { paper ->
            for (previous in listOf(null, giftDay - 1)) {
                val data = paper.addPlayer("Restore${if (previous == null) 1 else 2}").persistentDataContainer
                if (previous != null) data.set(giftClaimKey, PersistentDataType.LONG, previous)
                val fixture = GiftInventory(data, stackLimit = 1)
                var failDelivery = true
                fixture.write = { slot, item ->
                    if (failDelivery && slot == 1 && item != null) {
                        failDelivery = false
                        error("second inventory write failed")
                    }
                    fixture.contents[slot] = item
                    if (slot == 0 && item == null) error("restoration acknowledgement lost")
                }

                OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.UNAVAILABLE
                fixture.contents.filterNotNull() shouldBe emptyList<ItemStack>()
                fixture.writes shouldBe listOf(0, 1, 1, 0)
                data.get(giftClaimKey, PersistentDataType.LONG) shouldBe previous
                OriginSantaGift.claimed(fixture.player, giftDay) shouldBe false
                OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.GIVEN
                fixture.contents.filterNotNull().sumOf { it.amount } shouldBe 3
            }
        }
    }

    "an unapplied restoration retains the claim and blocks a second delivery" {
        MockBukkitTestRuntime.open().use { paper ->
            val data = paper.addPlayer("BrokenRestore").persistentDataContainer
            val fixture = GiftInventory(data, stackLimit = 2)
            fixture.write = { slot, item ->
                if (slot == 1 && item != null) error("second inventory write failed")
                if (slot == 0 && item == null) error("first slot restoration failed")
                fixture.contents[slot] = item
            }

            OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.UNAVAILABLE
            fixture.contents.filterNotNull().sumOf { it.amount } shouldBe 2
            data.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay
            OriginSantaGift.claimed(fixture.player, giftDay) shouldBe true
            OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.CLAIMED
            fixture.writes shouldBe listOf(0, 1, 1, 0)
        }
    }

    "a restoration that cannot be read back retains the claim" {
        MockBukkitTestRuntime.open().use { paper ->
            val data = paper.addPlayer("BrokenReadback").persistentDataContainer
            val fixture = GiftInventory(data)
            every { fixture.inventory.getItem(any<Int>()) } throws IllegalStateException("inventory readback failed")

            OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.UNAVAILABLE
            fixture.contents.filterNotNull() shouldBe emptyList<ItemStack>()
            fixture.writes shouldBe listOf(0, 0)
            data.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay
            OriginSantaGift.give(fixture.player, giftDay) shouldBe Result.CLAIMED
        }
    }
})

private fun existingGift(paper: MockBukkitTestRuntime): ItemStack {
    val donor = paper.addPlayer("GiftFixture")
    OriginSantaGift.give(donor, giftDay) shouldBe Result.GIVEN
    return donor.inventory.storageContents.filterNotNull().single().clone()
}

private class GiftInventory(data: PersistentDataContainer, stackLimit: Int = 64) {
    val contents = arrayOfNulls<ItemStack>(36)
    val writes = mutableListOf<Int>()
    var write: (Int, ItemStack?) -> Unit = { slot, item -> contents[slot] = item }
    val inventory = mockk<PlayerInventory>()
    val player = mockk<Player>()

    init {
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.persistentDataContainer } returns data
        every { player.inventory } returns inventory
        every { inventory.maxStackSize } returns stackLimit
        every { inventory.storageContents } answers { contents }
        every { inventory.getItem(any<Int>()) } answers { contents[firstArg()] }
        every { inventory.setItem(any<Int>(), any()) } answers {
            val slot = firstArg<Int>()
            writes += slot
            write(slot, secondArg())
        }
    }
}
