package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.entity.Player
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class FairCatapultRideTest : StringSpec({
    "a second player can still fire the occupied bucket and is never moved" {
        withCatapult {
            act.click(helper, "lever")
            act.click(passenger, "bucket")
            act.click(helper, "bucket")
            act.owns(id) shouldBe true
            act.targets(passenger) shouldBe emptyList()
            act.targets(helper).map { it.key }.distinct() shouldBe listOf("lever")
            act.click(passenger, "bucket")
            advance(3)
            moves.isEmpty() shouldBe true

            act.click(helper, "lever")
            advance(FairCatapultModel.RELEASE)
            act.targets(helper) shouldBe emptyList()
            act.click(helper, "lever")
            advance(end - FairCatapultModel.RELEASE - 2)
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

    "a solo rider can launch once from the basket and stay mounted beyond the audience radius" {
        withCatapult(96.0) {
            verify { arm.audienceGroup = machineGroup; straw.audienceGroup = landingGroup }
            act.click(passenger, "bucket")
            act.freeAim(id) shouldBe true
            act.freeAim(helper.uniqueId) shouldBe false
            act.click(helper, "")
            advance(5)
            moves.isEmpty() shouldBe true
            act.click(passenger, "")
            act.freeAim(id) shouldBe false
            advance(65)
            val high = moves.last()
            act.inRange(id, high) shouldBe true
            act.inRange(helper.uniqueId, high) shouldBe false
            act.click(passenger, "")
            act.click(helper, "lever")
            advance(end - 66)
            exits shouldBe listOf(id to finish)
            act.inRange(id, high) shouldBe false
            verify(exactly = 0) { arm.audienceGroup = landingGroup; straw.audienceGroup = machineGroup }
            verify(exactly = 1) { fair.say(any(), "А-а-а-а-а!", false, any()) }
            launch()
            advance(75)
            act.leave(id)
            exits.last() shouldBe (id to start)
            act.close()
            verify(exactly = 1) { machineGroup.close(); landingGroup.close() }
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
            advance(impact)
            act.close()
            act.close()
            exits shouldBe List(3) { id to start } + (id to finish)
        }
    }
})

private fun withCatapult(range: Double = 13.0, check: CatapultFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        failOnUnsupportedMockBukkitOperation {
            val fixture = CatapultFixture(paper, range)
            fixture.act.use { fixture.check() }
        }
    }
}

private class CatapultFixture(paper: MockBukkitTestRuntime, range: Double) {
    private val world = paper.addSimpleWorld("square")
    val passenger = paper.addPlayer("Rider")
    val helper = paper.addPlayer("Helper")
    val id: UUID = passenger.uniqueId
    val fair = mockk<FairPlay>(relaxUnitFun = true)
    val moves = mutableListOf<Location>()
    val exits = mutableListOf<Pair<UUID, Location>>()
    val start = Location(world, .0, 67.0, -2.6)
    val finish = Location(world, .0, 67.0, range - 1.7)
    val machine = Location(world, .0, 67.0, .0)
    val hay = Location(world, .0, 67.0, range)
    val impact = FairCatapultModel.impact(machine, hay)
    val end = FairCatapultModel.end(machine, hay)
    val machineGroup = mockk<PacketDisplayAudienceGroup>(relaxed = true)
    val landingGroup = mockk<PacketDisplayAudienceGroup>(relaxed = true)
    val arm = mockk<PacketBlockDisplay>(relaxed = true)
    val straw = mockk<PacketBlockDisplay>(relaxed = true)
    val act: FairCatapult
    private var time = 0

    init {
        val renderer = mockk<PaperPacketDisplays>()
        every { renderer.createDetailGroup(any(), match { it.z == machine.z }, any(), null, any()) } returns machineGroup
        every { renderer.createDetailGroup(any(), match { it.z == hay.z }, any(), null, any()) } returns landingGroup
        every { renderer.spawnBlock(any(), any()) } answers { if (firstArg<Location>().z < range / 2) arm else straw }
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
        act = FairCatapult(fair, machine, hay)
    }

    fun launch() {
        act.click(passenger, "bucket")
        act.click(helper, "lever")
    }

    fun advance(ticks: Int) = repeat(ticks) { act.tick(++time, listOf<Player>(passenger, helper)) }
}
