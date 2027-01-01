package ru.arc.origin

import io.papermc.paper.event.player.PlayerStopUsingItemEvent
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** A gesture reserves the hand, but only a native use and release can throw a sheet. */
internal class OriginPaperCharge(
    private val ready: (Player) -> Boolean,
    private val launch: (Player, ItemStack, OriginPaperFlight) -> Unit,
) : AutoCloseable {
    private class Draw(val player: Player, val slot: Int, val sheet: ItemStack) {
        var step = -1
        var waitingForUse = true
        var released: OriginPaperFlight? = null

        fun sameHand() = player.inventory.heldItemSlot == slot && player.inventory.itemInMainHand == sheet
    }

    private val draws = mutableMapOf<UUID, Draw>()
    private val aimHints = mutableSetOf<UUID>()

    operator fun contains(id: UUID) = id in draws

    fun begin(player: Player, item: ItemStack) {
        draws.putIfAbsent(player.uniqueId, Draw(player, player.inventory.heldItemSlot, item.clone()))
    }

    fun using(player: Player): Boolean {
        val draw = draws[player.uniqueId] ?: return false
        return draw.player === player && draw.released == null && draw.sameHand()
    }

    fun release(event: PlayerStopUsingItemEvent) {
        val player = event.player
        val draw = draws[player.uniqueId] ?: return
        if (draw.released != null || draw.player !== player) return
        if (event.ticksHeldFor < 0 || !player.hasActiveItem() || !draw.sameHand() || draw.sheet != event.item ||
            player.activeItemHand != EquipmentSlot.HAND || !ready(player)) {
            cancel(player.uniqueId)
            return
        }
        // Native release runs inside the active stack. Wait for use to finish and let a
        // same-tick slot change, inventory open or teleport abort without taking the sheet.
        draw.released = paperThrow(player, paperLaunchPower(event.ticksHeldFor))
    }

    fun tick(now: Long, report: (RuntimeException) -> Unit) {
        if (draws.isEmpty()) return
        for ((id, draw) in draws.toMap()) {
            if (draws[id] !== draw) continue
            try {
                advance(id, draw, now)
            } catch (failure: RuntimeException) {
                draws.remove(id, draw)
                report(failure)
            }
        }
    }

    private fun advance(id: UUID, draw: Draw, now: Long) {
        val player = draw.player
        if (!draw.sameHand() || !ready(player)) return cancel(id)
        val motion = draw.released
        if (motion != null) {
            draws.remove(id)
            aimHints.remove(id)
            if (draw.step >= 0) player.sendActionBar(Component.empty())
            launch(player, draw.sheet, motion)
            return
        }
        if (!player.hasActiveItem()) {
            if (draw.step >= 0) return cancel(id)
            // A block or entity interaction can precede use by a tick. If it fully
            // consumes the client click instead, explain once how to start a draw.
            if (draw.waitingForUse) draw.waitingForUse = false else {
                draws.remove(id)
                if (aimHints.add(id)) player.sendActionBar(paperHoldHint(player, aimAway = true))
            }
            return
        }
        if (player.activeItemHand != EquipmentSlot.HAND || player.activeItem != draw.sheet) return cancel(id)
        if (draw.step < 0) aimHints.remove(id)
        val held = player.activeItemUsedTime.coerceIn(0, PAPER_CHARGE_TICKS)
        val step = held * PAPER_CHARGE_STEPS / PAPER_CHARGE_TICKS
        if (draw.step != step || now % 20L == 0L) {
            draw.step = step
            player.sendActionBar(paperChargeHint(player, step))
        }
    }

    fun cancel(id: UUID) {
        aimHints.remove(id)
        val draw = draws.remove(id) ?: return
        val player = draw.player
        if (player.hasActiveItem() && player.activeItemHand == EquipmentSlot.HAND && isOriginPlane(player.activeItem)) {
            player.clearActiveItem()
        }
        if (draw.step >= 0 && player.isOnline) player.sendActionBar(Component.empty())
    }

    override fun close() {
        aimHints.clear()
        draws.keys.toList().forEach(::cancel)
    }
}
