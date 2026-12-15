package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import java.util.UUID

internal fun originBusyElsewhere(id: UUID): Boolean =
    OriginOddJobsModule.isWorking(id) || OriginDiningModule.isWaiterWorking(id) || OriginWorkshopGame.isWorking(id) ||
        OriginCharmsModule.isWorking(id) || OriginGuildModule.isWorking(id)

private fun shiftRewards(kind: OriginSideJobKind) =
    OriginSideJobRewards(
        policy = ArcOriginPlugin.instance.sideJobRewardPolicy,
        quests = ArcOriginPlugin.instance.questProgress,
        captureRecovery = { step -> ArcOriginPlugin.instance.capture({ true }, step) },
    ).also { it.recover(setOf(kind)) }

/** One receipt per delivered order. Practice has no quest progress or payout. */
internal class OriginCharmPay(
    private val rewards: OriginSideJobRewards = shiftRewards(OriginSideJobKind.CHARMS),
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val online: (UUID) -> Player? = Bukkit::getPlayer,
    private val cancel: (Player) -> Unit = { OriginCharmsModule.stop(it) },
    private val kind: OriginSideJobKind = OriginSideJobKind.CHARMS,
) : AutoCloseable {
    private class Shift(val id: UUID) {
        var day = -1L
        var left = 0
        var admitted = false
        var worked = false
    }

    private val shifts = mutableMapOf<UUID, Shift>()
    private val today get() = clock() / 86_400_000L
    val amount get() = rewards.amount

    fun training(id: UUID): Boolean = shifts[id]?.let { it.day == today && it.left == 0 } == true

    fun begin(player: Player, shiftId: UUID, ready: (paidOrdersLeft: Int) -> Unit, refused: () -> Unit) {
        val id = player.uniqueId
        val shift = Shift(shiftId)
        if (shifts.putIfAbsent(id, shift) != null) return refused()
        val token = tasks.token()
        fun reject() {
            if (shifts.remove(id, shift)) {
                player.sendMessage(Component.text("Не удалось проверить расчёт за смену. Подойди к мастеру чуть позже.", NamedTextColor.YELLOW))
                refused()
            }
        }
        fun checkBalance(recover: Boolean) {
            val requestedDay = today
            rewards.status(id).whenComplete { status, error -> tasks.runSync(token) {
                if (shifts[id] !== shift || shift.admitted) return@runSync
                val previous = status?.recoverableShiftId
                when {
                    error != null || status == null || !player.isOnline -> reject()
                    requestedDay != today -> checkBalance(recover)
                    previous != null && recover -> rewards.settle(id, previous) {
                        if (shifts[id] === shift && it.outcome in confirmed) checkBalance(false) else reject()
                    }
                    !status.available || status.unresolved -> reject()
                    else -> {
                        shift.admitted = true
                        shift.day = requestedDay
                        shift.left = status.remainingOrders
                        if (shift.left == 0) practice(id, shift)
                        ready(status.remainingOrders)
                    }
                }
            } }
        }
        tasks.runLater(160L) { if (!shift.admitted) reject() }
        checkBalance(true)
    }

    private fun practice(id: UUID, shift: Shift) {
        shift.left = 0
        online(id)?.sendMessage(Component.text("Дневной лимит подработок исчерпан. Дальше можно тренироваться без оплаты.", NamedTextColor.YELLOW))
    }

    fun completed(playerId: UUID, shiftId: UUID, caseId: UUID, done: (coins: Int) -> Unit) {
        val shift = shifts[playerId]?.takeIf { it.admitted && it.id == shiftId } ?: return
        if (shift.day != today) {
            shift.day = today
            shift.left = rewards.dailyLimit
        }
        if (shift.left == 0) return done(0)
        shift.worked = true
        fun submit(retry: Boolean) {
            rewards.credit(kind, playerId, shiftId, caseId, 100) { result ->
                if (shifts[playerId] !== shift) return@credit
                when (result.outcome) {
                    SideJobRewardOutcome.CREDITED -> {
                        if (--shift.left == 0) practice(playerId, shift)
                        done(amount)
                    }
                    SideJobRewardOutcome.DAILY_LIMIT -> {
                        practice(playerId, shift)
                        done(0)
                    }
                    SideJobRewardOutcome.RETRY if retry -> tasks.runLater(10L) {
                        if (shifts[playerId] === shift) submit(false)
                    }
                    else -> {
                        online(playerId)?.let {
                            it.sendMessage(Component.text("Расчёт за заказ задерживается. Смена остановлена.", NamedTextColor.YELLOW))
                            cancel(it)
                        }
                        finish(playerId, shiftId)
                    }
                }
            }
        }
        submit(true)
    }

    fun finish(playerId: UUID, shiftId: UUID) {
        val shift = shifts[playerId]?.takeIf { it.id == shiftId } ?: return
        shifts.remove(playerId)
        if (!shift.worked) return
        // settle waits for an in-flight credit, even when the player has already left the room.
        rewards.settle(playerId, shiftId) { result ->
            val total = result.earnings?.amount
            val player = online(playerId) ?: return@settle
            if (result.outcome !in confirmed) {
                player.sendMessage(Component.text("Выплата за смену пока не подтверждена.", NamedTextColor.YELLOW))
            } else if (total != null && result.outcome == SideJobRewardOutcome.PAID) {
                val venue = if (kind == OriginSideJobKind.GUILD) "Гильдия работ" else "Палата чар"
                player.sendMessage(Component.text("$venue · Получено +$total", NamedTextColor.GOLD)
                    .append(Component.text("💰", NamedTextColor.WHITE)))
            }
        }
    }

    override fun close() {
        shifts.toMap().forEach { (id, shift) -> finish(id, shift.id) }
        tasks.close()
        rewards.close()
    }

    companion object {
        fun forGuild() = OriginCharmPay(
            rewards = shiftRewards(OriginSideJobKind.GUILD),
            cancel = { OriginGuildModule.stop(it) },
            kind = OriginSideJobKind.GUILD,
        )

        private val confirmed = setOf(SideJobRewardOutcome.PAID, SideJobRewardOutcome.ALREADY_PAID)
    }
}
