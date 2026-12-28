package ru.arc.origin

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MainHand
import org.bukkit.util.Transformation
import org.joml.Vector3f
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class PilloryCarryTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "one model per viewer follows the chosen hand and keeps the crosshair clear" {
        failOnUnsupportedMockBukkitOperation {
            val player = PilloryCarrier(paper).also(paper.server::addPlayer)
            player.teleport(Location(paper.addSimpleWorld("square"), 3.0, 67.0, 4.0))
            player.gameMode = GameMode.CREATIVE
            player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND, 3))
            val before = player.inventory.contents.toList()
            val id = player.uniqueId
            val displays = mutableListOf<PacketBlockDisplay>()
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            every { renderer.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also(displays::add)
            }
            val carry = PilloryCarry(renderer)
            carry.take(player, PilloryThrow.TOMATO)
            carry.take(player, PilloryThrow.TOMATO)
            carry.tick()
            val count = originPilloryItem(PilloryThrow.TOMATO).size
            displays.size shouldBe 2 * count
            carry.holders shouldBe setOf(id)
            carry.held(id) shouldBe PilloryThrow.TOMATO
            displays.take(count).forEach {
                verify { it.isVisibleByDefault = true; it.hideFrom(id); it.billboard = Display.Billboard.FIXED }
            }
            displays.drop(count).forEach {
                verify { it.isVisibleByDefault = false; it.showTo(id); it.billboard = Display.Billboard.CENTER }
            }
            player.facingYaw = 90f
            player.tilt = 60f
            player.dominant = MainHand.LEFT
            player.isSneaking = true
            carry.tick()
            displays.forEach {
                verify { it.viewRange = 48f / 64f }
                verify(exactly = 1) { it.attachTo(player) }
                verify(exactly = 0) { it.teleport(any()) }
                verify(exactly = 2) { it.transformation = any() }
            }
            val fruit = displays.first().centers()
            fruit.first().distance(Vector3f(-.37f, -.96f, .20f)) shouldBeLessThan 1e-5f
            val thrown = originPilloryRelease(player).subtract(player.location).toVector().toVector3f()
            thrown.distance(Vector3f(-.20f, .59f, .37f)) shouldBeLessThan 1e-5f
            fruit.last().add(0f, 1.5f, 0f).distance(thrown) shouldBeLessThan 1e-5f
            val camera = displays[count].centers()
            camera.first().add(0f, .18f, 0f).distance(Vector3f(.43f, -.30f, -.94f)) shouldBeLessThan 1e-5f
            val gap = Vector3f(0f, .18f, 0f).rotateX(Math.toRadians(60.0).toFloat())
            camera.last().add(gap).distance(Vector3f(-.43f, -.30f, -.94f)) shouldBeLessThan 1e-5f

            carry.take(player, PilloryThrow.MANURE)
            carry.held(id) shouldBe PilloryThrow.MANURE
            displays.size shouldBe 2 * (count + originPilloryItem(PilloryThrow.MANURE).size)
            displays.forEach { verify { it.brightness = Display.Brightness(15, 15) } }
            val lit = displays.size
            val skull = PilloryRelic.detached(Location(null, .0, .0, .0))
            carry.model(player, skull)
            displays.size shouldBe lit + 2 * skull.size
            displays.drop(lit).forEach { verify { it.brightness = null } }
            carry.drop(id)
            carry.drop(id)
            carry.clear()
            carry.held(id) shouldBe null
            displays.forEach { verify(exactly = 1) { it.remove() } }
            verify(exactly = 0) { renderer.close() }
            player.inventory.contents.toList() shouldBe before
        }
    }

    "expiry removes both views once and starts afresh on a real replacement" {
        failOnUnsupportedMockBukkitOperation {
            val player = PilloryCarrier(paper).also(paper.server::addPlayer)
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            val displays = mutableListOf<PacketBlockDisplay>()
            every { renderer.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also(displays::add)
            }
            val carry = PilloryCarry(renderer)
            carry.take(player, PilloryThrow.MANURE, 0)
            carry.take(player, PilloryThrow.TOMATO, 1_000)
            carry.tick(12_999)
            carry.held(player.uniqueId) shouldBe PilloryThrow.TOMATO
            carry.tick(13_000)
            carry.holders.isEmpty() shouldBe true
            carry.clear()
            displays.forEach { verify(exactly = 1) { it.remove() } }
        }
    }

    "failed replacement removes every partial handle and keeps the old prop until cleanup" {
        failOnUnsupportedMockBukkitOperation {
            val player = PilloryCarrier(paper).also(paper.server::addPlayer)
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            val displays = mutableListOf<PacketBlockDisplay>()
            every { renderer.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also(displays::add)
            }
            val carry = PilloryCarry(renderer)
            carry.take(player, PilloryThrow.MANURE)
            val original = displays.toList()
            val failed = mockk<PacketBlockDisplay>(relaxed = true)
            every { failed.attachTo(player) } throws IllegalStateException("mount failed")
            every { renderer.spawnBlock(any(), any()) } answers {
                (if (displays.size == original.size + 1) failed else mockk<PacketBlockDisplay>(relaxed = true))
                    .also(displays::add)
            }
            shouldThrow<IllegalStateException> { carry.take(player, PilloryThrow.TOMATO) }
            carry.held(player.uniqueId) shouldBe PilloryThrow.MANURE
            original.forEach { verify(exactly = 0) { it.remove() } }
            displays.drop(original.size).forEach { verify(exactly = 1) { it.remove() } }
            carry.clear()
            carry.clear()
            carry.holders.isEmpty() shouldBe true
            original.forEach { verify(exactly = 1) { it.remove() } }
        }
    }
})

private fun PacketBlockDisplay.centers(): List<Vector3f> {
    val poses = mutableListOf<Transformation>()
    verify { transformation = capture(poses) }
    return poses.map { it.leftRotation.transform(Vector3f(it.scale).mul(.5f)).add(it.translation) }
}

private class PilloryCarrier(paper: MockBukkitTestRuntime) : PlayerMock(paper.server, "Carrier") {
    var facingYaw = 0f
    var tilt = 0f
    var dominant = MainHand.RIGHT
    override fun getBodyYaw() = facingYaw
    override fun getPitch() = tilt
    override fun getMainHand() = dominant
    override fun getHeight() = if (isSneaking) 1.5 else 1.8
    override fun getEyeHeight() = height - .18
}
