package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.logging.Level
import java.util.logging.Logger

/** Call on the Spawn server's main thread. The claim is saved with the player's data. */
internal object OriginSantaGift {
    sealed interface Result {
        data class Given(val reward: OriginSantaReward) : Result
        data object Claimed : Result
        data object Full : Result
        data object Unavailable : Result
    }

    enum class Status { READY, CLAIMED, UNAVAILABLE }

    private val issuing = mutableSetOf<UUID>()
    private val zone = ZoneId.of("Europe/Moscow")
    private val legalDays = 0L..LocalDate.MAX.toEpochDay()
    // Keep writing the original stage key for older releases. This second date distinguishes the
    // new draw from a pre-upgrade cookie, even if Santa was the first stop after a restart.
    private val stageDraw = NamespacedKey("arc", "origin_santa_draw_day")
    private val logger = Logger.getLogger(OriginSantaGift::class.java.name)

    private data class SlotChange(val slot: Int, val before: ItemStack?, val after: ItemStack)

    fun today(now: Instant = Instant.now()): Long = now.atZone(zone).toLocalDate().toEpochDay()

    fun status(player: Player, tree: OriginGiftTree, day: Long = today()): Status = try {
        when {
            day !in legalDays -> Status.UNAVAILABLE
            (lastClaim(player.persistentDataContainer, tree.claimKey) ?: -1L) >= day -> Status.CLAIMED
            else -> Status.READY
        }
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: RuntimeException) {
        Status.UNAVAILABLE
    }

    fun give(player: Player, tree: OriginGiftTree, day: Long = today()): Result {
        if (!Bukkit.isPrimaryThread() || day !in legalDays) return Result.Unavailable
        val id = player.uniqueId
        if (!issuing.add(id)) return Result.Unavailable
        val claimKey = tree.claimKey
        try {
            val data = player.persistentDataContainer
            val previous = lastClaim(data, claimKey)
            if (previous != null && previous >= day) return Result.Claimed

            val inventory = player.inventory
            val legacyCookie = tree != OriginGiftTree.SANTA &&
                data.has(OriginGiftTree.SANTA.claimKey, PersistentDataType.LONG) &&
                data.get(OriginGiftTree.SANTA.claimKey, PersistentDataType.LONG) == day &&
                (!data.has(stageDraw, PersistentDataType.LONG) || data.get(stageDraw, PersistentDataType.LONG) != day)
            val reward = OriginSantaReward.draw(id, day, tree, legacyCookie)
            val gift = reward.create()
            val changes = planGift(inventory.storageContents, gift, minOf(inventory.maxStackSize, gift.maxStackSize))
                ?: return Result.Full

            // Reserve the tree before touching inventory so an uncertain delivery cannot replay.
            if (tree == OriginGiftTree.SANTA) data.set(stageDraw, PersistentDataType.LONG, day)
            data.set(claimKey, PersistentDataType.LONG, day)
            check(lastClaim(data, claimKey) == day) { "Gift reservation was not confirmed" }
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
                    restoreClaim(data, claimKey, previous, failure) -> "inventory and claim restored"
                    else -> "inventory restored, claim restoration unconfirmed"
                }
                if (failure is CancellationException) throw failure
                logger.log(Level.WARNING, "ORIGIN_SANTA_GIFT $status tree=${tree.id} player=$id", failure)
                return Result.Unavailable
            }
            return Result.Given(reward)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: RuntimeException) {
            logger.log(Level.WARNING, "ORIGIN_SANTA_GIFT request failed tree=${tree.id} player=$id", failure)
            return Result.Unavailable
        } finally {
            issuing.remove(id)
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

    private fun restoreClaim(
        data: PersistentDataContainer,
        claimKey: NamespacedKey,
        previous: Long?,
        failure: RuntimeException,
    ): Boolean = try {
        if (previous == null) data.remove(claimKey) else data.set(claimKey, PersistentDataType.LONG, previous)
        lastClaim(data, claimKey) == previous
    } catch (restoreFailure: RuntimeException) {
        if (restoreFailure is CancellationException) throw restoreFailure
        if (restoreFailure !== failure) failure.addSuppressed(restoreFailure)
        false
    }

    private fun lastClaim(data: PersistentDataContainer, claimKey: NamespacedKey): Long? {
        if (!data.has(claimKey)) return null
        val day = checkNotNull(data.get(claimKey, PersistentDataType.LONG)) { "Missing Santa gift claim day" }
        check(day in legalDays) { "Invalid Santa gift claim day" }
        return day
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
