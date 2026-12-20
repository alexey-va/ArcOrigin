package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.entity.Player
import ru.arc.core.TaskScheduler
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.origin.api.ArcOriginEconomy
import ru.arc.paper.player.PaperOfflinePlayerData
import ru.arc.redis.RedisOperations
import ru.ruscrafting.ranks.api.RankQuestApi
import ru.ruscrafting.ranks.storage.ExternalProgressResult
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.function.BooleanSupplier
import java.util.logging.Level
import java.util.logging.Logger

class OriginSideJobRewardsTest : StringSpec({
    "a guild delivery and an enchantment draw from the same UTC allowance" {
        SideJobRewardFixture(OriginSideJobRewardPolicy(dailyOrderLimit = 1)).use { f ->
            val actor = mockk<org.bukkit.entity.Player>(relaxed = true)
            every { actor.uniqueId } returns f.playerId
            every { actor.isOnline } returns true
            val amounts = mutableListOf<Int>()
            fun open(kind: OriginSideJobKind, shift: UUID, expected: Int): OriginCharmPay {
                val cash = OriginCharmPay(f.rewards, LifecycleTaskScope(f.scheduler), { f.now }, { null }, kind = kind)
                cash.begin(actor, shift, { it shouldBe expected }, { error("shift rejected") })
                f.scheduler.executeImmediate()
                cash.completed(f.playerId, shift, UUID.randomUUID(), amounts::add)
                return cash
            }
            val guild = open(OriginSideJobKind.GUILD, f.shiftId, 1)
            f.ackCredit()
            guild.finish(f.playerId, f.shiftId)
            f.finishPayment()
            f.record()!!.receipt!!.kind shouldBe OriginSideJobKind.GUILD
            val next = UUID.randomUUID()
            val charms = open(OriginSideJobKind.CHARMS, next, 0)
            charms.finish(f.playerId, next)
            amounts shouldBe listOf(20, 0)
            f.record()!!.count shouldBe 1
            f.amounts shouldBe listOf(20.0)
            guild.close()
            charms.close()
        }
    }

    "charm cases continue for free after the shared quota and resume across the UTC boundary" {
        SideJobRewardFixture(OriginSideJobRewardPolicy(dailyOrderLimit = 2)).use { f ->
            val actor = mockk<org.bukkit.entity.Player>(relaxed = true)
            every { actor.uniqueId } returns f.playerId
            every { actor.isOnline } returns true
            val cash = OriginCharmPay(f.rewards, LifecycleTaskScope(f.scheduler), { f.now }, { null })
            val amounts = mutableListOf<Int>()
            var left = -1
            cash.begin(actor, f.shiftId, { left = it }, { error("shift rejected") })
            f.scheduler.executeImmediate()
            left shouldBe 2
            repeat(2) {
                cash.completed(f.playerId, f.shiftId, UUID.randomUUID(), amounts::add)
                f.ackCredit()
            }
            cash.training(f.playerId) shouldBe true
            repeat(200) { cash.completed(f.playerId, f.shiftId, UUID.randomUUID(), amounts::add) }
            amounts shouldBe listOf(20, 20) + List(200) { 0 }
            f.record()!!.count shouldBe 2
            f.redis.writes.size shouldBe 0
            f.now += 86_400_000
            cash.training(f.playerId) shouldBe false
            cash.completed(f.playerId, f.shiftId, UUID.randomUUID(), amounts::add)
            f.ackCredit()
            amounts.last() shouldBe 20
            f.record()!!.count shouldBe 1
            f.amounts shouldBe emptyList()
            cash.finish(f.playerId, f.shiftId)
            cash.finish(f.playerId, f.shiftId)
            f.finishPayment()
            f.amounts shouldBe listOf(60.0)
            f.record()!!.receipt!!.kind shouldBe OriginSideJobKind.CHARMS
            cash.close()
        }
    }

    "yesterday's training status cannot disable a new paid UTC day while opening the shift" {
        SideJobRewardFixture(OriginSideJobRewardPolicy(dailyOrderLimit = 1)).use { f ->
            val actor = mockk<org.bukkit.entity.Player>(relaxed = true)
            every { actor.uniqueId } returns f.playerId
            every { actor.isOnline } returns true
            val cash = OriginCharmPay(f.rewards, LifecycleTaskScope(f.scheduler), { f.now }, { null })
            f.seed(SideJobRewardRecord(f.now / 86_400_000, 1, f.now, listOf(UUID.randomUUID().toString()), false))
            var left = -1
            cash.begin(actor, f.shiftId, { left = it }, { error("shift rejected") })
            f.now += 86_400_000
            f.scheduler.executeImmediate() // deliver the previous day's status
            f.scheduler.executeImmediate() // deliver the refreshed status
            left shouldBe 1
            cash.training(f.playerId) shouldBe false
            cash.completed(f.playerId, f.shiftId, UUID.randomUUID()) { it shouldBe 20 }
            f.ackCredit()
            cash.finish(f.playerId, f.shiftId)
            f.finishPayment()
            f.amounts shouldBe listOf(20.0)
            cash.close()
        }
    }

    "station recovery leaves a live charm shift alone and its own recovery settles it once" {
        SideJobRewardFixture().use { f ->
            f.rewards.credit(OriginSideJobKind.CHARMS, f.playerId, f.shiftId, UUID.randomUUID(), 100, f.results::add)
            f.ackCredit()
            f.owner().use { peer ->
                peer.recover(OriginOddJobKind.entries.map { it.rewardKind }.toSet())
                repeat(3) { f.scheduler.executeImmediate() }
                f.redis.writes.size shouldBe 0
                f.record()!!.earnings!!.kind shouldBe OriginSideJobKind.CHARMS
                peer.recover(setOf(OriginSideJobKind.CHARMS))
                repeat(3) { f.scheduler.executeImmediate() }
                f.finishPayment()
                f.amounts shouldBe listOf(20.0)
            }
        }
    }

    "leaving the hall while a sealed case is saving cannot lose or duplicate its pay" {
        SideJobRewardFixture().use { f ->
            val actor = mockk<org.bukkit.entity.Player>(relaxed = true)
            every { actor.uniqueId } returns f.playerId
            every { actor.isOnline } returns true
            val cash = OriginCharmPay(f.rewards, LifecycleTaskScope(f.scheduler), { f.now }, { null })
            cash.begin(actor, f.shiftId, {}, { error("shift rejected") })
            f.scheduler.executeImmediate()
            val caseId = UUID.randomUUID()
            cash.completed(f.playerId, f.shiftId, caseId) { error("retired screen must not advance") }
            cash.finish(f.playerId, f.shiftId)
            cash.completed(f.playerId, f.shiftId, caseId) { error("stale case") }
            f.ackCredit()
            f.finishPayment()
            f.amounts shouldBe listOf(20.0)
            f.record()!!.receipt!!.orders shouldBe listOf(caseId.toString())
            cash.close()
        }
    }

    "completed mountyard orders freeze twenty or fifty once and settle the full earned amount" {
        for (variant in OriginOddJobVariant.entries.filter { it.kind == OriginOddJobKind.MOUNTYARD }) SideJobRewardFixture().use { f ->
            val order = UUID.randomUUID()
            val amount = if (variant.isYardPreparation()) 50L else 20L
            f.mountyard(variant, order); f.ackCredit()
            f.mountyard(variant, order); f.scheduler.executeImmediate()
            f.record()!!.count shouldBe 1
            f.record()!!.earnings!!.orders shouldBe listOf(order.toString())
            f.record()!!.earnings!!.amount shouldBe amount
            f.amounts shouldBe emptyList()
            f.settle(); f.finishPayment()
            f.amounts shouldBe listOf(amount.toDouble())
            f.settle(); f.scheduler.executeImmediate()
            f.amounts shouldBe listOf(amount.toDouble())
        }
    }
    "completed mixed-rate orders share one hundred quota slots and preserve the frozen total" {
        SideJobRewardFixture().use { f ->
            repeat(100) { index ->
                f.mountyard(if (index % 2 == 0) OriginOddJobVariant.YARD_SADDLE else OriginOddJobVariant.YARD_RATIONS)
                f.ackCredit()
            }
            f.mountyard(OriginOddJobVariant.YARD_LESSON); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.DAILY_LIMIT
            f.record()!!.count shouldBe 100
            f.record()!!.earnings!!.amount shouldBe 3500L
            f.rewards.status(f.playerId, f.shiftId).join().remainingOrders shouldBe 0
            f.settle(); f.finishPayment()
            f.amounts shouldBe listOf(3500.0)
            f.rewards.credit(OriginSideJobKind.FORGE, f.playerId, UUID.randomUUID(), UUID.randomUUID(), 100, f.results::add)
            f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.DAILY_LIMIT
        }
    }
    "lost fifty-coin acknowledgement retries the same completed order without increasing its frozen total" {
        SideJobRewardFixture().use { f ->
            val order = UUID.randomUUID()
            f.mountyard(OriginOddJobVariant.YARD_SADDLE, order)
            f.redis.failWrite(applyFirst = true); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.RETRY
            f.mountyard(OriginOddJobVariant.YARD_SADDLE, order); f.scheduler.executeImmediate()
            f.record()!!.count shouldBe 1
            f.record()!!.earnings!!.amount shouldBe 50L
            f.settle(); f.finishPayment()
            f.amounts shouldBe listOf(50.0)
        }
    }
    "saddling credit rejects a variant belonging to another job before touching storage" {
        SideJobRewardFixture().use { f ->
            shouldThrowAny { f.mountyard(OriginOddJobVariant.FORGE_NEW) }
            shouldThrowAny { f.mountyard(OriginOddJobVariant.AUCTION_DISPATCH) }
            f.record() shouldBe null
            f.redis.writes.isEmpty() shouldBe true
            f.results shouldBe emptyList()
        }
    }
    "historical physical-action receipts retain twenty coins each without advancing whole-order quests" {
        SideJobRewardFixture().use { f ->
            val unit = UUID.randomUUID()
            f.workUnit(unit); f.ackCredit()
            f.workUnit(unit); f.scheduler.executeImmediate()
            f.workUnit(); f.ackCredit()
            f.record()!!.count shouldBe 2
            f.record()!!.earnings!!.amount shouldBe 40L
            f.questEvents shouldBe emptyList()
            f.amounts shouldBe emptyList()
            val order = UUID.randomUUID()
            f.rewards.orderCompleted(OriginSideJobKind.MOUNTYARD, f.playerId, order)
            f.questEvents shouldBe listOf("$order:${f.playerId}" to "sidejob.complete:mountyard")
            f.settle(); f.finishPayment()
            f.amounts shouldBe listOf(40.0)
        }
    }
    "settlement retries a lost physical-action acknowledgement without emitting an order quest" {
        SideJobRewardFixture().use { f ->
            f.workUnit(); f.redis.failWrite(applyFirst = true); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.RETRY
            f.settle(); f.scheduler.executeImmediate(); f.finishPayment()
            f.amounts shouldBe listOf(20.0)
            f.questEvents shouldBe emptyList()
        }
    }
    "stable action credits share the existing hundred-receipt daily quota with other jobs" {
        SideJobRewardFixture().use { f ->
            repeat(100) { f.workUnit(); f.ackCredit() }
            f.workUnit(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.DAILY_LIMIT
            f.record()!!.count shouldBe 100
            f.record()!!.earnings!!.amount shouldBe 2_000L
            f.questEvents shouldBe emptyList()
        }
    }
    "quest credit follows the durable completed order and quota rejection produces no quest event" {
        SideJobRewardFixture(OriginSideJobRewardPolicy(dailyOrderLimit = 1)).use { f ->
            val id = UUID.randomUUID()
            f.credit(id)
            f.questEvents shouldBe emptyList()
            f.ackCredit()
            f.questEvents shouldBe listOf("$id:${f.playerId}" to "sidejob.complete:forge")
            f.credit()
            f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.DAILY_LIMIT
            f.questEvents.size shouldBe 1
        }
    }
    "terminal drain waits for every already earned chained write after close" {
        SideJobRewardFixture().use { f ->
            f.credit()
            f.credit()
            f.rewards.close()
            val drain = f.rewards.durableDrain()
            drain.isDone shouldBe false
            f.redis.completeWrite()
            drain.isDone shouldBe false
            f.redis.completeWrite()
            drain.isDone shouldBe true
            drain.join()
            f.record()!!.earnings!!.orders.size shouldBe 2
            f.amounts shouldBe emptyList()
        }
    }

    "legacy receipts decode without optional fields and unsafe coercions still fail closed" {
        val codec = sideJobRewardCodec()
        val raw = """{"day":20000,"count":1,"nextAt":1728000020000,"requests":["00000000-0000-4000-8000-000000000001"],"pending":true}"""
        codec.encode(codec.decode(raw)) shouldBe raw
        for (bad in listOf("null", "\"1\"", "1.5", "1e3", "-1", "0", "4294967297"))
            shouldThrowAny { codec.decode(raw.replace("\"count\":1", "\"count\":$bad")) }
        shouldThrowAny { codec.decode(raw.dropLast(1) + ",\"unknown\":true}") }
        shouldThrowAny { codec.decode(raw + "{}") }
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit()
            val record = f.record()!!
            codec.decode(codec.encode(record)) shouldBe record
            shouldThrowAny { codec.decode(codec.encode(record).replace("\"amount\":20", "\"amount\":\"20\"")) }
            shouldThrowAny { codec.encode(record.copy(earnings = record.earnings!!.copy(orders = record.earnings.orders + record.earnings.orders))) }
        }
    }

    "completed orders accrue immediately and finish deposits one total only after both durable barriers" {
        SideJobRewardFixture().use { f ->
            repeat(3) { f.credit(); f.ackCredit() }
            f.amounts shouldBe emptyList()
            f.record()!!.earnings!!.amount shouldBe 60L
            f.record()!!.count shouldBe 3
            f.rewards.status(f.playerId, f.shiftId).join().unresolved shouldBe false
            f.settle()
            f.amounts shouldBe emptyList()
            f.redis.completeWrite()
            f.amounts shouldBe emptyList()
            f.scheduler.executeImmediate()
            f.amounts shouldBe listOf(60.0)
            f.results.last().outcome shouldBe SideJobRewardOutcome.CREDITED
            f.record()!!.pending shouldBe true
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.PAID
            f.record()!!.pending shouldBe false
            f.record()!!.earnings shouldBe null
            f.settle(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.ALREADY_PAID
            f.amounts shouldBe listOf(60.0)
        }
    }

    "duplicate credits and lost credit acknowledgements never add a second order" {
        SideJobRewardFixture().use { f ->
            val id = UUID.randomUUID()
            f.credit(id); f.redis.failWrite(applyFirst = true); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.RETRY
            f.credit(id); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.CREDITED
            f.record()!!.count shouldBe 1
            f.record()!!.earnings!!.amount shouldBe 20L
            f.amounts shouldBe emptyList()
        }
    }

    "two completed orders submitted before close survive delayed CAS and recover as one payout" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit()
            f.results.clear()
            f.credit(); f.rewards.close()
            f.owner().use { fresh ->
                fresh.recover(setOf(OriginSideJobKind.FORGE)); f.scheduler.executeImmediate()
                f.amounts shouldBe emptyList()
                f.redis.writes.size shouldBe 1 // Only the old owner's second credit.
                f.redis.completeWrite(); f.scheduler.executeImmediate()
                f.record()!!.earnings!!.orders.size shouldBe 2
                f.results shouldBe emptyList()
                f.finishPayment()
                f.amounts shouldBe listOf(40.0)
            }
        }
    }

    "failed old-lifecycle credit is retained and retried at its frozen rate before recovery pays" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); f.credit(); f.rewards.close()
            f.owner(policy = OriginSideJobRewardPolicy(100, 35)).use { fresh ->
                fresh.recover(setOf(OriginSideJobKind.FORGE)); f.scheduler.executeImmediate()
                f.redis.failWrite(applyFirst = false); f.scheduler.executeImmediate()
                f.amounts shouldBe emptyList()
                f.redis.completeWrite(); f.scheduler.executeImmediate() // Retry the immutable 20-coin intent.
                f.record()!!.earnings!!.amount shouldBe 40L
                f.finishPayment()
                f.amounts shouldBe listOf(40.0)
            }
        }
    }

    "failed saddling credit survives reload at fifty when the new policy uses another rate" {
        SideJobRewardFixture().use { f ->
            f.mountyard(OriginOddJobVariant.YARD_GROOM); f.ackCredit()
            f.mountyard(OriginOddJobVariant.YARD_LESSON); f.rewards.close()
            f.owner(policy = OriginSideJobRewardPolicy(100, 20, 75)).use { fresh ->
                fresh.recover(setOf(OriginSideJobKind.MOUNTYARD)); f.scheduler.executeImmediate()
                f.redis.failWrite(applyFirst = false); f.scheduler.executeImmediate()
                f.amounts shouldBe emptyList()
                f.redis.completeWrite(); f.scheduler.executeImmediate()
                f.record()!!.earnings!!.amount shouldBe 100L
                f.finishPayment()
                f.amounts shouldBe listOf(100.0)
            }
        }
    }

    "fresh recovery waits for a known pre-call rollback and then pays the unclaimed balance" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); f.settle()
            f.redis.completeWrite() // Pending durable, server dispatch still queued.
            f.rewards.close()
            f.owner().use { fresh ->
                fresh.recover(setOf(OriginSideJobKind.FORGE)); f.scheduler.executeImmediate()
                f.amounts shouldBe emptyList()
                f.redis.completeWrite(); f.scheduler.executeImmediate() // Old lifecycle releases its unused claim.
                f.finishPayment()
                f.amounts shouldBe listOf(20.0)
            }
        }
    }

    "shared quota counts earned orders and cash-out on another UTC day does not charge them again" {
        SideJobRewardFixture(policy = OriginSideJobRewardPolicy(dailyOrderLimit = 1)).use { f ->
            f.credit(); f.ackCredit()
            f.credit(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.DAILY_LIMIT
            f.now += 86_400_000
            f.credit(); f.ackCredit()
            f.record()!!.count shouldBe 1
            f.record()!!.earnings!!.orders.size shouldBe 2
            val day = f.record()!!.day
            f.now += 86_400_000
            f.settle(); f.finishPayment()
            f.record()!!.day shouldBe day
            f.rewards.status(f.playerId).join().remainingOrders shouldBe 1
            f.amounts shouldBe listOf(40.0)
        }
    }

    "new rate does not reprice saved earnings or reset an existing daily quota" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); f.rewards.close()
            f.owner(policy = OriginSideJobRewardPolicy(100, 35)).use { fresh ->
                fresh.credit(OriginSideJobKind.FORGE, f.playerId, f.shiftId, UUID.randomUUID(), 90, f.results::add)
                f.ackCredit()
                f.record()!!.earnings!!.amount shouldBe 55L
                fresh.settle(f.playerId, f.shiftId, f.results::add); f.finishPayment()
                f.amounts shouldBe listOf(55.0)
                fresh.status(f.playerId).join().remainingOrders shouldBe 98
            }
        }
    }

    "legacy pending claims block every job after rollover and are never recovered as unclaimed money" {
        for (kind in OriginSideJobKind.entries) SideJobRewardFixture().use { f ->
            val original = SideJobRewardRecord(f.now / 86_400_000, 1, f.now + 20_000,
                listOf(UUID.randomUUID().toString()), true)
            f.seed(original); f.now += 86_400_000
            f.rewards.credit(kind, f.playerId, f.shiftId, UUID.randomUUID(), 100, f.results::add)
            f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNCONFIRMED
            f.rewards.recover(OriginSideJobKind.entries.toSet()); f.scheduler.executeImmediate()
            f.record() shouldBe original
            f.amounts shouldBe emptyList()
        }
    }

    "provider false or failure during an attempted deposit retains exact earnings and blocks replay" {
        for (failure in listOf(null, IllegalStateException("provider failure"), NoSuchMethodError("provider linkage"))) SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); f.providerAccepts = false; f.providerFailure = failure
            f.settle(); f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNCONFIRMED
            val pending = f.record()!!
            pending.pending shouldBe true
            pending.earnings!!.amount shouldBe 20L
            f.rewards.close(); f.now += 86_400_000
            f.owner().use { fresh ->
                fresh.recover(OriginSideJobKind.entries.toSet()); f.scheduler.executeImmediate()
                fresh.settle(f.playerId, f.shiftId, f.results::add); f.scheduler.executeImmediate()
                f.record() shouldBe pending
                f.amounts shouldBe listOf(20.0)
            }
        }
    }

    "lost settlement acknowledgement never reports success or replays the provider" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); f.settle()
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.redis.failWrite(applyFirst = false); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNCONFIRMED
            f.settle(); f.scheduler.executeImmediate()
            f.amounts shouldBe listOf(20.0)
            f.record()!!.pending shouldBe true
        }
    }

    "pre-provider close restores unclaimed earnings and late successful confirmation survives close" {
        for (afterProvider in listOf(false, true)) SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); val earned = f.record()
            f.settle()
            if (afterProvider) { f.redis.completeWrite(); f.scheduler.executeImmediate() }
            f.rewards.close()
            f.redis.completeWrite()
            if (!afterProvider) f.redis.completeWrite()
            f.scheduler.executeImmediate()
            if (afterProvider) {
                f.record()!!.pending shouldBe false
                f.record()!!.receipt!!.amount shouldBe 20L
                f.amounts shouldBe listOf(20.0)
            } else {
                f.record() shouldBe earned
                f.amounts shouldBe emptyList()
            }
        }
    }

    "competing cashiers cannot double-pay and recovery ignores another module's active kind" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit()
            f.owner().use { peer ->
                peer.recover(setOf(OriginSideJobKind.WAITER)); f.scheduler.executeImmediate()
                f.redis.writes.size shouldBe 0
                f.settle(); peer.settle(f.playerId, f.shiftId, f.results::add)
                f.finishPayment()
                f.scheduler.tick(2) // The waiting cashier resumes, then delivers its read-only receipt.
                f.amounts shouldBe listOf(20.0)
                f.results.count { it.outcome == SideJobRewardOutcome.PAID } shouldBe 1
                f.results.count { it.outcome == SideJobRewardOutcome.ALREADY_PAID } shouldBe 1
            }
        }
    }

    "stale recovery of A and a cancelled admission reading live B cannot cash out B" {
        for (viaStatus in listOf(false, true)) SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit()
            if (viaStatus) {
                f.redis.holdReads = true
                f.rewards.status(f.playerId)
                f.redis.holdReads = false
            } else {
                f.redis.holdMaps = true
                f.rewards.recover(setOf(OriginSideJobKind.FORGE))
                f.redis.holdMaps = false
            }
            f.settle(); f.finishPayment()
            val newShift = UUID.randomUUID()
            f.rewards.credit(OriginSideJobKind.AUCTION, f.playerId, newShift, UUID.randomUUID(), 100, f.results::add)
            f.ackCredit()
            if (viaStatus) f.redis.completeRead() else f.redis.completeMap()
            f.scheduler.executeImmediate()
            f.amounts shouldBe listOf(20.0)
            f.record()!!.earnings!!.id shouldBe newShift.toString()
            f.record()!!.earnings!!.kind shouldBe OriginSideJobKind.AUCTION
            f.redis.writes.size shouldBe 0
        }
    }

    "provider unavailable before deposit releases claim but preserves full earned balance" {
        SideJobRewardFixture().use { f ->
            f.credit(); f.ackCredit(); val earned = f.record()
            f.providerAvailable = false; f.settle(); f.finishPayment()
            f.record() shouldBe earned
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNAVAILABLE
            f.amounts shouldBe emptyList()
        }
    }

    "settlement keeps the confirmed online name after the player leaves during reservation" {
        SideJobRewardFixture().use { f ->
            f.providerRequiresName = true
            f.onlineName = "HarvestNick"
            f.credit(); f.ackCredit(); f.settle()
            f.redis.completeWrite()
            f.record()!!.pending shouldBe true
            f.onlineName = null
            f.scheduler.executeImmediate()
            f.offlineReads.size shouldBe 0
            f.preparedNames shouldBe listOf("HarvestNick")
            f.amounts shouldBe listOf(20.0)
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.PAID
            f.reasons shouldBe listOf("arc-forge-job:${f.shiftId}")
        }
    }

    "cold recovery reads the saved name off the server thread and pays exactly once" {
        SideJobRewardFixture().use { f ->
            f.providerRequiresName = true
            f.onlineName = null
            f.credit(); f.ackCredit()
            f.rewards.close()
            f.owner().use { fresh ->
                fresh.recover(setOf(OriginSideJobKind.FORGE))
                repeat(3) { f.scheduler.executeImmediate() }
                f.redis.completeWrite(); f.scheduler.executeImmediate()
                f.record()!!.pending shouldBe true
                f.preparedNames shouldBe emptyList()
                f.saveOfflineName("SavedNick")
                f.finishOfflineRead()
                f.preparedNames shouldBe emptyList()
                f.scheduler.executeImmediate()
                f.preparedNames shouldBe listOf("SavedNick")
                f.amounts shouldBe listOf(20.0)
                f.redis.completeWrite(); f.scheduler.executeImmediate()
                f.record()!!.receipt!!.id shouldBe f.shiftId.toString()
                fresh.recover(setOf(OriginSideJobKind.FORGE))
                repeat(3) { f.scheduler.executeImmediate() }
                f.amounts shouldBe listOf(20.0)
                f.redis.writes.size shouldBe 0
            }
        }
    }

    "a provider that cannot verify the account name leaves earnings available for another attempt" {
        SideJobRewardFixture().use { f ->
            f.providerRequiresName = true
            f.onlineName = null
            f.credit(); f.ackCredit(); f.settle()
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.finishOfflineRead()
            f.scheduler.executeImmediate()
            f.preparedNames shouldBe listOf(null)
            f.amounts shouldBe emptyList()
            f.redis.completeWrite()
            f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNAVAILABLE
            f.record()!!.pending shouldBe false
            f.record()!!.earnings!!.amount shouldBe 20L
            f.onlineName = "ReturnedNick"
            f.settle(); f.finishPayment()
            f.results.last().outcome shouldBe SideJobRewardOutcome.PAID
            f.preparedNames shouldBe listOf(null, "ReturnedNick")
            f.amounts shouldBe listOf(20.0)
        }
    }

    "a failed offline read releases the known unused claim without consulting the economy" {
        SideJobRewardFixture().use { f ->
            f.onlineName = null
            Files.writeString(f.playerDataFile, "not a player data file")
            f.credit(); f.ackCredit(); f.settle()
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.finishOfflineRead()
            f.scheduler.executeImmediate()
            f.preparedNames shouldBe emptyList()
            f.amounts shouldBe emptyList()
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNAVAILABLE
            f.record()!!.pending shouldBe false
            f.record()!!.earnings!!.amount shouldBe 20L
        }
    }

    "closing while the offline name read is queued releases the claim and fences the late result" {
        SideJobRewardFixture().use { f ->
            f.onlineName = null
            f.saveOfflineName("SavedNick")
            f.credit(); f.ackCredit(); f.settle()
            f.redis.completeWrite(); f.scheduler.executeImmediate()
            f.record()!!.pending shouldBe true
            f.rewards.close()
            f.finishOfflineRead()
            f.scheduler.executeImmediate()
            f.preparedNames shouldBe emptyList()
            f.redis.completeWrite()
            f.record()!!.pending shouldBe false
            f.record()!!.earnings!!.amount shouldBe 20L
            f.rewards.durableDrain().isDone shouldBe true
        }
    }

    "a provider that only implements the old deposit cannot attempt a payout" {
        SideJobRewardFixture().use { f ->
            f.legacyProviderEnabled = true
            f.credit(); f.ackCredit(); f.settle(); f.finishPayment()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNAVAILABLE
            f.amounts shouldBe emptyList()
            f.record()!!.pending shouldBe false
            f.record()!!.earnings!!.amount shouldBe 20L
            f.legacyProviderEnabled = false
            f.settle(); f.finishPayment()
            f.results.last().outcome shouldBe SideJobRewardOutcome.PAID
            f.amounts shouldBe listOf(20.0)
        }
    }

    "a host with the old API releases the claim before a deposit could run" {
        SideJobRewardFixture().use { f ->
            f.preparationFailure = NoSuchMethodError("prepareDefaultCurrencyDeposit")
            f.credit(); f.ackCredit(); f.settle(); f.finishPayment()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNAVAILABLE
            f.record()!!.pending shouldBe false
            f.amounts shouldBe emptyList()
            f.preparationFailure = null
            f.settle(); f.finishPayment()
            f.results.last().outcome shouldBe SideJobRewardOutcome.PAID
            f.amounts shouldBe listOf(20.0)
        }
    }

    "delayed reads are nonblocking and corrupted storage never becomes an empty balance" {
        SideJobRewardFixture().use { f ->
            f.redis.holdReads = true
            f.credit()
            f.results shouldBe emptyList()
            f.amounts shouldBe emptyList()
            f.redis.holdReads = false; f.redis.completeRead(); f.ackCredit()
            f.redis.values[f.playerId.toString()] = "{}"
            f.rewards.status(f.playerId).join().available shouldBe false
            f.settle(); f.scheduler.executeImmediate()
            f.results.last().outcome shouldBe SideJobRewardOutcome.UNCONFIRMED
            f.amounts shouldBe emptyList()
        }
    }
})

