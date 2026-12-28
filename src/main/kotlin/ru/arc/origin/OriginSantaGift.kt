package ru.arc.origin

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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException
import java.util.logging.Level
import java.util.logging.Logger

/** Call on the Spawn server's main thread. The claim is saved with the player's data. */
internal object OriginSantaGift {
    enum class Result { GIVEN, CLAIMED, FULL, UNAVAILABLE }

    private const val GIFT_AMOUNT = 3
    private val zone = ZoneId.of("Europe/Moscow")
    private val legalDays = 0L..LocalDate.MAX.toEpochDay()
    private val claimKey = NamespacedKey("arc", "origin_santa_gift_day")
    private val logger = Logger.getLogger(OriginSantaGift::class.java.name)

    private data class SlotChange(val slot: Int, val before: ItemStack?, val after: ItemStack)

    fun today(now: Instant = Instant.now()): Long = now.atZone(zone).toLocalDate().toEpochDay()

    fun claimed(player: Player, day: Long = today()): Boolean = try {
        day !in legalDays || lastClaim(player.persistentDataContainer)?.let { it >= day } == true
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: RuntimeException) {
        true
    }

    fun give(player: Player, day: Long = today()): Result {
        try {
            if (day !in legalDays) return Result.UNAVAILABLE
            val data = player.persistentDataContainer
            val previous = lastClaim(data)
            if (previous != null && previous >= day) return Result.CLAIMED

            val inventory = player.inventory
            val gift = createGift()
            val changes = planGift(inventory.storageContents, gift, minOf(inventory.maxStackSize, gift.maxStackSize))
                ?: return Result.FULL

            // Reserve the day before touching inventory so an uncertain delivery cannot replay.
            data.set(claimKey, PersistentDataType.LONG, day)
            var attempted = 0
            try {
                for (change in changes) {
                    attempted++
                    inventory.setItem(change.slot, change.after.clone())
                }
                check(changes.all { inventory.getItem(it.slot) == it.after }) { "Gift delivery was not confirmed" }
            } catch (failure: RuntimeException) {
                val restored = restoreInventory(inventory, changes, attempted, failure)
                val status = when {
                    !restored -> "inventory restoration unconfirmed, claim retained"
                    restoreClaim(data, previous, failure) -> "inventory and claim restored"
                    else -> "inventory restored, claim restoration unconfirmed"
                }
                if (failure is CancellationException) throw failure
                logger.log(Level.WARNING, "ORIGIN_SANTA_GIFT $status player=${player.uniqueId}", failure)
                return Result.UNAVAILABLE
            }
            return Result.GIVEN
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: RuntimeException) {
            logger.log(Level.WARNING, "ORIGIN_SANTA_GIFT request failed player=${player.uniqueId}", failure)
            return Result.UNAVAILABLE
        }
    }

    private fun restoreInventory(
        inventory: PlayerInventory,
        changes: List<SlotChange>,
        attempted: Int,
        failure: RuntimeException,
    ): Boolean {
        for (index in attempted - 1 downTo 0) {
            val change = changes[index]
            try {
                inventory.setItem(change.slot, change.before?.clone())
            } catch (restoreFailure: RuntimeException) {
                if (restoreFailure is CancellationException) throw restoreFailure
                if (restoreFailure !== failure) failure.addSuppressed(restoreFailure)
            }
        }
        return try {
            changes.all { change -> inventory.getItem(change.slot)?.takeUnless { it.type.isAir } == change.before }
        } catch (readFailure: RuntimeException) {
            if (readFailure is CancellationException) throw readFailure
            if (readFailure !== failure) failure.addSuppressed(readFailure)
            false
        }
    }

    private fun restoreClaim(data: PersistentDataContainer, previous: Long?, failure: RuntimeException): Boolean = try {
        if (previous == null) data.remove(claimKey) else data.set(claimKey, PersistentDataType.LONG, previous)
        lastClaim(data) == previous
    } catch (restoreFailure: RuntimeException) {
        if (restoreFailure is CancellationException) throw restoreFailure
        if (restoreFailure !== failure) failure.addSuppressed(restoreFailure)
        false
    }

    private fun lastClaim(data: PersistentDataContainer): Long? {
        if (!data.has(claimKey)) return null
        val day = checkNotNull(data.get(claimKey, PersistentDataType.LONG)) { "Missing Santa gift claim day" }
        check(day in legalDays) { "Invalid Santa gift claim day" }
        return day
    }

    private fun createGift(): ItemStack {
        val gift = ItemStack(Material.COOKIE, GIFT_AMOUNT)
        val name = Component.text("Пряник Санты", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false)
        val lore = Component.text("С корицей и мёдом", TextColor.color(0xFFF1CC)).decoration(TextDecoration.ITALIC, false)
        check(gift.editMeta { meta ->
            meta.displayName(name)
            meta.lore(listOf(lore))
        }) { "Could not set Santa gift metadata" }
        return gift
    }

    private fun planGift(storage: Array<ItemStack?>, gift: ItemStack, stackLimit: Int): List<SlotChange>? {
        check(stackLimit > 0) { "Invalid player inventory stack limit" }
        val changes = mutableListOf<SlotChange>()
        var remaining = gift.amount
        for ((slot, stack) in storage.withIndex()) {
            if (stack == null || stack.amount !in 1 until stackLimit || !stack.isSimilar(gift)) continue
            val added = minOf(remaining, stackLimit - stack.amount)
            val after = stack.clone().also { it.amount += added }
            changes += SlotChange(slot, stack.clone(), after)
            remaining -= added
            if (remaining == 0) return changes
        }
        for ((slot, stack) in storage.withIndex()) {
            if (stack != null && !stack.type.isAir) continue
            val added = minOf(remaining, stackLimit)
            val after = gift.clone().also { it.amount = added }
            changes += SlotChange(slot, null, after)
            remaining -= added
            if (remaining == 0) return changes
        }
        return null
    }
}
