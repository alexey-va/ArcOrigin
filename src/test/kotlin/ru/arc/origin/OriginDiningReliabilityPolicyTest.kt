package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import java.util.UUID

class OriginDiningReliabilityPolicyTest : FreeSpec({
    "empty tables are refilled before collection and retry backoff is preserved" {
        OriginDiningReliabilityPolicy.serviceQueue(
            linkedMapOf("plate" to 10L, "later" to 30L, "retry" to 200L, "hungry" to 20L),
            setOf("plate"), 100L,
        ) shouldBe listOf("hungry", "later", "plate")
    }

    "delivery route retries once and then exhausts" {
        OriginDiningReliabilityPolicy.shouldRetryDeliveryRoute(0) shouldBe true
        OriginDiningReliabilityPolicy.shouldRetryDeliveryRoute(1) shouldBe false
        OriginDiningReliabilityPolicy.shouldRetryDeliveryRoute(2) shouldBe false
    }

    "ambient rest starts at confirmed arrival" {
        OriginDiningReliabilityPolicy.ambientAvailableAtArrival(
            arrivalAt = 42_000L,
            restMillis = 18_000L,
        ) shouldBe 60_000L
    }

    "home arrival applies route tolerance only after successful completion" {
        OriginDiningReliabilityPolicy.hasArrivedHome(1.07, routeSucceeded = true, routeDistanceMargin = 0.0) shouldBe true
        OriginDiningReliabilityPolicy.hasArrivedHome(1.25, routeSucceeded = true, routeDistanceMargin = 0.0) shouldBe true
        OriginDiningReliabilityPolicy.hasArrivedHome(1.251, routeSucceeded = true, routeDistanceMargin = 0.0) shouldBe false
        OriginDiningReliabilityPolicy.hasArrivedHome(1.308, routeSucceeded = true, routeDistanceMargin = 0.35) shouldBe true
        OriginDiningReliabilityPolicy.hasArrivedHome(1.60, routeSucceeded = true, routeDistanceMargin = 0.35) shouldBe true
        OriginDiningReliabilityPolicy.hasArrivedHome(1.601, routeSucceeded = true, routeDistanceMargin = 0.35) shouldBe false
        OriginDiningReliabilityPolicy.hasArrivedHome(1.308, routeSucceeded = false, routeDistanceMargin = 0.35) shouldBe false
        OriginDiningReliabilityPolicy.hasArrivedHome(3.01, routeSucceeded = true, routeDistanceMargin = 0.35) shouldBe false
        OriginDiningReliabilityPolicy.hasArrivedHome(Double.NaN, routeSucceeded = true, routeDistanceMargin = 0.35) shouldBe false
        OriginDiningReliabilityPolicy.hasArrivedHome(1.308, routeSucceeded = true, routeDistanceMargin = -0.35) shouldBe false
        OriginDiningReliabilityPolicy.hasArrivedHome(1.308, routeSucceeded = true, routeDistanceMargin = Double.NaN) shouldBe false
    }

    "stale waiter callbacks lose ownership after a replacement operation" {
        val oldToken = UUID.randomUUID()
        val newToken = UUID.randomUUID()

        OriginDiningReliabilityPolicy.ownsWaiterCallback(oldToken, oldToken) shouldBe true
        OriginDiningReliabilityPolicy.ownsWaiterCallback(oldToken, newToken) shouldBe false
        OriginDiningReliabilityPolicy.ownsWaiterCallback(oldToken, null) shouldBe false
    }

    "reseat grace ends after eight seconds" {
        val leftAt = 10_000L
        OriginDiningReliabilityPolicy.withinReseatGrace(leftAt, leftAt) shouldBe true
        OriginDiningReliabilityPolicy.withinReseatGrace(
            leftAt + OriginDiningReliabilityPolicy.RESEAT_GRACE_MILLIS - 1,
            leftAt,
        ) shouldBe true
        OriginDiningReliabilityPolicy.withinReseatGrace(
            leftAt + OriginDiningReliabilityPolicy.RESEAT_GRACE_MILLIS,
            leftAt,
        ) shouldBe false
        OriginDiningReliabilityPolicy.withinReseatGrace(leftAt, null) shouldBe false
    }

    "ambient service checks only a potentially free restaurant waiter" {
        val waiters = setOf(431, 432)
        val combinations = listOf(emptySet(), setOf(431), setOf(432), waiters)
        for (starting in combinations + listOf(setOf(410), setOf(410, 432))) {
            for (busy in combinations) {
                val checked = mutableListOf<Int>()
                val allowed = OriginDiningReliabilityPolicy.leavesRestaurantWaiterFree(starting::contains) { id ->
                    checked += id
                    id !in busy
                }
                allowed shouldBe (starting.none { it in waiters } || (waiters - starting - busy).isNotEmpty())
                checked shouldBe if (starting.none { it in waiters }) emptyList() else (waiters - starting).toList()
            }
        }
    }
})
