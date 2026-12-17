package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.entity.Player
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class FairCatapultRideTest : StringSpec({
    "only a second player can fire the occupied bucket and the operator is never moved" {
        withCatapult {
            act.click(helper, "lever")
            act.click(passenger, "bucket")
            act.click(helper, "bucket")
            act.owns(id) shouldBe true
            act.targets(passenger) shouldBe emptyList()
            act.targets(helper).map { it.key }.distinct() shouldBe listOf("lever")
            act.click(passenger, "lever")
            advance(3)
            moves.isEmpty() shouldBe true

            act.click(helper, "lever")
            advance(FairCatapultModel.RELEASE)
            act.targets(helper) shouldBe emptyList()
            act.click(helper, "lever")
            advance(FairCatapultModel.END - FairCatapultModel.RELEASE - 2)
            act.owns(id) shouldBe true
            advance(1)
            act.owns(id) shouldBe false
            act.targets(passenger).single().key shouldBe "bucket"
            exits shouldBe listOf(id to finish)
            moves.last().jobPoint().near(finish.jobPoint().offset(dy = .60), .08) shouldBe true
            moves.all { it.y - .60 >= start.y - 1e-8 } shouldBe true
            verify(exactly = 1) { fair.ride(passenger, any()) }
            verify(exactly = 0) { fair.ride(helper, any()) }
            verify(exactly = 0) { fair.move(helper, any()) }
            verify(exactly = 1) { fair.say(any(), "А-а-а-а-а!", false, any()) }
        }
    }

    "failed boarding, timeout, cancellation, lost travel and shutdown leave only the actual rider on safe ground" {
        withCatapult {
            every { fair.ride(passenger, any()) } returns false
            act.click(passenger, "bucket")
            act.owns(id) shouldBe false
            exits.isEmpty() shouldBe true
            every { fair.ride(passenger, any()) } returns true
            act.click(passenger, "bucket")
            advance(599)
            act.owns(id) shouldBe true
            advance(1)
            exits shouldBe listOf(id to start)

            launch()
            advance(FairCatapultModel.RELEASE + 5)
            act.leave(helper.uniqueId)
            act.owns(id) shouldBe true
            act.leave(id)
            act.leave(id)
            advance(40)
            exits shouldBe List(2) { id to start }

            launch()
            every { fair.move(passenger, any()) } returns false
            advance(1)
            exits shouldBe List(3) { id to start }
            every { fair.move(passenger, any()) } returns true
            launch()
            advance(FairCatapultModel.IMPACT)
            act.close()
            act.close()
            exits shouldBe List(3) { id to start } + (id to finish)
        }
    }
})

private fun withCatapult(check: CatapultFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        failOnUnsupportedMockBukkitOperation {
            val fixture = CatapultFixture(paper)
            fixture.act.use { fixture.check() }
        }
    }
}

private class CatapultFixture(paper: MockBukkitTestRuntime) {
    private val world = paper.addSimpleWorld("square")
    val passenger = paper.addPlayer("Rider")
    val helper = paper.addPlayer("Helper")
    val id: UUID = passenger.uniqueId
    val fair = mockk<FairPlay>(relaxUnitFun = true)
    val moves = mutableListOf<Location>()
    val exits = mutableListOf<Pair<UUID, Location>>()
    val start = Location(world, .0, 67.0, -2.6)
    val finish = Location(world, .0, 67.0, 13.0 - 1.7)
    val act: FairCatapult
    private var time = 0

    init {
        val renderer = mockk<PaperPacketDisplays>()
        every { renderer.spawnBlock(any(), any()) } returns mockk<PacketBlockDisplay>(relaxed = true)
        every { fair.renderer } returns renderer
        every { fair.free(any()) } returns true
        every { fair.eligible(any()) } returns true
        every { fair.riding(id) } returns true
        every { fair.ride(any(), any()) } returns true
        every { fair.move(any(), any()) } answers { moves.add(secondArg()) }
        every { fair.dismount(any(), any()) } answers {
            exits.add(firstArg<UUID>() to secondArg<Location>())
            Unit
        }
        act = FairCatapult(fair, Location(world, .0, 67.0, .0), Location(world, .0, 67.0, 13.0))
    }

    fun launch() {
        act.click(passenger, "bucket")
        act.click(helper, "lever")
    }

    fun advance(ticks: Int) = repeat(ticks) { act.tick(++time, listOf<Player>(passenger, helper)) }
}