private class SideJobRewardFixture(val policy: OriginSideJobRewardPolicy = OriginSideJobRewardPolicy()) : AutoCloseable {
    val playerId = UUID.randomUUID()
    val shiftId = UUID.randomUUID()
    val serverThread = Thread.currentThread()
    val scheduler = TestTaskScheduler()
    val redis = ControlledSideJobRedis()
    var now = 1_792_108_800_000L
    var providerAvailable = true
    var providerAccepts = true
    var providerFailure: Throwable? = null
    var preparationFailure: LinkageError? = null
    var providerRequiresName = false
    var legacyProviderEnabled = false
    var onlineName: String? = "Cashier"
    val offlineReads = ConcurrentLinkedQueue<Runnable>()
    private val playerDataDirectory = lazy { Files.createTempDirectory("side-job-playerdata") }
    val playerDataFile get() = playerDataDirectory.value.resolve("$playerId.dat")
    val results = mutableListOf<SideJobRewardResult>()
    val amounts = mutableListOf<Double>()
    val reasons = mutableListOf<String>()
    val preparedNames = mutableListOf<String?>()
    val questEvents = mutableListOf<Pair<String, String>>()
    private val legacyProvider = object : ArcOriginEconomy {
        override fun isAvailable(): Boolean {
            Thread.currentThread() shouldBe serverThread
            return providerAvailable
        }

        override fun has(player: Player, amount: Double) = error("Unexpected balance check")
        override fun withdraw(player: Player, amount: Double) = error("Unexpected withdrawal")

        override fun depositDefaultCurrency(playerId: UUID, amount: Double, reason: String): Boolean {
            Thread.currentThread() shouldBe serverThread
            playerId shouldBe this@SideJobRewardFixture.playerId
            amounts += amount
            reasons += reason
            providerFailure?.let { throw it }
            return providerAccepts
        }
    }
    private val provider = object : ArcOriginEconomy by legacyProvider {
        override fun prepareDefaultCurrencyDeposit(
            playerId: UUID, lastKnownName: String?, amount: Double, reason: String,
        ): BooleanSupplier? {
            Thread.currentThread() shouldBe serverThread
            preparedNames += lastKnownName
            preparationFailure?.let { throw it }
            return if (providerRequiresName && lastKnownName == null) null
            else BooleanSupplier { depositDefaultCurrency(playerId, amount, reason) }
        }
    }
    val rewards = owner(policy = policy)
    fun owner(taskScheduler: TaskScheduler = scheduler, policy: OriginSideJobRewardPolicy = OriginSideJobRewardPolicy()) = OriginSideJobRewards(
        redis, { if (legacyProviderEnabled) legacyProvider else provider }, taskScheduler, { now },
        Logger.getAnonymousLogger().also { it.level = Level.OFF }, policy,
        quests = OriginQuestProgress(LifecycleTaskScope(taskScheduler), { RankQuestApi { _, event, _, objective, _ ->
            questEvents += event to objective
            CompletableFuture.completedFuture(ExternalProgressResult.APPLIED)
        } }, Logger.getAnonymousLogger()),
        onlineName = {
            Thread.currentThread() shouldBe serverThread
            it shouldBe playerId
            onlineName
        },
        captureOfflineData = {
            Thread.currentThread() shouldBe serverThread
            PaperOfflinePlayerData(playerDataDirectory.value)
        },
        playerDataExecutor = Executor { offlineReads.add(it) },
    )
    fun credit(requestId: UUID = UUID.randomUUID()) = rewards.credit(OriginSideJobKind.FORGE, playerId, shiftId, requestId, 80, results::add)
    fun mountyard(variant: OriginOddJobVariant, requestId: UUID = UUID.randomUUID()) =
        rewards.creditMountyardOrder(variant, playerId, shiftId, requestId, 80, results::add)
    fun workUnit(requestId: UUID = UUID.randomUUID()) = rewards.creditWorkUnit(OriginSideJobKind.MOUNTYARD, playerId, shiftId, requestId, 80, results::add)
    fun settle() = rewards.settle(playerId, shiftId, results::add)
    fun ackCredit() { redis.completeWrite(); scheduler.executeImmediate() }
    fun finishPayment() { redis.completeWrite(); scheduler.executeImmediate(); redis.completeWrite(); scheduler.executeImmediate() }
    fun finishOfflineRead() { Thread.ofVirtual().start(requireNotNull(offlineReads.poll())).join() }
    fun saveOfflineName(name: String) {
        val data = CompoundBinaryTag.builder()
            .put("bukkit", CompoundBinaryTag.builder().putString("lastKnownName", name).build())
            .build()
        BinaryTagIO.writer().write(data, playerDataFile, BinaryTagIO.Compression.GZIP)
    }
    fun seed(record: SideJobRewardRecord) { redis.values[playerId.toString()] = sideJobRewardCodec().encode(record) }
    fun record(): SideJobRewardRecord? = redis.values[playerId.toString()]?.let(sideJobRewardCodec()::decode)
    override fun close() {
        rewards.close()
        if (playerDataDirectory.isInitialized()) playerDataDirectory.value.toFile().deleteRecursively()
    }
}

