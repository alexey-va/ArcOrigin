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
import org.bukkit.FireworkEffect
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.meta.FireworkMeta
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionType
import ru.arc.origin.OriginGiftTree.SANTA
import ru.arc.origin.OriginSantaGift.Result
import ru.arc.origin.OriginSantaGift.Status
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private val calendarDay = LocalDate.of(2026, 12, 27).toEpochDay()
private val giftClaimKey = NamespacedKey("arc", "origin_santa_gift_day")

private fun cookieDate(id: UUID): Long = (calendarDay..calendarDay + 365).first { day ->
    OriginSantaReward.draw(id, day, SANTA) == OriginSantaReward.GINGERBREAD
}

private val testId = UUID(224, 472)
private val giftDay = cookieDate(testId)

class OriginSantaGiftTest : StringSpec({
    "the gift date changes at midnight in Moscow" {
        OriginSantaGift.today(Instant.parse("2026-12-27T20:59:59.999Z")) shouldBe calendarDay
        OriginSantaGift.today(Instant.parse("2026-12-27T21:00:00Z")) shouldBe calendarDay + 1
    }

    "each tree samples the same pool without repeats, with at most one special per day" {
        val trees = OriginGiftTree.entries
        trees.map { it.slot }.sorted() shouldBe (0..5).toList()
        trees.map { it.claimKey }.distinct().size shouldBe 6
        SANTA.claimKey shouldBe giftClaimKey
        val totals = trees.associateWith { mutableMapOf<OriginSantaReward, Int>() }
        repeat(10_000) { offset ->
            val day = calendarDay + offset
            val prizes = trees.map { tree ->
                val prize = OriginSantaReward.draw(testId, day, tree)
                totals.getValue(tree).merge(prize, 1, Int::plus)
                prize
            }
            check(prizes.distinct().size == 6)
            check(prizes.count { it == OriginSantaReward.NIGHT_VISION || it == OriginSantaReward.FIREWORK } <= 1)
            val migrated = trees.map { OriginSantaReward.draw(testId, day, it, legacyCookie = true) }
            check(migrated.distinct().size == 6 && migrated[SANTA.slot] == OriginSantaReward.GINGERBREAD)
        }
        for (counts in totals.values) {
            counts.keys shouldBe OriginSantaReward.entries.toSet()
            for ((prize, count) in counts) {
                val expected = when (prize) {
                    OriginSantaReward.FIREWORK, OriginSantaReward.NIGHT_VISION -> 500
                    else -> 1125
                }
                (count in (expected - 150)..(expected + 150)) shouldBe true
            }
        }
    }

    "prizes have the assessed contents, vanilla supplies stack and special items are usable" {
        MockBukkitTestRuntime.open().use {
            val gifts = OriginSantaReward.entries.map(OriginSantaReward::create)
            gifts.associate { it.type to it.amount } shouldBe mapOf(
                Material.COOKIE to 3, Material.COOKED_BEEF to 2, Material.TORCH to 12, Material.ARROW to 12,
                Material.LADDER to 6, Material.GLASS to 8, Material.LANTERN to 2, Material.LEAD to 1,
                Material.POTION to 1, Material.FIREWORK_ROCKET to 2,
            )
            for (supply in gifts.filter { it.type !in setOf(Material.COOKIE, Material.POTION, Material.FIREWORK_ROCKET) }) {
                supply.isSimilar(ItemStack(supply.type)) shouldBe true
            }
            (gifts.single { it.type == Material.POTION }.itemMeta as PotionMeta).basePotionType shouldBe PotionType.NIGHT_VISION
            val fireworks = gifts.single { it.type == Material.FIREWORK_ROCKET }.itemMeta as FireworkMeta
            fireworks.power shouldBe 1
            fireworks.effects.single().type shouldBe FireworkEffect.Type.STAR
        }
    }

    "the old Santa record accounts for the cookie only at his tree and keeps five distinct gifts" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("LegacyCollector")
            val day = (calendarDay..calendarDay + 365).first {
                OriginSantaReward.draw(player.uniqueId, it, OriginGiftTree.PLAZA) == OriginSantaReward.GINGERBREAD
            }
            player.persistentDataContainer.set(giftClaimKey, PersistentDataType.LONG, day)
            OriginSantaGift.give(player, SANTA, day) shouldBe Result.Claimed
            for (tree in OriginGiftTree.entries.filter { it != SANTA }) {
                OriginSantaGift.status(player, tree, day) shouldBe Status.READY
                val prize = OriginSantaReward.draw(player.uniqueId, day, tree, legacyCookie = true)
                OriginSantaGift.give(player, tree, day) shouldBe Result.Given(prize)
                OriginSantaGift.give(player, tree, day) shouldBe Result.Claimed
            }
            val types = player.inventory.storageContents.filterNotNull().map { it.type }
            types.toSet().size shouldBe 5
            (Material.COOKIE in types) shouldBe false
            for (tree in OriginGiftTree.entries) OriginSantaGift.status(player, tree, day + 1) shouldBe Status.READY
        }
    }

    "a reconnected collector sees the same deal after visiting Santa and another player has independent claims" {
        MockBukkitTestRuntime.open().use { paper ->
            val data = paper.addPlayer("Before").persistentDataContainer
            val player = GiftInventory(data).player
            val day = (calendarDay..calendarDay + 365).first {
                OriginSantaReward.draw(testId, it, OriginGiftTree.PLAZA) == OriginSantaReward.GINGERBREAD
            }
            OriginSantaGift.give(player, SANTA, day) shouldBe Result.Given(OriginSantaReward.draw(testId, day, SANTA))
            val fresh = GiftInventory(data).player
            OriginSantaGift.status(fresh, SANTA, day) shouldBe Status.CLAIMED
            OriginSantaGift.give(fresh, SANTA, day) shouldBe Result.Claimed
            for (tree in OriginGiftTree.entries.reversed().filter { it != SANTA }) {
                OriginSantaGift.give(fresh, tree, day) shouldBe Result.Given(OriginSantaReward.draw(testId, day, tree))
                OriginSantaGift.status(fresh, tree, day) shouldBe Status.CLAIMED
            }
            val other = paper.addPlayer("Neighbour")
            for (tree in OriginGiftTree.entries) OriginSantaGift.status(other, tree, day) shouldBe Status.READY
        }
    }

    "reentrant clicks cannot overlap a delivery and a corrupt stage cannot block the other trees" {
        MockBukkitTestRuntime.open().use { paper ->
            val data = paper.addPlayer("Reentrant").persistentDataContainer
            data.set(giftClaimKey, PersistentDataType.STRING, "bad")
            val fixture = GiftInventory(data)
            val tree = OriginGiftTree.AUCTION_NORTH
            val adjacent = OriginGiftTree.AUCTION_SOUTH
            fixture.write = { slot, item ->
                OriginSantaGift.give(fixture.player, tree, giftDay) shouldBe Result.Unavailable
                OriginSantaGift.give(fixture.player, adjacent, giftDay) shouldBe Result.Unavailable
                fixture.contents[slot] = item
            }
            val prize = OriginSantaReward.draw(testId, giftDay, tree)
            OriginSantaGift.give(fixture.player, tree, giftDay) shouldBe Result.Given(prize)
            OriginSantaGift.give(fixture.player, tree, giftDay) shouldBe Result.Claimed
            fixture.contents.filterNotNull().single().amount shouldBe prize.amount
            OriginSantaGift.status(fixture.player, adjacent, giftDay) shouldBe Status.READY
            data.get(giftClaimKey, PersistentDataType.STRING) shouldBe "bad"
        }
    }

    "grant three decorated cookies once per date and allow the following date" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Collector")
            val giftDay = cookieDate(player.uniqueId)
            OriginSantaGift.status(player, SANTA, giftDay) shouldBe Status.READY
            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Given(OriginSantaReward.GINGERBREAD)
            val gift = player.inventory.storageContents.filterNotNull().single()
            gift.type shouldBe Material.COOKIE
            gift.amount shouldBe 3
            gift.itemMeta?.displayName() shouldBe
                Component.text("Пряник Санты", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false)
            gift.itemMeta?.lore() shouldBe listOf(
                Component.text("С корицей и мёдом", TextColor.color(0xFFF1CC)).decoration(TextDecoration.ITALIC, false)
            )
            player.persistentDataContainer.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay
            OriginSantaGift.status(player, SANTA, giftDay) shouldBe Status.CLAIMED
            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Claimed
            player.inventory.storageContents.filterNotNull().single().amount shouldBe 3

            OriginSantaGift.status(player, SANTA, giftDay + 1) shouldBe Status.READY
            val next = OriginSantaReward.draw(player.uniqueId, giftDay + 1, SANTA)
            OriginSantaGift.give(player, SANTA, giftDay + 1) shouldBe Result.Given(next)
            player.inventory.storageContents.filterNotNull().sumOf { it.amount } shouldBe 3 + next.amount
        }
    }

    "merge across compatible storage stacks and preserve vanilla cookies and equipment" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("StackCollector")
            val giftDay = cookieDate(player.uniqueId)
            val gift = OriginSantaReward.GINGERBREAD.create()
            val inventory = player.inventory
            val full = Array<ItemStack?>(inventory.storageContents.size) { ItemStack(Material.COBBLESTONE, 64) }
            full[0] = gift.clone().also { it.amount = 63 }
            full[1] = ItemStack(Material.COOKIE, 40)
            full[2] = gift.clone().also { it.amount = 62 }
            inventory.storageContents = full
            inventory.setItemInOffHand(gift.clone())
            inventory.setHelmet(ItemStack(Material.LEATHER_HELMET))

            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Given(OriginSantaReward.GINGERBREAD)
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
            val giftDay = cookieDate(player.uniqueId)
            val inventory = player.inventory
            val full = Array<ItemStack?>(inventory.storageContents.size) { ItemStack(Material.COBBLESTONE, 64) }
            full[0] = OriginSantaReward.GINGERBREAD.create().also { it.amount = 62 }
            inventory.storageContents = full
            player.persistentDataContainer.set(giftClaimKey, PersistentDataType.LONG, giftDay - 1)

            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Full
            inventory.storageContents.toList() shouldBe full.toList()
            player.persistentDataContainer.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay - 1
            OriginSantaGift.status(player, SANTA, giftDay) shouldBe Status.READY

            inventory.setItem(1, null)
            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Given(OriginSantaReward.GINGERBREAD)
            inventory.getItem(0)?.amount shouldBe 64
            inventory.getItem(1)?.amount shouldBe 1
            inventory.getItem(1)?.isSimilar(inventory.getItem(0)) shouldBe true
        }
    }

    "an inventory stack limit below three splits the gift across empty storage slots" {
        MockBukkitTestRuntime.open().use { paper ->
            val fixture = GiftInventory(paper.addPlayer("LowStackLimit").persistentDataContainer, stackLimit = 2)
            fixture.contents[0] = ItemStack(Material.STONE, 2)
            OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Given(OriginSantaReward.GINGERBREAD)
            fixture.contents.drop(1).filterNotNull().map { it.amount } shouldBe listOf(2, 1)
            fixture.writes shouldBe listOf(1, 2)
        }
    }

    "future and corrupt claim records deny delivery without changing the stored record" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("InvalidClaim")
            val data = player.persistentDataContainer
            data.set(giftClaimKey, PersistentDataType.LONG, giftDay + 1)
            OriginSantaGift.status(player, SANTA, giftDay) shouldBe Status.CLAIMED
            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Claimed
            data.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay + 1

            for (day in listOf(-1L, Long.MAX_VALUE)) {
                data.set(giftClaimKey, PersistentDataType.LONG, day)
                OriginSantaGift.status(player, SANTA, giftDay) shouldBe Status.UNAVAILABLE
                OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Unavailable
                data.get(giftClaimKey, PersistentDataType.LONG) shouldBe day
            }

            data.set(giftClaimKey, PersistentDataType.STRING, "bad")
            OriginSantaGift.status(player, SANTA, giftDay) shouldBe Status.UNAVAILABLE
            OriginSantaGift.give(player, SANTA, giftDay) shouldBe Result.Unavailable
            data.get(giftClaimKey, PersistentDataType.STRING) shouldBe "bad"
            player.inventory.storageContents.filterNotNull() shouldBe emptyList<ItemStack>()
        }
    }

    "a claim write error prevents any inventory write" {
        MockBukkitTestRuntime.open().use {
            val data = mockk<PersistentDataContainer>()
            every { data.has(giftClaimKey) } returns false
            every { data.set(NamespacedKey("arc", "origin_santa_draw_day"), PersistentDataType.LONG, giftDay) } returns Unit
            every { data.set(giftClaimKey, PersistentDataType.LONG, giftDay) } throws IllegalStateException("claim write failed")
            val fixture = GiftInventory(data)

            OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Unavailable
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

                OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Unavailable
                fixture.contents.filterNotNull() shouldBe emptyList<ItemStack>()
                fixture.writes shouldBe listOf(0, 1, 1, 0)
                data.get(giftClaimKey, PersistentDataType.LONG) shouldBe previous
                OriginSantaGift.status(fixture.player, SANTA, giftDay) shouldBe Status.READY
                OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Given(OriginSantaReward.GINGERBREAD)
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

            OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Unavailable
            fixture.contents.filterNotNull().sumOf { it.amount } shouldBe 2
            data.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay
            OriginSantaGift.status(fixture.player, SANTA, giftDay) shouldBe Status.CLAIMED
            OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Claimed
            fixture.writes shouldBe listOf(0, 1, 1, 0)
        }
    }

    "a restoration that cannot be read back retains the claim" {
        MockBukkitTestRuntime.open().use { paper ->
            val data = paper.addPlayer("BrokenReadback").persistentDataContainer
            val fixture = GiftInventory(data)
            every { fixture.inventory.getItem(any<Int>()) } throws IllegalStateException("inventory readback failed")

            OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Unavailable
            fixture.contents.filterNotNull() shouldBe emptyList<ItemStack>()
            fixture.writes shouldBe listOf(0, 0)
            data.get(giftClaimKey, PersistentDataType.LONG) shouldBe giftDay
            OriginSantaGift.give(fixture.player, SANTA, giftDay) shouldBe Result.Claimed
        }
    }
})

private class GiftInventory(data: PersistentDataContainer, stackLimit: Int = 64) {
    val contents = arrayOfNulls<ItemStack>(36)
    val writes = mutableListOf<Int>()
    var write: (Int, ItemStack?) -> Unit = { slot, item -> contents[slot] = item }
    val inventory = mockk<PlayerInventory>()
    val player = mockk<Player>()

    init {
        every { player.uniqueId } returns testId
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
