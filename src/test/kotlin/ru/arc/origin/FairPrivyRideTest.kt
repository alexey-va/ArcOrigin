package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class FairPrivyRideTest : StringSpec({
    "only a friend outside can tip the cabin, and only the rider still inside at release gets dirty" {
        MockBukkitTestRuntime.open().use { paper ->
            failOnUnsupportedMockBukkitOperation {
                val world = paper.addSimpleWorld("square")
                val at = Location(world, -26.5, 67.0, 13.5, -90f, 0f)
                val exit = at.clone().add(FairPrivyModel.EXIT, .0, .0)
                val guest = paper.addPlayer("Guest")
                val helper = paper.addPlayer("Helper")
                guest.teleport(exit)
                helper.teleport(at.clone().subtract(2.0, .0, .0))
                val id = guest.uniqueId
                val fair = mockk<FairPlay>(relaxUnitFun = true)
                val renderer = mockk<PaperPacketDisplays>()
                every { renderer.createDetailGroup(any(), any(), any(), null, any()) } returns mockk(relaxed = true)
                every { renderer.spawnBlock(any(), any()) } returns mockk<PacketBlockDisplay>(relaxed = true)
                every { fair.renderer } returns renderer
                every { fair.free(any()) } returns true
                every { fair.eligible(any()) } returns true
                every { fair.ride(guest, any()) } returns true
                every { fair.riding(id) } returns true
                every { fair.move(guest, any()) } returns true

                FairPrivy(fair, at).use { act ->
                    var now = 0
                    fun advance(n: Int) = repeat(n) { act.tick(++now, listOf(guest, helper)) }
                    fun sit() {
                        act.targets(guest).single().key shouldBe "seat"
                        act.click(guest, "seat")
                        act.targets(helper).isEmpty() shouldBe true
                        advance(8)
                        act.targets(guest).single().key shouldBe "exit"
                    }

                    act.targets(helper).isEmpty() shouldBe true
                    sit()
                    act.targets(helper).isEmpty() shouldBe true
                    helper.teleport(at.clone().add(2.5, .0, .0))
                    act.targets(helper).single().key shouldBe "press"
                    act.click(guest, "press")
                    act.click(guest, "exit")
                    act.owns(id) shouldBe false
                    advance(9)

                    sit()
                    act.click(helper, "press")
                    advance(FairPrivyModel.RELEASE + 1)
                    act.leave(id)
                    act.leave(id)
                    advance(FairPrivyModel.RESET)
                    verify(exactly = 0) { fair.smear(any(), any()) }

                    sit()
                    repeat(2) { act.click(helper, "press") }
                    advance(FairPrivyModel.LAND - 2)
                    act.owns(id) shouldBe true
                    verify(exactly = 0) { fair.smear(any(), any()) }
                    advance(1)
                    act.owns(id) shouldBe false
                    act.targets(helper).isEmpty() shouldBe true
                    advance(FairPrivyModel.RESET - FairPrivyModel.LAND)
                    act.targets(guest).single().key shouldBe "seat"
                    verify(exactly = 3) { fair.dismount(id, exit) }
                    verify(exactly = PilloryThrow.MANURE.stainLimit()) { fair.smear(guest, PilloryThrow.MANURE) }
                    verify(exactly = 0) { fair.move(helper, any()) }
                    verify(exactly = 0) { fair.smear(helper, any()) }
                }
            }
        }
    }
})
