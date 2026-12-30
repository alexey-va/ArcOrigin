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

    "nearby face and arm markers win over the body angle and the invisible hat or scarf" {
        val shape = SnowBuild(java.util.UUID.randomUUID(), JobPoint(.0, 70.0, .0), mockk(relaxed = true), 0)
        shape.rolling = false
        for (sizes in listOf(listOf(1.0335, 1.1699), listOf(1.2152, 1.12, .896), listOf(1.0, 1.6), listOf(1.5, 1.05, .96))) {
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

    "a repeat on the near eye cannot buy a second eye through it or dress the neck after a nose" {
        val shape = SnowBuild(java.util.UUID.randomUUID(), JobPoint(.0, 70.0, .0), mockk(relaxed = true), 0)
        shape.rolling = false
        shape.stack = SnowStack(listOf(1.0, 1.0))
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
                    game.click(player) shouldBe true
                    ball.rolling shouldBe true
                    wall.type = Material.AIR
                    game.click(player) shouldBe true
                    ball.rolling shouldBe false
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
                            rolling = false
                            draw()
                        }
                    }.last()
                    val player = players.last()
                    val start = base.base.offset(dz = 4.5)
                    game.begin(builder(8), start) shouldBe false
                    game.begin(player, start) shouldBe true
                    val ball = requireNotNull(game.rolling(player.uniqueId))
                    ball.stack = SnowStack(listOf(1.60))
                    fun tryPlace() {
                        ball.draw()
                        val point = player.location
                        point.direction = ball.center.vector().subtract(player.eyeLocation.toVector())
                        player.teleport(point)
                        game.click(player) shouldBe true
                    }
                    tryPlace()
                    ball.rolling shouldBe true
                    ball.base = base.base.offset(dz = 2.6)
                    tryPlace()
                    game.rolling(player.uniqueId) shouldBe null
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
                        fun another(): SnowBuild {
                            world.aimedSnow = RayTraceResult(top.toVector(), snow, BlockFace.UP)
                            aim(top.jobPoint(), 2.5)
                            repeat(4) {
                                click(it == 0)
                                tick()
                            }
                            world.aimedSnow = null
                            val ball = requireNotNull(game.sculptures.rolling(id))
                            repeat(27) {
                                aim(ball.base, player.location.z + .2)
                                tick(1)
                            }
                            check(ball.diameter in .76..1.0)
                            check(ball.canJoin(build))
                            aim(ball.center)
                            return ball
                        }
                        val next = another()
                        // A blocked lift must leave both the foundation and the second ball untouched.
                        world.obstruction = RayTraceResult(player.eyeLocation.toVector().add(Vector(.0, .0, .3)))
                        click()
                        world.obstruction = null
                        build.stack.sizes shouldBe listOf(size)
                        game.sculptures.rolling(id) shouldBe next
                        click()
                        tick()
                        build.stack.sizes shouldBe listOf(size, next.diameter)
                        game.sculptures.rolling(id) shouldBe null
                        build.canDress shouldBe true
                        build.canAddBall shouldBe true
                        val two = action.isLeftClick
                        if (!two) {
                            val third = another()
                            click()
                            tick()
                            game.sculptures.rolling(id) shouldBe null
                            build.stack.sizes shouldBe listOf(size, next.diameter, third.diameter)
                            build.canAddBall shouldBe false
                        }
                        val originalSizes = build.stack.sizes
                        aim(build.socket(SnowPiece.NOSE), build.base.z - 2.65)
                        inventory.setItemInMainHand(ItemStack(Material.STICK))
                        click()
                        build.pieces.isEmpty() shouldBe true
                        val named = ItemStack(Material.CARROT, 2).apply { editMeta { it.displayName(Component.text("Keepsake")) } }
                        val emptyHand = mode == GameMode.CREATIVE && two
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
                                SnowPiece.NOSE -> if (two) .87 else 1.50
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
                        val labels = if (two) 2 else 3
                        verify(exactly = labels) { renderer.spawnText(any(), any()) }
                        verify(exactly = labels) { label.showTo(id) }
                        verify(exactly = labels) { label.remove() }
                        repeat(25) { game.sculptures.grow(player, build) }
                        build.diameter shouldBe 1.9
                        originalSizes.zip(build.stack.sizes).forEach { (before, after) ->
                            check(kotlin.math.abs(after / before - 1.9 / size) < 1e-8)
                        }
                        game.sculptures.leave(id)
                        game.sculptures.active shouldBe true
                        // The nearer decorated figure must block a click on the far one's empty nose.
                        val peer = object : PlayerMock(paper.server, "Helper") {
                            override fun isChunkSent(chunkKey: Long) = true
                        }.also(paper.server::addPlayer)
                        peer.teleport(Location(world, 6.5, 70.0, 6.0))
                        game.sculptures.begin(peer, JobPoint(6.5, 70.0, 7.5)) shouldBe true
                        val other = requireNotNull(game.sculptures.rolling(peer.uniqueId))
                        other.stack = SnowStack(listOf(1.15, .95))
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
