package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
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
    private val slab = mockk<VoxelShape> {
        every { boundingBoxes } returns listOf(BoundingBox(.0, .0, .0, 1.0, .5, 1.0))
    }
    private val air = mockk<VoxelShape> { every { boundingBoxes } returns emptyList() }

    private val terrain = mutableMapOf<Coordinate, BlockMock>()
    override fun createBlock(at: Coordinate): BlockMock = terrain.getOrPut(at) {
        val point = Location(this, at.x.toDouble(), at.y.toDouble(), at.z.toDouble())
        object : BlockMock(if (at.y < 70) Material.STONE else Material.AIR, point) {
            override fun getLocation(): Location = super.getLocation().clone()
            override fun getCollisionShape() = when {
                type.isAir -> air
                type == Material.STONE_SLAB -> slab
                else -> floor
            }
        }
    }

    override fun rayTraceBlocks(start: Location, direction: Vector, maxDistance: Double,
        fluidCollisionMode: FluidCollisionMode, ignorePassableBlocks: Boolean): RayTraceResult? =
        obstruction ?: if (ignorePassableBlocks) null else aimedSnow
}

private fun PlayerMock.aimAt(point: JobPoint, feet: Location = location) {
    feet.direction = point.vector().subtract(feet.toVector().setY(feet.y + eyeHeight))
    teleport(feet)
}

private fun SnowStreet.aimFloor(player: PlayerMock, at: JobPoint) {
    player.aimAt(at)
    aimedSnow = RayTraceResult(at.vector(), getBlockAt(at.offset(dy = -.01).inWorld(this)), BlockFace.UP)
}