/** Controllable acknowledgements exercise the real shared CAS updater and codec. */
private class ControlledSideJobRedis : RedisOperations by mockk(relaxed = true) {
    data class Write(val field: String, val before: String?, val after: String?, val future: CompletableFuture<Boolean>)
    val values = ConcurrentHashMap<String, String>()
    val writes = ConcurrentLinkedQueue<Write>()
    private val reads = ConcurrentLinkedQueue<Pair<List<String>, CompletableFuture<List<String?>>>>()
    var holdReads = false
    var holdMaps = false
    private var heldMap: Pair<Map<String, String>, CompletableFuture<Map<String, String>>>? = null

    override fun loadMap(key: String): CompletableFuture<Map<String, String>> {
        if (!holdMaps) return CompletableFuture.completedFuture(values.toMap())
        return CompletableFuture<Map<String, String>>().also { heldMap = values.toMap() to it }
    }
    fun completeMap() { val (snapshot, future) = requireNotNull(heldMap); heldMap = null; future.complete(snapshot) }

    override fun loadMapEntries(key: String, vararg mapKeys: String): CompletableFuture<List<String?>> {
        key shouldBe SIDE_JOB_REWARD_KEY
        if (!holdReads) return CompletableFuture.completedFuture(mapKeys.map(values::get))
        return CompletableFuture<List<String?>>().also { reads += mapKeys.toList() to it }
    }

    override fun compareAndSetMapEntry(key: String, mapKey: String, expectedValue: String?, replacementValue: String?): CompletableFuture<Boolean> {
        key shouldBe SIDE_JOB_REWARD_KEY
        return CompletableFuture<Boolean>().also { writes += Write(mapKey, expectedValue, replacementValue, it) }
    }

    fun completeRead(snapshot: List<String?>? = null) {
        val (fields, future) = requireNotNull(reads.poll())
        future.complete(snapshot ?: fields.map(values::get))
    }

    fun completeWrite() {
        val write = requireNotNull(writes.poll())
        write.future.complete(apply(write))
    }

    fun failWrite(applyFirst: Boolean) {
        val write = requireNotNull(writes.poll())
        if (applyFirst) apply(write)
        write.future.completeExceptionally(IllegalStateException("injected acknowledgement failure"))
    }

    private fun apply(write: Write): Boolean {
        if (values[write.field] != write.before) return false
        if (write.after == null) values.remove(write.field) else values[write.field] = write.after
        return true
    }
}
