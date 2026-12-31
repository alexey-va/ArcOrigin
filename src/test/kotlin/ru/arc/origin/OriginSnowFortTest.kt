package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PlayerArmSwingEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Snow
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MainHand
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

private val forward = Vector(0, 0, 1)
private val base = JobPoint(6.5, 70.0, 6.5)

private fun fort(size: Double, at: JobPoint = base, look: Vector = forward) =
    checkNotNull(SnowFort.shape(UUID.randomUUID(), at, size, look) { foot, _ -> foot })

class OriginSnowFortTest : StringSpec({
    beforeSpec { Tasks.install(TestTaskScheduler()) }
    afterSpec { Tasks.reset() }

    "a rolling ball may clip through stone but a shovel cannot build a wall beyond it" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val feet = Location(world, 7.5, 70.0, 3.5)
                player.teleport(feet)
                val sites = OriginSnowSites(world, OriginSnowGround(world), emptySet())
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    game.begin(player, feet.jobPoint().offset(dz = 2.0)) shouldBe true
                    val ball = checkNotNull(game.attached(player.uniqueId))
                    ball.stack = SnowStack(listOf(SNOW_ROLLED))
                    game.tick(null) { true }
                    ball.base.z shouldBe 9.5
                    world.obstruction = RayTraceResult(feet.toVector().add(Vector(.0, 1.0, 4.0)))
                    sites.wallSite(player, ball) shouldBe null
                    game.attached(player.uniqueId) shouldBe ball
                    world.obstruction = null
                    checkNotNull(sites.wallSite(player, ball)).columns shouldBe 11
                }
            }
        }
    }

    "slot release after clipping a wall chooses a reachable support, or keeps the ball if there is none" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val feet = Location(world, 7.5, 70.0, 7.5)
                player.teleport(feet)
                val id = player.uniqueId
                OriginSnowGame(world, mockk(relaxed = true), { null }) { null }.use { game ->
                    val snow = game.sculptures
                    snow.begin(player, feet.jobPoint().offset(dz = 2.0)) shouldBe true
                    val ball = checkNotNull(snow.attached(id))
                    ball.stack = SnowStack(listOf(3.0))
                    for (x in 1..14) for (z in 8..13) world.getBlockAt(x, 70, z).type = Material.STONE
                    game.tick()
                    check(ball.base.z > 10.0)
                    game.onSlot(PlayerItemHeldEvent(player, 0, 1))
                    ball.phase shouldBe SnowPhase.RESTING
                    check(ball.base.z < 7.5)
                    check(OriginSnowGround(world).fits(player, ball.base, ball.diameter,
                        OriginSnowFigure.rollingHeight(ball.diameter)))
                    player.aimAt(ball.center)
                    snow.click(player, true) shouldBe true
                    snow.attached(id) shouldBe ball
                    player.teleport(feet.clone().add(.0, 8.0, .0))
                    game.tick()
                    game.onSlot(PlayerItemHeldEvent(player, 1, 2))
                    snow.attached(id) shouldBe ball
                    ball.diameter shouldBe 3.0
                    player.teleport(feet.clone().apply { yaw = 180f })
                    game.tick()
                    game.onSlot(PlayerItemHeldEvent(player, 2, 3))
                    ball.phase shouldBe SnowPhase.RESTING
                    ball.base.y shouldBe 70.0
                }
            }
        }
    }

    "wall size follows the actual diameter, neighbouring sections butt together and turn a corner" {
        val sections = listOf(SNOW_START, 1.0, 2.5, 4.0, SNOW_ROLLED).map { fort(it) }
        sections.zipWithNext().forEach { (small, big) ->
            (big.columns >= small.columns && big.bounds.height > small.bounds.height) shouldBe true
        }
        sections.map { it.columns } shouldBe listOf(3, 5, 5, 7, 11)
        val first = sections.first()
        val second = fort(SNOW_START, base.offset(dx = 3.0))
        val corner = fort(SNOW_START, base.offset(dx = 4.0, dz = 2.0), Vector(1, 0, 0))
        first.bounds.maxX shouldBe second.bounds.minX
        first.bounds.overlaps(second.bounds) shouldBe false
        second.bounds.overlaps(corner.bounds) shouldBe false
        corner.bounds.widthZ shouldBe 3.0
        val line = listOf(first, second, corner)
        line.fortHit(Vector(10.5, 71.62, 4.0), forward, 2.0)?.wall shouldBe null
        line.fortHit(Vector(10.5, 71.62, 4.0), forward, 6.0)?.wall shouldBe second
        line.fortHit(Vector(7.5, 71.62, 8.5), Vector(1, 0, 0), 5.0)?.wall shouldBe corner
        for (wall in sections) {
            val frame = wall.frame()
            frame.all { it.worldLight && it.block } shouldBe true
            frame.map { it.key }.distinct().size shouldBe frame.size
            frame.none { it.height <= .0 || it.width <= .0 || it.depth <= .0 } shouldBe true
        }
    }

    "a slit admits a centred throw from either side, the rim stops a glancing throw and a patch closes only that gap" {
        val eye = base.offset(dy = 1.62, dz = -3.0).vector()
        for (diameter in listOf(SNOW_START, 1.0, 4.0, SNOW_ROLLED)) {
            val wall = fort(diameter)
            val before = wall.frame()
            val walls = setOf(wall)
            val hit = checkNotNull(walls.fortHit(eye, forward, 4.5))
            wall.breakAt(hit.index)
            wall.frame().size shouldBe before.size - 1
            walls.fortHit(eye, forward, 4.5, projectile = true) shouldBe null
            walls.fortHit(eye.clone().add(Vector(0, 0, 6)), Vector(0, 0, -1), 4.5, projectile = true) shouldBe null
            walls.fortHit(eye.clone().add(Vector(.46, .0, .0)), forward, 4.5, projectile = true)?.wall shouldBe wall
            walls.fortHit(eye, forward, 4.5, repairFor = UUID.randomUUID()) shouldBe null
            walls.fortHit(eye, forward, 4.5, repairFor = wall.owner) shouldBe hit
            wall.patch(hit.index) shouldBe true
            wall.patch(hit.index) shouldBe false
            wall.frame() shouldBe before
        }
    }

    "a cut arch stays up until its last support is removed and a detached fragment cannot be patched in mid-air" {
        val wall = fort(.7)
        wall.breakAt(1)
        wall.missing(4) shouldBe false
        wall.breakAt(0)
        wall.gone shouldBe false
        wall.breakAt(2)
        wall.gone shouldBe true
        wall.patch(4) shouldBe false
        wall.patch(1) shouldBe true
        wall.patch(4) shouldBe true
        wall.frame().size shouldBe 3
    }

    "only the owner can shape a placed ball, every column needs a free foothold and the original survives rejection" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                var sent = true
                fun builder(name: String) = object : PlayerMock(paper.server, name) {
                    override fun isChunkSent(chunkKey: Long) = sent
                }.also {
                    paper.server.addPlayer(it)
                    it.inventory.setItemInMainHand(ItemStack(Material.COPPER_SHOVEL))
                    it.aimAt(base.offset(dy = .5), base.offset(dz = -2.0).inWorld(world))
                }
                val owner = builder("Builder")
                val visitor = builder("Visitor")
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val parts = mutableListOf<PacketBlockDisplay>()
                var failAfter = Int.MAX_VALUE
                every { renderer.spawnBlock(any(), any()) } answers {
                    check(parts.size < failAfter) { "Interrupted wall render" }
                    mockk<PacketBlockDisplay>(relaxed = true).also { parts += it }
                }
                OriginSnowSculptures(world, renderer).use { game ->
                    game.begin(owner, base) shouldBe true
                    val ball = checkNotNull(game.attached(owner.uniqueId))
                    ball.stack = SnowStack(listOf(1.0))
                    ball.draw()
                    world.aimFloor(owner, base)
                    game.click(owner, true) shouldBe true
                    world.aimedSnow = null
                    ball.placed shouldBe true
                    owner.aimAt(ball.center)
                    val before = ball.scene.parts
                    fun unchanged() {
                        game.forts.walls.isEmpty() shouldBe true
                        ball.scene.parts shouldBe before
                        ball.stack.sizes shouldBe listOf(1.0)
                    }
                    game.click(visitor, false) shouldBe true
                    unchanged()
                    val floor = world.getBlockAt(4, 69, 6)
                    floor.type = Material.AIR
                    game.click(owner, false) shouldBe true
                    unchanged()
                    floor.type = Material.STONE
                    val ceiling = world.getBlockAt(8, 72, 6)
                    ceiling.type = Material.STONE
                    game.click(owner, false) shouldBe true
                    unchanged()
                    ceiling.type = Material.AIR
                    visitor.teleport(base.offset(dx = -1.0).inWorld(world))
                    game.click(owner, false) shouldBe true
                    unchanged()
                    visitor.teleport(base.offset(dz = 3.0).inWorld(world))
                    world.obstruction = RayTraceResult(owner.eyeLocation.toVector().add(Vector(.0, -.2, .4)))
                    game.click(owner, false) shouldBe false
                    unchanged()
                    world.obstruction = null
                    sent = false
                    game.click(owner, false) shouldBe false
                    unchanged()
                    sent = true
                    game.forts.planeInside = { true }
                    game.click(owner, false) shouldBe true
                    unchanged()
                    game.forts.planeInside = null
                    failAfter = parts.size + 2
                    game.click(owner, false) shouldBe true
                    unchanged()
                    parts.takeLast(2).forEach { partial -> verify(exactly = 1) { partial.remove() } }
                    failAfter = Int.MAX_VALUE
                    game.click(owner, false) shouldBe true
                    val wall = game.forts.walls.single()
                    wall.columns shouldBe 5
                    val frame = wall.frame()
                    val visible = parts.takeLast(frame.size)
                    visitor.aimAt(wall.bricks[7].at)
                    game.click(visitor, false) shouldBe true
                    wall.frame() shouldBe frame
                    game.begin(visitor, base) shouldBe false
                    game.leave(visitor.uniqueId)
                    game.forts.tick(wall.expires - 1)
                    game.forts.walls.single() shouldBe wall
                    game.forts.tick(wall.expires)
                    game.forts.walls.isEmpty() shouldBe true
                    visible.forEach { display -> verify(exactly = 1) { display.remove() } }
                    game.begin(visitor, base) shouldBe true
                    floor.type shouldBe Material.STONE
                    ceiling.type shouldBe Material.AIR
                }
            }
        }
    }

    "an unloaded edge, a second ball and an assembled snowman each block the shovel without changing the stack" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val owner = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val at = base.copy(x = 15.5)
                owner.aimAt(at.offset(dy = .35), at.offset(dz = -2.0).inWorld(world))
                owner.inventory.setItemInMainHand(ItemStack(Material.IRON_SHOVEL))
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    game.begin(owner, at) shouldBe true
                    val ball = checkNotNull(game.attached(owner.uniqueId))
                    world.isChunkLoaded(1, 0) shouldBe false
                    game.click(owner, false) shouldBe true
                    world.isChunkLoaded(1, 0) shouldBe false
                    game.forts.walls.isEmpty() shouldBe true
                    game.attached(owner.uniqueId) shouldBe ball
                    world.getChunkAt(1, 0)
                    game.begin(owner, at.offset(dx = 1.0)) shouldBe true
                    val neighbour = checkNotNull(game.attached(owner.uniqueId))
                    game.click(owner, false) shouldBe true
                    game.forts.walls.isEmpty() shouldBe true
                    game.attached(owner.uniqueId) shouldBe neighbour
                    ball.phase = SnowPhase.PLACED
                    ball.stack = SnowStack(listOf(1.0, 1.0, 1.0))
                    ball.pieces += SnowPiece.NOSE
                    ball.draw()
                    game.click(owner, false) shouldBe true
                    ball.stack.sizes shouldBe listOf(1.0, 1.0, 1.0)
                    ball.pieces shouldBe setOf(SnowPiece.NOSE)
                    game.forts.walls.isEmpty() shouldBe true
                }
            }
        }
    }

    "several single balls join into a fort, the ninth section is usable and another player keeps an independent budget" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                fun builder(name: String) = object : PlayerMock(paper.server, name) {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also {
                    paper.server.addPlayer(it)
                    it.inventory.setItemInMainHand(ItemStack(Material.STONE_SHOVEL))
                }
                val first = builder("Builder")
                val second = builder("Neighbour")
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    fun section(player: PlayerMock, i: Int) {
                        val at = JobPoint(2.5 + 3 * (i % 4), 70.0, 4.5 + 4 * (i / 4))
                        player.aimAt(at.offset(dy = .35), at.offset(dz = -2.0).inWorld(world))
                        game.begin(player, at) shouldBe true
                        game.click(player, false) shouldBe true
                    }
                    for (i in 0..8) section(first, i)
                    game.forts.walls.size shouldBe 9
                    game.rolling(first.uniqueId) shouldBe null
                    section(first, 9)
                    game.forts.walls.size shouldBe 9
                    checkNotNull(game.attached(first.uniqueId)).diameter shouldBe SNOW_START
                    section(second, 10)
                    game.forts.walls.size shouldBe 10
                    game.leave(first.uniqueId)
                    game.forts.walls.single().owner shouldBe second.uniqueId
                    game.rolling(first.uniqueId) shouldBe null
                }
            }
        }
    }

    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
        "$mode uses one swing per wall or slit, a drift scoop patches once and the next throw gets through" {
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
                    val snow = world.getBlockAt(6, 70, 5)
                    val near = world.getBlockAt(6, 70, 3)
                    val layer = mockk<Snow> {
                        every { material } returns Material.SNOW
                        every { layers } returns 1
                        every { clone() } answers { this@mockk }
                    }
                    snow.setBlockData(layer, false)
                    near.setBlockData(layer, false)
                    val top = JobPoint(6.5, 70.125, 5.5)
                    val displays = mockk<PaperPacketDisplays>(relaxed = true)
                    val start = Location(world, 6.5, 70.0, 2.5)
                    player.aimAt(top, start)
                    val santa = mockk<OriginSantaScene>(relaxed = true)
                    OriginSnowGame(world, displays, { if (it == snow || it == near) 1 else null }) { santa }.use { game ->
                        fun tick(n: Int = 5) = repeat(n) { game.tick() }
                        fun click(action: Action, hand: EquipmentSlot = EquipmentSlot.HAND) {
                            game.onBlock(PlayerInteractEvent(player, action, player.inventory.itemInMainHand,
                                if (action == Action.RIGHT_CLICK_BLOCK) world.aimedSnow?.hitBlock else null, BlockFace.UP, hand))
                        }
                        fun swing() = game.onSwing(PlayerArmSwingEvent(player, EquipmentSlot.HAND))
                        fun scoop(close: Boolean = false) {
                            val point = if (close) top.offset(dz = -2.0) else top
                            world.aimedSnow = RayTraceResult(point.vector(), if (close) near else snow, BlockFace.UP)
                            player.aimAt(point, start.clone())
                            click(Action.RIGHT_CLICK_BLOCK)
                            click(Action.RIGHT_CLICK_BLOCK, EquipmentSlot.OFF_HAND)
                            swing()
                            tick()
                            world.aimedSnow = null
                        }
                        repeat(4) { scoop() }
                        val ball = checkNotNull(game.sculptures.attached(player.uniqueId))
                        val shovel = ItemStack(Material.WOODEN_SHOVEL)
                        game.onSlot(PlayerItemHeldEvent(player, 0, 1))
                        player.inventory.setItemInMainHand(shovel)
                        player.aimAt(ball.center)
                        val behind = world.getBlockAt(6, 69, 6)
                        if (mode == GameMode.CREATIVE) game.protect(player, behind) shouldBe true
                        click(Action.LEFT_CLICK_AIR)
                        swing()
                        game.protect(player, behind) shouldBe true
                        behind.type shouldBe Material.STONE
                        tick()
                        val wall = game.sculptures.forts.walls.single()
                        game.sculptures.rolling(player.uniqueId) shouldBe null
                        ball.scene.parts.isEmpty() shouldBe true
                        val center = wall.columns + wall.columns / 2
                        val whole = wall.frame()
                        whole.size shouldBe 12
                        player.aimAt(wall.bricks[center].at)
                        click(Action.RIGHT_CLICK_AIR)
                        swing()
                        tick()
                        wall.frame() shouldBe whole
                        swing()
                        click(Action.LEFT_CLICK_AIR)
                        tick()
                        wall.missing(center) shouldBe true
                        wall.frame().size shouldBe whole.size - 1
                        player.inventory.itemInMainHand shouldBe shovel
                        player.inventory.setItemInMainHand(null)
                        // Stand on the near side and gather from a second drift in front of the wall.
                        fun throwOrPatch() {
                            player.aimAt(wall.bricks[center].at, start.clone())
                            click(Action.RIGHT_CLICK_AIR)
                            swing()
                            tick(14)
                        }
                        scoop(close = true)
                        val target = object : PlayerMock(paper.server, "Defender") {
                            override fun getHeight() = 1.8
                        }.also(paper.server::addPlayer)
                        // MockBukkit's neighbourhood query tests the entity origin. Jump into the aperture.
                        target.teleport(wall.bricks[center].at.inWorld(world))
                        throwOrPatch()
                        wall.missing(center) shouldBe true
                        game.input(player.uniqueId) shouldBe true
                        target.teleport(Location(world, 6.5, 70.0, 9.5))
                        game.sculptures.forts.planeInside = { it.contains(wall.bricks[center].at.vector()) }
                        throwOrPatch()
                        wall.missing(center) shouldBe true
                        game.input(player.uniqueId) shouldBe true
                        game.sculptures.forts.planeInside = null
                        throwOrPatch()
                        wall.frame() shouldBe whole
                        game.input(player.uniqueId) shouldBe false
                        verify(exactly = 0) { displays.spawnText(any(), any()) }
                        scoop(close = true)
                        throwOrPatch()
                        wall.missing(center) shouldBe true
                        target.freezeTicks shouldBe 0
                        scoop(close = true)
                        player.aimAt(wall.bricks[center].at, start.clone())
                        click(Action.LEFT_CLICK_AIR)
                        swing()
                        tick(15)
                        (target.freezeTicks > 0) shouldBe true
                        scoop(close = true)
                        throwOrPatch()
                        wall.frame() shouldBe whole
                        val reply = JobPoint(6.5, 71.5, 9.5)
                        game.flights.respond(santa, player, reply)
                        tick(15)
                        wall.missing(center) shouldBe true
                        player.freezeTicks shouldBe 0
                        game.flights.respond(santa, player, reply)
                        tick(15)
                        (player.freezeTicks > 0) shouldBe true
                        snow.type shouldBe Material.SNOW
                        player.inventory.itemInMainHand.type.isAir shouldBe true
                        game.sculptures.leave(player.uniqueId)
                        game.sculptures.forts.walls.isEmpty() shouldBe true
                    }
                }
            }
        }
    }
})