class OriginSnowSculpturesTest : StringSpec({
    beforeSpec { Tasks.install(TestTaskScheduler()) }
    afterSpec { Tasks.reset() }

    "an air click on a visible drift can start packing, with one scoop per gesture even when the off hand fires" {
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
                val snow = world.getBlockAt(6, 70, 4)
                snow.type = Material.SNOW
                val top = JobPoint(6.5, 70.125, 4.5)
                val rendered = mutableListOf<PacketBlockDisplay>()
                val display = mockk<PaperPacketDisplays>(relaxed = true)
                every { display.spawnBlock(any(), any()) } answers {
                    mockk<PacketBlockDisplay>(relaxed = true).also { rendered += it }
                }
                for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                    player.gameMode = mode
                    player.aimAt(top, Location(world, 6.5, 70.0, 2.5))
                    OriginSnowGame(world, display, { if (it == snow) 1 else null }) { null }.use { game ->
                        fun click(hand: EquipmentSlot, target: Boolean = false) {
                            game.onBlock(PlayerInteractEvent(player,
                                if (target) Action.RIGHT_CLICK_BLOCK else Action.RIGHT_CLICK_AIR,
                                null, if (target) snow else null, BlockFace.UP, hand))
                        }
                        world.aimedSnow = RayTraceResult(top.vector(), snow, BlockFace.UP)
                        world.obstruction = RayTraceResult(Vector(6.5, 71.0, 3.5), world.getBlockAt(6, 71, 3), BlockFace.NORTH)
                        click(EquipmentSlot.HAND)
                        game.input(player.uniqueId) shouldBe false
                        world.obstruction = null
                        player.isInvisible = true
                        click(EquipmentSlot.HAND, target = true)
                        game.input(player.uniqueId) shouldBe false
                        rendered.isEmpty() shouldBe true
                        val denied = generateSequence { player.nextActionBar() }.last()
                        val reason = PlainTextComponentSerializer.plainText().serialize(denied)
                        check("невидимость" in reason || "invisibility" in reason)
                        player.isInvisible = false
                        click(EquipmentSlot.HAND)
                        click(EquipmentSlot.OFF_HAND, target = true)
                        game.input(player.uniqueId) shouldBe true
                        rendered.size shouldBe OriginSnowEffect.ball().size * 2
                        repeat(4) { game.tick() }
                        game.onSlot(org.bukkit.event.player.PlayerItemHeldEvent(player, 0, 1))
                        game.input(player.uniqueId) shouldBe false
                        click(EquipmentSlot.OFF_HAND, target = true)
                        game.input(player.uniqueId) shouldBe true
                        rendered.size shouldBe OriginSnowEffect.ball().size * 4
                        rendered.clear()
                    }
                }
            }
        }
    }

    "three loose balls survive nearby and distant starts, and the aimed one is picked up first" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val id = player.uniqueId
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    val balls = listOf(2.5, 5.5, 12.5).map { x ->
                        val at = JobPoint(x, 70.0, 6.5)
                        player.teleport(at.offset(dz = -2.0).inWorld(world))
                        game.begin(player, at) shouldBe true
                        checkNotNull(game.rolling(id)).apply {
                            stack = SnowStack(listOf(1.05))
                            draw()
                        }
                    }
                    game.begin(player, JobPoint(9.5, 70.0, 6.5)) shouldBe false
                    for (ball in balls) {
                        player.aimAt(ball.center, ball.base.offset(dz = -2.0).inWorld(world))
                        game.click(player, true) shouldBe true
                        game.carried(id) shouldBe ball
                        player.isSneaking = true
                        world.aimFloor(player, ball.base)
                        game.click(player, false) shouldBe true
                        player.isSneaking = false
                        ball.rolling shouldBe true
                    }
                    // Leaving mid-carry closes the other balls too, including one still falling.
                    val held = balls.first()
                    player.aimAt(held.center, held.base.offset(dz = -2.0).inWorld(world))
                    game.click(player, true) shouldBe true
                    game.carried(id) shouldBe held
                    val falling = balls.last()
                    falling.advance(SnowStep(falling.base.offset(dy = 1.0), SnowFall(JobPoint(.0, -.2, .0)),
                        .0, .0, null), falling.stack)
                    game.tick(null) { false }
                    game.active shouldBe false
                    balls.forEach { it.scene.parts.size shouldBe 0 }
                }
            }
        }
    }

    "a second press targets one of three independent builds and a rejected fourth base keeps the ball overhead" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val id = player.uniqueId
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    val quarry = JobPoint(8.0, 70.0, 2.5)
                    fun take(size: Double): SnowBuild {
                        game.begin(player, quarry) shouldBe true
                        val ball = checkNotNull(game.rolling(id))
                        ball.stack = SnowStack(listOf(size))
                        ball.draw()
                        player.aimAt(ball.center, quarry.offset(dz = 2.0).inWorld(world))
                        game.click(player, true) shouldBe true
                        game.carried(id) shouldBe ball
                        game.begin(player, quarry) shouldBe false
                        return ball
                    }
                    val bases = listOf(4.0, 8.0, 12.0).map { x ->
                        val ball = take(1.0)
                        val at = JobPoint(x, 70.0, 10.0)
                        player.teleport(at.offset(dz = -2.0).inWorld(world))
                        world.aimFloor(player, at)
                        game.click(player, false) shouldBe true
                        game.carried(id) shouldBe ball
                        game.click(player, true) shouldBe true
                        ball.base shouldBe at
                        ball.phase shouldBe SnowPhase.PLACED
                        ball
                    }
                    val fourth = take(1.35)
                    world.aimFloor(player, quarry)
                    game.click(player, true) shouldBe true
                    game.carried(id) shouldBe fourth
                    player.isSneaking = true
                    game.click(player, false) shouldBe true
                    game.rolling(id) shouldBe fourth
                    fourth.diameter shouldBe 1.35
                    fourth.base shouldBe quarry
                    player.isSneaking = false
                    player.aimAt(fourth.center)
                    game.click(player, true) shouldBe true
                    game.carried(id) shouldBe fourth
                    fun deliver(index: Int) {
                        val target = bases[index]
                        player.aimAt(target.center, target.base.offset(dz = -2.25).inWorld(world))
                        game.click(player, true) shouldBe true
                        game.carried(id) shouldBe null
                    }
                    deliver(2)
                    bases.map { it.stack.sizes.size } shouldBe listOf(1, 1, 2)
                    bases.last().canDress shouldBe false
                    take(1.10)
                    deliver(0)
                    take(1.20)
                    deliver(1)
                    for (i in listOf(1, 2, 0)) {
                        take(1.50)
                        deliver(i)
                    }
                    bases.map { it.stack.sizes } shouldBe listOf(
                        listOf(1.0, 1.10, 1.50), listOf(1.0, 1.20, 1.50), listOf(1.0, 1.35, 1.50))
                    bases.all { it.canDress && !it.canAddBall } shouldBe true
                    game.begin(player, quarry) shouldBe false
                }
            }
        }
    }

    "a giant ball is reachable at its surface and a tall snowman can be dressed from ground level" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it) }
                for (z in -3..1) for (x in -1..1) world.getChunkAt(x, z)
                val player = object : PlayerMock(paper.server, "Giant") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                player.gameMode = GameMode.SURVIVAL
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    val at = JobPoint(8.0, 70.0, 8.0)
                    game.begin(player, at) shouldBe true
                    val ball = checkNotNull(game.rolling(player.uniqueId))
                    ball.stack = SnowStack(listOf(7.99))
                    ball.draw()
                    player.aimAt(ball.center, at.offset(dz = -6.0).inWorld(world))
                    game.click(player, false) shouldBe true
                    repeat(5) { game.tick(null) { true } }
                    ball.diameter shouldBe 8.0
                    check(ball.base.near(at.offset(dz = 1.0), .00001))
                    player.aimAt(ball.center)
                    game.click(player, true) shouldBe true
                    ball.carried shouldBe true
                    world.aimFloor(player, at)
                    game.click(player, true) shouldBe true
                    ball.placed shouldBe true
                    fun stackFrom(size: Double, side: Double) {
                        val patch = at.offset(dz = -16.0)
                        game.begin(player, patch) shouldBe true
                        val loose = checkNotNull(game.rolling(player.uniqueId))
                        loose.stack = SnowStack(listOf(size))
                        loose.draw()
                        player.aimAt(loose.center, patch.offset(dz = -size / 2 - 1.0).inWorld(world))
                        game.click(player, true) shouldBe true
                        game.carried(player.uniqueId) shouldBe loose
                        player.aimAt(ball.center, at.offset(dz = side).inWorld(world))
                        game.click(player, true) shouldBe true
                        game.carried(player.uniqueId) shouldBe null
                    }
                    stackFrom(1.0, -6.0)
                    val middle = ball.stack.centerAt(at, ball.yaw, 1)
                    stackFrom(8.0, 6.0)
                    ball.stack.sizes shouldBe listOf(8.0, 1.0, 8.0)
                    ball.stack.centerAt(at, ball.yaw, 1) shouldBe middle
                    val viewer = at.offset(dz = -27.0).inWorld(world)
                    for (piece in SnowPiece.entries) {
                        player.inventory.setItemInMainHand(ItemStack(piece.material))
                        player.aimAt(ball.socket(piece), viewer)
                        game.click(player, true) shouldBe true
                        check(piece in ball.pieces)
                    }
                    ball.complete shouldBe true
                    val flank = at.offset(dy = 4.0, dz = -4.25)
                    val contact = checkNotNull(game.contact(flank, Vector(0, 0, 1), .50))
                    contact.target.key shouldBe ball
                    ball.stack = SnowStack(listOf(9.49, 8.0, 9.49))
                    game.grow(player, ball)
                    ball.diameter shouldBe 9.5
                    val maximum = ball.stack
                    game.grow(player, ball)
                    ball.stack shouldBe maximum
                }
            }
        }
    }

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

    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
        "$mode keeps the same ball when rolling off a slab towards one layer of snow" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                    val player = object : PlayerMock(paper.server, "Builder") {
                        override fun isChunkSent(chunkKey: Long) = true
                    }.also(paper.server::addPlayer)
                    player.gameMode = mode
                    world.getBlockAt(5, 70, 6).type = Material.STONE_SLAB
                    world.getBlockAt(7, 70, 6).setBlockData(mockk<Snow> {
                        every { material } returns Material.SNOW
                        every { layers } returns 1
                        every { clone() } answers { this@mockk }
                    }, false)
                    player.teleport(Location(world, 5.15, 70.5, 6.5))
                    OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                        fun tick() = game.tick(null) { true }
                        game.begin(player, JobPoint(5.95, 70.5, 6.5)) shouldBe true
                        val ball = requireNotNull(game.rolling(player.uniqueId))
                        player.teleport(player.location.add(.20, .0, .0))
                        tick()
                        check(ball.fall != null)
                        val size = ball.diameter
                        repeat(12) { tick() }
                        game.rolling(player.uniqueId) shouldBe ball
                        ball.fall shouldBe null
                        ball.diameter shouldBe size
                        check(ball.base.x in 6.35..7.5 && ball.base.y in 70.0..70.125)
                        ball.scene.parts.size shouldBe 11
                        val landed = ball.base
                        player.teleport(landed.offset(dx = -.87).inWorld(world))
                        tick()
                        player.teleport(player.location.add(.20, .0, .0))
                        tick()
                        check(ball.base.x > landed.x && ball.diameter > size)
                    }
                }
            }
        }
    }

    "an interrupted flight reserves the last foothold and can be pushed again without losing or farming snow" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                var sent = true
                var failed = false
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long): Boolean {
                        check(!failed) { "Interrupted terrain query" }
                        return sent
                    }
                }.also(paper.server::addPlayer)
                val other = object : PlayerMock(paper.server, "Neighbour") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val start = JobPoint(5.95, 70.5, 6.5)
                world.getBlockAt(5, 70, 6).type = Material.STONE_SLAB
                player.teleport(start.offset(dx = -.85).inWorld(world))
                other.teleport(start.offset(dx = -2.0).inWorld(world))
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    fun tick() = game.tick(null) { it === player }
                    game.begin(player, start) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    ball.stack = SnowStack(listOf(1.18))
                    ball.draw()
                    val parts = ball.scene.parts
                    val hit = start.offset(dx = .20)
                    for (interrupt in listOf("unsent", "exception", "occupied")) {
                        player.teleport(start.offset(dx = -.85).inWorld(world))
                        tick()
                        player.teleport(start.offset(dx = -.65).inWorld(world))
                        tick()
                        check(ball.fall != null)
                        when (interrupt) {
                            "unsent" -> sent = false
                            "exception" -> failed = true
                            "occupied" -> {
                                game.begin(other, start.offset(dx = -.85)) shouldBe false
                                // The next step overlaps the neighbour. Straight down would hit the rear lip.
                                game.begin(other, hit.offset(dx = 1.10, dy = -.5)) shouldBe true
                            }
                        }
                        tick()
                        failed = false
                        sent = true
                        tick()
                        game.rolling(player.uniqueId) shouldBe ball
                        ball.fall shouldBe null
                        ball.base shouldBe start
                        ball.diameter shouldBe 1.18
                        ball.scene.parts shouldBe parts
                        game.leave(other.uniqueId)
                    }
                    // Switch sides without crossing the ball, then push the same ball along the slab.
                    player.teleport(start.offset(dz = -1.10).inWorld(world))
                    tick()
                    val before = ball.base
                    player.teleport(player.location.add(.0, .0, .17))
                    tick()
                    check(ball.base.z > before.z && ball.diameter > 1.18)
                    game.leave(player.uniqueId)
                    game.rolling(player.uniqueId) shouldBe null
                }
            }
        }
    }

    "a ball clear of the slab brakes and drops in front of a neighbour instead of rewinding" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                fun builder(name: String) = object : PlayerMock(paper.server, name) {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val player = builder("Builder")
                val other = builder("Neighbour")
                world.getBlockAt(5, 70, 6).type = Material.STONE_SLAB
                player.teleport(Location(world, 5.15, 70.5, 6.5))
                other.teleport(Location(world, 8.0, 70.0, 6.5))
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    game.begin(other, JobPoint(7.25, 70.0, 6.5)) shouldBe true
                    game.begin(player, JobPoint(5.95, 70.5, 6.5)) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    player.teleport(player.location.add(.45, .0, .0))
                    game.tick(null) { it === player }
                    val launch = ball.base
                    check(ball.fall != null && launch.x in 6.399..6.401)
                    repeat(10) { game.tick(null) { it === player } }
                    game.rolling(player.uniqueId) shouldBe ball
                    ball.base shouldBe launch.copy(y = 70.0)
                    ball.takeoff shouldBe null
                    ball.fall shouldBe null
                    game.rolling(other.uniqueId)?.base shouldBe JobPoint(7.25, 70.0, 6.5)
                }
            }
        }
    }

    "a display failure halfway through takeoff restores the whole cached frame on the next tick" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                world.getBlockAt(5, 70, 6).type = Material.STONE_SLAB
                player.teleport(Location(world, 5.15, 70.5, 6.5))
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val displays = mutableListOf<PacketBlockDisplay>()
                every { renderer.spawnBlock(any(), any()) } answers {
                    mockk<PacketBlockDisplay>(relaxed = true).also { displays += it }
                }
                OriginSnowSculptures(world, renderer).use { game ->
                    val start = JobPoint(5.95, 70.5, 6.5)
                    game.begin(player, start) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    val frame = ball.scene.parts
                    every { displays[5].teleport(any()) } throws IllegalStateException("Partial frame")
                    player.teleport(player.location.add(.20, .0, .0))
                    repeat(2) { game.tick(null) { true } }
                    game.rolling(player.uniqueId) shouldBe ball
                    ball.base shouldBe start
                    ball.fall shouldBe null
                    ball.repairScene shouldBe false
                    ball.scene.parts shouldBe frame
                    displays.size shouldBe 2 * frame.size
                    displays.take(frame.size).forEach { old -> verify(exactly = 1) { old.remove() } }
                }
            }
        }
    }

    "a glancing push slides along a snug wall and a head-on push cannot grow through it" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                for (x in 3..10) world.getBlockAt(x, 70, 7).type = Material.STONE
                val start = JobPoint(6.5, 70.0, 6.457)
                player.teleport(start.offset(dx = -.97, dz = -.082).inWorld(world))
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    game.begin(player, start) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    ball.stack = SnowStack(listOf(1.0786))
                    repeat(5) {
                        player.teleport(player.location.add(.20, .0, .0))
                        game.tick(null) { true }
                        ball.base.z shouldBe start.z
                    }
                    check(ball.base.x > start.x + .95)
                    ball.diameter shouldBe 1.0786
                    val at = ball.base
                    game.tick(null) { false }
                    player.teleport(at.offset(dz = -.95).inWorld(world))
                    game.tick(null) { true }
                    player.teleport(player.location.add(.0, .0, .20))
                    game.tick(null) { true }
                    ball.base shouldBe at
                    ball.diameter shouldBe 1.0786
                    game.rolling(player.uniqueId) shouldBe ball
                }
            }
        }
    }

    "nearby face and arm markers win over the body angle and the invisible hat or scarf" {
        val shape = SnowBuild(java.util.UUID.randomUUID(), JobPoint(.0, 70.0, .0), mockk(relaxed = true), 0)
        shape.phase = SnowPhase.PLACED
        for (sizes in listOf(listOf(1.0, 1.0335, 1.1699), listOf(1.2152, 1.12, .896),
            listOf(1.0, 1.0, 1.6), listOf(1.5, 1.05, .96))) {
            shape.stack = SnowStack(sizes)
            for (piece in listOf(SnowPiece.NOSE, SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM)) {
                val marker = OriginSnowFigure.markers(shape.base, shape.stack, .0, setOf(piece)).single()
                for (distance in listOf(.228, .40, .87, 1.5, 2.65)) {
                    val eye = shape.base.offset(dy = if (distance == .87) 1.745 else 1.62, dz = distance)
                    for (at in listOf(marker.at, marker.at.offset(dz = marker.depth / 2))) {
                        val ray = (at - eye).vector().normalize()
                        shape.aimed(eye, ray, piece.material, 4.5) shouldBe piece
                        shape.aimed(eye, ray, Material.AIR, 4.5) shouldBe null
                    }
                }
            }
        }
        val eye = shape.base.offset(dy = 1.62, dz = 5.32)
        val ray = (shape.socket(SnowPiece.NOSE) - eye).vector().normalize()
        shape.aimed(eye, ray, Material.CARROT, 4.5) shouldBe null
        shape.aimed(eye, ray, Material.CARROT, 5.0) shouldBe SnowPiece.NOSE
    }

    "standing inside the nose interaction still lets a builder point directly at either arm" {
        val shape = SnowBuild(java.util.UUID.randomUUID(), JobPoint(15.5, 70.125, 14.2737), mockk(relaxed = true), 0)
        shape.phase = SnowPhase.PLACED
        shape.stack = SnowStack(listOf(1.0, 1.0464241784346664, 1.1698602559509803))
        shape.yaw = Math.PI
        shape.pieces += SnowPiece.NOSE
        every { shape.scene.parts } answers { OriginSnowFigure.body(shape.base, shape.stack, shape.yaw, shape.pieces) }
        val eye = shape.socket(SnowPiece.NOSE).copy(z = 13.6158)
        for (arm in listOf(SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM)) {
            val ray = (shape.socket(arm) - eye).vector().normalize()
            shape.aimed(eye, ray, null, 5.0) shouldBe arm
            shape.aimed(eye, ray, Material.STICK, 4.5) shouldBe arm
            shape.aimed(eye, ray, Material.CARROT, 4.5) shouldBe null
            shape.pieces += arm
            shape.aimed(eye, ray, null, 5.0) shouldBe null
        }
    }

    "a repeat on the near eye cannot buy a second eye through it or dress the neck after a nose" {
        val shape = SnowBuild(java.util.UUID.randomUUID(), JobPoint(.0, 70.0, .0), mockk(relaxed = true), 0)
        shape.phase = SnowPhase.PLACED
        shape.stack = SnowStack(listOf(1.0, 1.0, 1.0))
        every { shape.scene.parts } answers { OriginSnowFigure.body(shape.base, shape.stack, shape.yaw, shape.pieces) }
        val eye = shape.base.offset(1.5, 1.62, .65)
        val marker = OriginSnowFigure.marker(shape.base, shape.stack, shape.yaw, SnowPiece.RIGHT_EYE)
        val ray = (marker.at.offset(dz = marker.depth / 2) - eye).vector().normalize()
        shape.aimed(eye, ray, Material.STONE, 4.5) shouldBe SnowPiece.RIGHT_EYE
        shape.pieces += SnowPiece.RIGHT_EYE
        shape.aimed(eye, ray, Material.STONE, 4.5) shouldBe null
        val glint = shape.scene.parts.single { it.key == "glint-1" }
        shape.aimed(eye, (glint.at.offset(dz = glint.depth / 2) - eye).vector().normalize(),
            Material.STONE, 4.5) shouldBe null
        shape.pieces += SnowPiece.entries.filter { it.material != Material.RED_WOOL }
        for (z in listOf(.87, 2.65)) {
            val front = shape.base.offset(dy = 1.62, dz = z)
            shape.aimed(front, (shape.socket(SnowPiece.NOSE) - front).vector().normalize(), null, 5.0) shouldBe null
        }
        val tip = shape.scene.parts.single { it.key == "carrot-tip" }
        val close = shape.base.offset(dy = 1.62, dz = 1.40)
        shape.aimed(close, (tip.localPoint(.0, .0, tip.depth / 2) - close).vector().normalize(), null, 5.0) shouldBe null
    }

    "rotating a wide ball to face its builder cannot embed the corner of the shell in a wall" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                val player = object : PlayerMock(paper.server, "Builder") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also(paper.server::addPlayer)
                val base = JobPoint(6.19, 70.0, 6.5)
                val snow = mockk<Snow> {
                    every { material } returns Material.SNOW
                    every { layers } returns 3
                    every { clone() } answers { this@mockk }
                }
                world.getBlockAt(6, 70, 3).setBlockData(snow, false)
                val roof = world.getBlockAt(6, 72, 3).apply { type = Material.STONE }
                val street = OriginSnowGround(world)
                val below = JobPoint(6.5, 70.375, 3.5)
                val push = JobPoint(.0, .0, .2)
                street.step(player, below, push, 1.60, null) shouldBe null
                roof.type = Material.AIR
                check(street.step(player, below, push, 1.60, null) != null)
                val wall = world.getBlockAt(7, 70, 6).apply { type = Material.STONE }
                val point = Location(world, base.x + .618, 70.0, base.z + 1.902)
                point.direction = base.offset(dy = .8).vector().subtract(point.toVector().setY(70.0 + player.eyeHeight))
                player.teleport(point)
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    game.begin(player, base) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    ball.stack = SnowStack(listOf(1.6))
                    ball.draw()
                    game.click(player, rightClick = true) shouldBe true
                    game.carried(player.uniqueId) shouldBe ball
                    world.aimFloor(player, base)
                    game.click(player, rightClick = true) shouldBe true
                    game.carried(player.uniqueId) shouldBe ball
                    wall.type = Material.AIR
                    game.click(player, rightClick = true) shouldBe true
                    ball.phase shouldBe SnowPhase.PLACED
                    ball.base shouldBe base
                }
            }
        }
    }

    "a full square still allows the owner to bring a larger head to an existing base" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val world = SnowStreet().also { it.name = GUILD_WORLD; paper.server.addWorld(it); it.getChunkAt(0, 0) }
                fun builder(i: Int) = object : PlayerMock(paper.server, "Builder$i") {
                    override fun isChunkSent(chunkKey: Long) = true
                }.also { paper.server.addPlayer(it); it.teleport(Location(world, 13.5, 70.0, 15.0)) }
                val players = List(8, ::builder)
                OriginSnowSculptures(world, mockk(relaxed = true)).use { game ->
                    val base = (0 until 24).map { i ->
                        val player = players[i / 3]
                        game.begin(player, JobPoint(1.75 + (i % 6) * 2.35, 70.0, 1.70 + (i / 6) * 2.35)) shouldBe true
                        requireNotNull(game.rolling(player.uniqueId)).apply {
                            stack = SnowStack(listOf(1.0))
                            phase = SnowPhase.PLACED
                            draw()
                        }
                    }.last()
                    val player = players.last()
                    val start = base.base.offset(dz = 4.5)
                    game.begin(builder(8), start) shouldBe false
                    game.begin(player, start) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    ball.stack = SnowStack(listOf(1.60))
                    ball.draw()
                    player.aimAt(ball.center)
                    game.click(player, rightClick = true) shouldBe true
                    game.carried(player.uniqueId) shouldBe ball
                    world.aimFloor(player, start)
                    game.click(player, rightClick = true) shouldBe true
                    game.carried(player.uniqueId) shouldBe ball
                    world.aimedSnow = null
                    player.aimAt(base.center, base.base.offset(dz = 2.6).inWorld(world))
                    game.click(player, rightClick = true) shouldBe true
                    game.rolling(player.uniqueId) shouldBe null
                    game.carried(player.uniqueId) shouldBe null
                    base.stack.sizes shouldBe listOf(1.0, 1.60)
                }
            }
        }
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
                    fun aim(point: JobPoint, z: Double = player.location.z) =
                        player.aimAt(point, Location(world, 6.5, 70.0, z))
                    aim(top.jobPoint(), 2.5)
                    OriginSnowGround(world).fits(player, top.jobPoint(), .7, .7) shouldBe true
                    OriginSnowGame(world, renderer, { if (it == snow) 1 else null }) { null }.use { game ->
                        val id = player.uniqueId
                        fun tick(n: Int = 4) = repeat(n) { game.tick() }
                        fun click(block: Boolean = false, hand: EquipmentSlot = EquipmentSlot.HAND,
                            rightClick: Boolean = action.isRightClick) {
                            val button = if (block) action else if (rightClick) Action.RIGHT_CLICK_AIR else Action.LEFT_CLICK_AIR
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
                        fun roll(ball: SnowBuild, pushes: Int) {
                            repeat(pushes) {
                                aim(ball.center, ball.base.z - 2.0)
                                click(rightClick = action.isRightClick && !ball.ready)
                                tick(5)
                            }
                            aim(ball.center, ball.base.z - 2.65)
                            tick()
                            ball.ready shouldBe true
                            check(ball.spin > 0)
                        }
                        val carryHand = if (action.isRightClick) EquipmentSlot.OFF_HAND else EquipmentSlot.HAND
                        fun lift(ball: SnowBuild) {
                            aim(ball.center, ball.base.z - 2.65)
                            click(hand = carryHand, rightClick = true)
                            tick()
                            game.sculptures.rolling(id) shouldBe null
                            game.sculptures.carried(id) shouldBe ball
                            ball.ready shouldBe false
                        }
                        verify(exactly = 0) { renderer.spawnText(any(), any()) }
                        val shell = displays.takeLast(build.scene.parts.size)
                        roll(build, 8)
                        check(build.diameter > 1.0 && build.diameter < 1.6)
                        val size = build.diameter
                        val floor = build.base
                        lift(build)
                        shell.forEach { display -> verify(exactly = 1) { display.attachTo(player) } }
                        verify(exactly = 1) { label.remove() }
                        world.aimFloor(player, floor)
                        click(hand = carryHand, rightClick = true)
                        world.aimedSnow = null
                        tick()
                        game.sculptures.carried(id) shouldBe null
                        build.phase shouldBe SnowPhase.PLACED
                        shell.dropLast(1).forEach { display -> verify(exactly = 1) { display.detach() } }
                        verify(exactly = 1) { shell.last().remove() } // The ice fleck is only on a loose ball.
                        check(build.base.near(floor, .00001))
                        build.diameter shouldBe size
                        build.stack.sizes shouldBe listOf(size)
                        build.scene.parts.size shouldBe 10
                        build.canDress shouldBe false
                        build.complete shouldBe false
                        val inventory = player.inventory
                        inventory.setItemInMainHand(ItemStack(Material.CARROT))
                        aim(build.center)
                        click()
                        build.pieces.isEmpty() shouldBe true
                        inventory.itemInMainHand.amount shouldBe 1
                        inventory.setItemInMainHand(null)
                        fun another(pushes: Int): SnowBuild {
                            world.aimedSnow = RayTraceResult(top.toVector(), snow, BlockFace.UP)
                            aim(top.jobPoint(), 2.5)
                            repeat(4) {
                                click(it == 0)
                                tick()
                            }
                            world.aimedSnow = null
                            val ball = requireNotNull(game.sculptures.rolling(id))
                            roll(ball, pushes)
                            lift(ball)
                            aim(build.center, build.base.z - 2.65)
                            return ball
                        }
                        val next = another(6)
                        // A blocked placement leaves the foundation intact and the ball in hand.
                        world.obstruction = RayTraceResult(player.eyeLocation.toVector().add(Vector(.0, .0, .3)))
                        click(rightClick = true)
                        tick()
                        world.obstruction = null
                        build.stack.sizes shouldBe listOf(size)
                        game.sculptures.carried(id) shouldBe next
                        click(rightClick = true)
                        tick()
                        build.stack.sizes shouldBe listOf(size, next.diameter)
                        game.sculptures.carried(id) shouldBe null
                        build.canDress shouldBe false
                        build.canAddBall shouldBe true
                        val third = another(5)
                        click(hand = carryHand, rightClick = true)
                        tick()
                        game.sculptures.carried(id) shouldBe null
                        build.stack.sizes shouldBe listOf(size, next.diameter, third.diameter)
                        build.canAddBall shouldBe false
                        build.canDress shouldBe true
                        val originalSizes = build.stack.sizes
                        aim(build.socket(SnowPiece.NOSE), build.base.z - 2.65)
                        inventory.setItemInMainHand(ItemStack(Material.STICK))
                        click()
                        build.pieces.isEmpty() shouldBe true
                        val named = ItemStack(Material.CARROT, 2).apply { editMeta { it.displayName(Component.text("Keepsake")) } }
                        val emptyHand = mode == GameMode.CREATIVE && action.isLeftClick
                        if (emptyHand) {
                            // An unattended ball elsewhere must not disarm every marker in Creative.
                            game.sculptures.begin(player, JobPoint(13.5, 70.0, 1.5)) shouldBe true
                        }
                        if (mode == GameMode.SURVIVAL) {
                            inventory.setItemInMainHand(null)
                            click()
                            tick()
                            build.pieces.isEmpty() shouldBe true
                            inventory.setItemInMainHand(named)
                            click()
                            tick()
                            build.pieces.isEmpty() shouldBe true
                            inventory.itemInMainHand.isSimilar(named) shouldBe true
                        }
                        for (piece in SnowPiece.entries) {
                            // Aim at the visible front face from normal pushing distance, not just at the centre.
                            val marker = OriginSnowFigure.markers(build.base, build.stack, build.yaw, setOf(piece)).single()
                            val z = when (piece) {
                                SnowPiece.NOSE -> if (action.isLeftClick) .87 else 1.50
                                SnowPiece.LEFT_ARM -> .40
                                SnowPiece.RIGHT_ARM -> .228
                                else -> 2.65
                            }
                            aim(marker.at.offset(dz = -marker.depth / 2), build.base.z - z)
                            val item = if (piece == SnowPiece.NOSE && mode == GameMode.CREATIVE) named else ItemStack(piece.material, 2)
                            inventory.setItemInMainHand(if (emptyHand) null else item)
                            click(hand = EquipmentSlot.OFF_HAND)
                            world.obstruction = RayTraceResult(player.eyeLocation.toVector().add(Vector(.0, .0, .3)))
                            click()
                            world.obstruction = null
                            check(piece !in build.pieces) { "Unexpected $piece before placement: ${build.pieces}" }
                            if (emptyHand) inventory.itemInMainHand.type.isAir shouldBe true
                            else inventory.itemInMainHand.amount shouldBe 2
                            click()
                            click()
                            tick()
                            click()
                            tick()
                            check(piece in build.pieces && build.pieces.size == piece.ordinal + 1) {
                                "Click or repeat on $piece produced ${build.pieces}"
                            }
                            if (emptyHand) inventory.itemInMainHand.type.isAir shouldBe true
                            else {
                                inventory.itemInMainHand.amount shouldBe if (mode == GameMode.CREATIVE) 2 else 1
                                if (mode == GameMode.CREATIVE) inventory.itemInMainHand.isSimilar(item) shouldBe true
                            }
                            build.canAddBall shouldBe false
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
                        verify(exactly = 3) {
                            renderer.spawnText(any(), match {
                                val text = PlainTextComponentSerializer.plainText().serialize(it)
                                text.endsWith("Взять ком") || text.endsWith("Pick up the ball")
                            })
                        }
                        verify(exactly = 3) { label.showTo(id) }
                        verify(exactly = 3) { label.remove() }
                        repeat(15) { game.sculptures.grow(player, build) }
                        check(kotlin.math.abs(build.diameter - (size + 17 * .045)) < 1e-8)
                        originalSizes.zip(build.stack.sizes).forEach { (before, after) ->
                            check(kotlin.math.abs(after / before - build.diameter / size) < 1e-8)
                        }
                        game.sculptures.leave(id)
                        game.sculptures.active shouldBe true
                        // The nearer decorated figure must block a click on the far one's empty nose.
                        val peer = object : PlayerMock(paper.server, "Helper") {
                            override fun isChunkSent(chunkKey: Long) = true
                        }.also(paper.server::addPlayer)
                        val site = build.base.offset(dz = -3.0)
                        peer.teleport(site.offset(dz = -1.5).inWorld(world))
                        game.sculptures.begin(peer, site) shouldBe true
                        val other = requireNotNull(game.sculptures.rolling(peer.uniqueId))
                        other.stack = SnowStack(listOf(1.15, 1.0, 1.0))
                        other.yaw = .0
                        other.phase = SnowPhase.PLACED
                        other.draw()
                        peer.inventory.setItemInMainHand(ItemStack(Material.CARROT))
                        val far = build.base.z + 1.15
                        val target = other.socket(SnowPiece.NOSE)
                        peer.aimAt(target, Location(world, 6.5, 70.0, far))
                        check(peer.eyeLocation.distance(target.inWorld(world)) < 4.5)
                        game.sculptures.click(peer, rightClick = true) shouldBe false
                        other.pieces.isEmpty() shouldBe true
                        peer.inventory.itemInMainHand.type shouldBe Material.CARROT
                        peer.aimAt(target, site.offset(dz = 1.5).inWorld(world))
                        game.sculptures.click(peer, rightClick = true) shouldBe true
                        other.pieces shouldBe setOf(SnowPiece.NOSE)
                        peer.inventory.itemInMainHand.type.isAir shouldBe true
                    }
                    displays.forEach { model -> verify(exactly = 1) { model.remove() } }
                }
            }
        }
    }
})
