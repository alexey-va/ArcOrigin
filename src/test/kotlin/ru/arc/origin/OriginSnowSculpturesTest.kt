package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Snow
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MainHand
import org.bukkit.util.BoundingBox
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.bukkit.util.VoxelShape
import org.mockbukkit.mockbukkit.block.BlockMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.world.Coordinate
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

// MockBukkit does not implement native block collision shapes or the eye ray.
private class SnowStreet : WorldMock() {
    var obstruction: RayTraceResult? = null
    var aimedSnow: RayTraceResult? = null
    private val floor = mockk<VoxelShape> {
        every { boundingBoxes } returns listOf(BoundingBox(.0, .0, .0, 1.0, 1.0, 1.0))
    }
    private val air = mockk<VoxelShape> { every { boundingBoxes } returns emptyList() }

    private val terrain = mutableMapOf<Coordinate, BlockMock>()
    override fun createBlock(at: Coordinate): BlockMock = terrain.getOrPut(at) {
        val point = Location(this, at.x.toDouble(), at.y.toDouble(), at.z.toDouble())
        object : BlockMock(if (at.y < 70) Material.STONE else Material.AIR, point) {
            override fun getLocation(): Location = super.getLocation().clone()
            override fun getCollisionShape() = if (type.isAir) air else floor
        }
    }

    override fun rayTraceBlocks(start: Location, direction: Vector, maxDistance: Double,
        fluidCollisionMode: FluidCollisionMode, ignorePassableBlocks: Boolean): RayTraceResult? =
        obstruction ?: if (ignorePassableBlocks) null else aimedSnow
}

class OriginSnowSculpturesTest : StringSpec({
    beforeSpec { Tasks.install(TestTaskScheduler()) }
    afterSpec { Tasks.reset() }

    "a push needs contact and real motion towards the snowball" {
        val base = JobPoint(3.0, 70.0, 4.0)
        val before = base.offset(dz = -.8)
        snowPush(base, .7, before, before) shouldBe null
        snowPush(base, .7, before, before.offset(dx = .20)) shouldBe null
        snowPush(base, .7, before, before.offset(dz = -.2)) shouldBe null
        snowPush(base, .7, before, before.offset(dz = 4.0)) shouldBe null
        snowPush(base, .7, before.offset(dz = -1.0), before.offset(dz = -.9)) shouldBe null
        check(snowPush(base, .7, before, before.offset(dz = .2))!!.near(JobPoint(.0, .0, .2), .00001))
    }

    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) for (action in listOf(Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_BLOCK)) {
        "$mode $action packs snow through the aim carrier, rolls, assembles, decorates and grows once per impact" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                    val player = object : PlayerMock(paper.server, "Builder") {
                        override fun getBodyYaw() = location.yaw
                        override fun getPitch() = location.pitch
                        override fun getHeight() = 1.8
                        override fun getMainHand() = MainHand.RIGHT
                        override fun isChunkSent(chunkKey: Long) = true
                    }.also(paper.server::addPlayer)
                    player.gameMode = mode
                    val snow = world.getBlockAt(6, 70, 4)
                    val layer = mockk<Snow> {
                        every { material } returns Material.SNOW
                        every { layers } returns 1
                        every { clone() } answers { this@mockk }
                    }
                    snow.setBlockData(layer, false)
                    val top = snow.location.add(.5, .125, .5)
                    snow.type shouldBe Material.SNOW
                    world.getBlockAt(6, 70, 4).type shouldBe Material.SNOW
                    (world.getBlockAt(6, 70, 4).blockData as Snow).layers shouldBe 1
                    world.getBlockAt(6, 69, 4).type shouldBe Material.STONE
                    world.aimedSnow = RayTraceResult(top.toVector(), snow, BlockFace.UP)
                    val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                    val label = mockk<PacketTextDisplay>(relaxed = true)
                    every { renderer.spawnText(any(), any()) } returns label
                    val displays = mutableListOf<PacketBlockDisplay>()
                    every { renderer.spawnBlock(any(), any()) } answers {
                        mockk<PacketBlockDisplay>(relaxed = true).also { displays += it }
                    }
                    fun aim(point: JobPoint, z: Double = player.location.z) {
                        val feet = Location(world, 6.5, 70.0, z)
                        feet.direction = point.inWorld(world).toVector().subtract(feet.toVector().setY(feet.y + player.eyeHeight))
                        player.teleport(feet)
                    }
                    aim(top.jobPoint(), 2.5)
                    OriginSnowGround(world).fits(player, top.jobPoint(), .7, .7) shouldBe true
                    OriginSnowGame(world, renderer, { if (it == snow) 1 else null }) { null }.use { game ->
                        val id = player.uniqueId
                        fun tick(n: Int = 4) = repeat(n) { game.tick() }
                        fun click(block: Boolean = false, hand: EquipmentSlot = EquipmentSlot.HAND) {
                            val button = if (block) action else if (action.isLeftClick) Action.LEFT_CLICK_AIR else Action.RIGHT_CLICK_AIR
                            val event = PlayerInteractEvent(player, button, player.inventory.itemInMainHand,
                                if (block) snow else null, BlockFace.UP, hand)
                            game.onBlock(event)
                        }
                        click(true)
                        repeat(3) {
                            tick()
                            click()
                            if (it < 2) displays.size shouldBe 10 * (it + 2)
                            click(true)
                            game.protect(player, snow) shouldBe true
                        }
                        world.aimedSnow = null
                        tick()
                        val build = requireNotNull(game.sculptures.rolling(id))
                        build.base shouldBe top.jobPoint()
                        build.ready shouldBe false
                        game.input(id) shouldBe false
                        snow.type shouldBe Material.SNOW
                        aim(build.base.offset(dy = .35))
                        click()
                        build.rolling shouldBe true
                        repeat(38) {
                            aim(build.base, player.location.z + .2)
                            tick(1)
                        }
                        build.ready shouldBe true
                        check(build.diameter > 1.0 && build.diameter < 1.6 && build.spin > 0)
                        val size = build.diameter
                        aim(build.base.offset(dy = size / 2), build.base.z - 2.65)
                        click()
                        tick()
                        build.rolling shouldBe false
                        build.diameter shouldBe size
                        val inventory = player.inventory
                        aim(build.socket(SnowPiece.NOSE))
                        inventory.setItemInMainHand(ItemStack(Material.STICK))
                        click()
                        build.pieces.isEmpty() shouldBe true
                        val named = ItemStack(Material.CARROT).apply { editMeta { it.displayName(Component.text("Keepsake")) } }
                        inventory.setItemInMainHand(named)
                        click()
                        tick()
                        build.pieces.isEmpty() shouldBe true
                        inventory.itemInMainHand.isSimilar(named) shouldBe true
                        for (piece in SnowPiece.entries) {
                            aim(build.socket(piece))
                            inventory.setItemInMainHand(ItemStack(piece.material, 2))
                            click(hand = EquipmentSlot.OFF_HAND)
                            world.obstruction = RayTraceResult(player.eyeLocation.toVector().add(Vector(.0, .0, .3)))
                            click()
                            world.obstruction = null
                            (piece in build.pieces) shouldBe false
                            inventory.itemInMainHand.amount shouldBe 2
                            click()
                            click()
                            tick()
                            click()
                            tick()
                            (piece in build.pieces) shouldBe true
                            inventory.itemInMainHand.amount shouldBe if (mode == GameMode.CREATIVE) 2 else 1
                            if (piece == SnowPiece.RIGHT_ARM) build.complete shouldBe true
                        }
                        val oldHat = build.socket(SnowPiece.HAT)
                        val oldArm = build.socket(SnowPiece.RIGHT_ARM)
                        aim(top.jobPoint(), 5.7)
                        click(true)
                        tick()
                        aim(build.base.offset(dy = size * 1.1))
                        click()
                        build.diameter shouldBe size
                        tick(20)
                        build.diameter shouldBe size + .045
                        check(build.socket(SnowPiece.HAT).y > oldHat.y)
                        check(build.socket(SnowPiece.RIGHT_ARM).x < oldArm.x)
                        // A low aim at the finished body can have another drift right behind it.
                        world.aimedSnow = RayTraceResult(Vector(6.5, 70.125, build.base.z + .8), snow, BlockFace.UP)
                        aim(top.jobPoint(), build.base.z - 2.5)
                        click(true)
                        tick()
                        aim(build.base.offset(dy = .5))
                        click()
                        tick(20)
                        build.diameter shouldBe size + .045 + .045
                        world.aimedSnow = null
                        build.pieces shouldBe SnowPiece.entries.toSet()
                        verify(exactly = 1) { renderer.spawnText(any(), any()) }
                        verify(exactly = 1) { label.showTo(id) }
                        verify(exactly = 1) { label.remove() }
                        repeat(25) { game.sculptures.grow(player, build) }
                        build.diameter shouldBe 1.9
                        game.sculptures.leave(id)
                        game.sculptures.active shouldBe true
                        // The nearer decorated figure must block a click on the far one's empty nose.
                        val peer = object : PlayerMock(paper.server, "Helper") {
                            override fun isChunkSent(chunkKey: Long) = true
                        }.also(paper.server::addPlayer)
                        peer.teleport(Location(world, 6.5, 70.0, 6.0))
                        game.sculptures.begin(peer, JobPoint(6.5, 70.0, 7.5)) shouldBe true
                        val other = requireNotNull(game.sculptures.rolling(peer.uniqueId))
                        other.diameter = 1.15
                        other.yaw = .0
                        other.rolling = false
                        other.draw()
                        peer.inventory.setItemInMainHand(ItemStack(Material.CARROT))
                        val far = build.base.z + 1.15
                        val target = other.socket(SnowPiece.NOSE)
                        val point = Location(world, 6.5, 70.0, far)
                        point.direction = target.inWorld(world).toVector().subtract(point.toVector().setY(70.0 + peer.eyeHeight))
                        peer.teleport(point)
                        check(peer.eyeLocation.distance(target.inWorld(world)) < 4.5)
                        game.sculptures.click(peer) shouldBe false
                        other.pieces.isEmpty() shouldBe true
                        peer.inventory.itemInMainHand.type shouldBe Material.CARROT
                        point.z = 9.0
                        point.direction = target.inWorld(world).toVector().subtract(point.toVector().setY(70.0 + peer.eyeHeight))
                        peer.teleport(point)
                        game.sculptures.click(peer) shouldBe true
                        other.pieces shouldBe setOf(SnowPiece.NOSE)
                        peer.inventory.itemInMainHand.type.isAir shouldBe true
                    }
                    displays.forEach { model -> verify(exactly = 1) { model.remove() } }
                }
            }
        }
    }
})
