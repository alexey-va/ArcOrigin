package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import org.joml.Vector3f
import ru.arc.core.PaperArcRuntime
import ru.arc.core.Tasks
import ru.arc.origin.scene.OriginScenePoint
import ru.arc.paper.display.PaperPacketDisplays
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Level
import kotlin.math.abs

class PaperCartProbe : JavaPlugin() {
    private var schedulerInstalled = false

    override fun onEnable() {
        check(java.lang.Boolean.getBoolean("arcorigin.cartProbe"))
        check(server.minecraftVersion == "26.3") { "Expected Minecraft 26.3, got ${server.minecraftVersion}" }
        val world = requireNotNull(server.getWorld("cart-probe"))
        for (x in 0..2) for (z in 0..2) world.addPluginChunkTicket(x, z, this)
        PaperArcRuntime.installScheduling(this)
        schedulerInstalled = true
        val checks = sequence {
            checkHauling(world)
            checkCleaning(world)
            yield(Unit)
        }.iterator()
        server.scheduler.runTaskTimer(this, Runnable {
            try {
                if (checks.hasNext()) {
                    checks.next()
                } else {
                    logger.info("ARCORIGIN_CART_PROBE_OK forge=view,wall,delivery stable=height,cart,three-portions,home")
                    server.shutdown()
                }
            } catch (failure: Throwable) {
                logger.log(Level.SEVERE, "ARCORIGIN_CART_PROBE_FAILED", failure)
                server.shutdown()
            }
        }, 1L, 1L)
    }

    override fun onDisable() {
        if (schedulerInstalled) Tasks.reset()
    }

    private suspend fun SequenceScope<Unit>.checkHauling(world: World) {
        floor(world, 3..13, 3..26, 69)
        for (x in 4..12) for (y in 70..72) world.getBlockAt(x, y, 16).setType(Material.STONE, false)
        val wall = world.getBlockAt(8, 70, 16)
        check(wall.collisionShape.boundingBoxes.isNotEmpty())
        check(world.getBlockAt(8, 70, 12).collisionShape.boundingBoxes.isEmpty())

        val worker = CartWorker(Location(world, 8.5, 70.0, 7.5, 0f, 0f))
        val layout = cartLayout(8.5, 8.5)
        val cart = OriginOddJobCart(layout, { ItemStack.of(Material.MINECART) },
            { PaperPacketDisplays(this@PaperCartProbe, "origin-probe-haul") }, currentTick = Bukkit::getCurrentTick)
        val request = UUID.randomUUID()
        cart.use {
            cart.sync(worker.player, request, true, List(3) { originForgeCargoPieces(OriginForgeCargo.COPPER) }, false)
            fun point() = requireNotNull(cart.point(worker.id, request))
            worker.pose.z = 10.5
            await("cart follows view instead of the worker's body", { "point=${point()}, grounded=${cart.grounded(worker.id, request)}" }) {
                cart.follow(worker.player, request)
                val point = point()
                cart.grounded(worker.id, request) && abs(point.x - 8.5) < 0.1 && abs(point.z - 11.5) < 0.1
            }
            repeat(28) {
                worker.pose.z += 0.18
                yield(Unit)
                cart.follow(worker.player, request)
                check(point().z < 16.0) { "Loaded cart entered the wall: ${point()}" }
            }
            check(point().z > 13.0) { "Loaded cart did not reach the wall: ${point()}" }
            for (x in 4..12) for (y in 70..72) world.getBlockAt(x, y, 16).setType(Material.AIR, false)
            await("the same input moves the cart through the opened lane") {
                cart.follow(worker.player, request)
                point().z > 16.3 && cart.grounded(worker.id, request)
            }
        }

        // The forge intentionally checks the player's delivery pad, while stable parking checks the cart.
        OriginOddJobForge(layout, { ItemStack.of(Material.MINECART) },
            { PaperPacketDisplays(this@PaperCartProbe, "origin-probe-delivery") }).use { forge ->
            val delivery = Location(world, 8.5, 70.0, 12.5)
            val pad = OriginOddJobStation(delivery, world.getBlockAt(8, 69, 12), setOf(Material.STONE), emptyList(), null)
            worker.pose.z = 7.5
            val order = CartOrder(worker.id, OriginOddJobVariant.HAUL_COPPER)
            forge.sync(worker.player, order.advance(OriginOddJobAction.PICKUP, OriginOddJobStage.HAUL_LOAD))
            forge.sync(worker.player, order.advance(OriginOddJobAction.LOAD, OriginOddJobStage.HAUL_ATTACH))
            forge.sync(worker.player, order.advance(OriginOddJobAction.ATTACH_CART, OriginOddJobStage.HAUL_PUSH))
            check(!forge.tick(worker.player, order.job, pad)) { "Forge delivery accepted a worker outside the pad" }
            worker.pose.z = delivery.z
            yield(Unit)
            check(forge.tick(worker.player, order.job, pad)) { "Forge delivery rejected a worker inside the pad" }
            order.advance(OriginOddJobAction.CART_ARRIVE, OriginOddJobStage.HAUL_UNLOAD)
            forge.sync(worker.player, order.advance(OriginOddJobAction.UNLOAD, OriginOddJobStage.PAYOUT))
        }
    }

    private suspend fun SequenceScope<Unit>.checkCleaning(world: World) {
        floor(world, 18..31, 3..28, 69)
        floor(world, 21..27, 12..17, 73)
        val home = cartLayout(24.5, 8.5)
        val stall = OriginStableCleaningStall(point(24.5, 14.5), listOf(point(21.5, 17.5), point(22.5, 17.5), point(23.5, 17.5)))
        val unload = point(24.5, 23.5)
        val fixture = OriginStableCleaningLayout(home, unload, mapOf(422 to stall))
        val worker = CartWorker(Location(world, 24.5, 70.0, 7.5, 0f, 0f))
        val order = CartOrder(worker.id, OriginOddJobVariant.YARD_CLEANUP)
        OriginOddJobStableCleaning(fixture, { ItemStack.of(Material.MINECART) },
            { PaperPacketDisplays(this@PaperCartProbe, "origin-probe-cleaning") }).use { cleaning ->
            check(cleaning.available(world))
            fun move(action: OriginOddJobAction, stage: OriginOddJobStage) {
                cleaning.sync(worker.player, order.advance(action, stage))
            }
            fun cartPoint(): Location = requireNotNull(cleaning.station(worker.id, order.job)).point
            cleaning.sync(worker.player, order.job)
            move(OriginOddJobAction.PICKUP, OriginOddJobStage.CLEAN_CART)
            move(OriginOddJobAction.ATTACH_CART, OriginOddJobStage.CLEAN_PUSH)

            worker.pose = Location(world, 24.5, 74.0, 13.5, 0f, 0f)
            await("cart reaches the upper floor and must not park over the pad") {
                check(cleaning.tick(worker.player, order.job) == null)
                val at = cartPoint()
                abs(at.y - 74.65) < 0.1 && abs(at.x - stall.cart.x) < 0.1 && abs(at.z - stall.cart.z) < 0.1
            }

            worker.pose = Location(world, 24.5, 70.0, 14.5, -90f, 0f)
            await("player inside the pad cannot park a cart outside it") {
                check(cleaning.tick(worker.player, order.job) == null)
                val at = cartPoint()
                abs(at.y - 70.65) < 0.1 && at.x > 25.4
            }
            worker.pose = Location(world, 25.5, 70.0, 14.5, 90f, 0f)
            await("cart parks on the ground while the player stands outside the pad") {
                cleaning.tick(worker.player, order.job) == OriginOddJobAction.PARK_CART
            }
            check(cleaning.canPark(worker.id, order.job))
            move(OriginOddJobAction.PARK_CART, OriginOddJobStage.CLEAN_SCOOP)
            repeat(3) { index ->
                check(abs(cartPoint().x - stall.piles[index].x) < 0.001) { "Next scoop must target the next portion" }
                move(OriginOddJobAction.SCOOP, OriginOddJobStage.CLEAN_LOAD)
                move(OriginOddJobAction.LOAD, if (index == 2) OriginOddJobStage.CLEAN_CART else OriginOddJobStage.CLEAN_SCOOP)
                check(order.job.cleaning?.collected == index + 1)
            }
            move(OriginOddJobAction.ATTACH_CART, OriginOddJobStage.CLEAN_PUSH)
            worker.pose = Location(world, unload.x, unload.y, unload.z - 1.0, 0f, 0f)
            await("loaded cart reaches the unloading pad") {
                cleaning.tick(worker.player, order.job) == OriginOddJobAction.CART_ARRIVE
            }
            move(OriginOddJobAction.CART_ARRIVE, OriginOddJobStage.CLEAN_UNLOAD)
            move(OriginOddJobAction.UNLOAD, OriginOddJobStage.CLEAN_RETURN)
            check(cleaning.tick(worker.player, order.job) == null) { "The empty cart must still return home" }
            worker.pose = Location(world, 24.75, 70.0, 7.5, 0f, 0f)
            await("empty cart returns home") {
                cleaning.tick(worker.player, order.job) == OriginOddJobAction.CART_ARRIVE
            }
            move(OriginOddJobAction.CART_ARRIVE, OriginOddJobStage.CLEAN_PARK)
            check(abs(cartPoint().x - home.start.x) < 0.001 && abs(cartPoint().z - home.start.z) < 0.001) {
                "The automatically parked cart must be centered at home"
            }
            check(cleaning.tick(worker.player, order.job) == OriginOddJobAction.PARK_CART)
            move(OriginOddJobAction.PARK_CART, OriginOddJobStage.CLEAN_TOOL_RETURN)
            move(OriginOddJobAction.GEAR, OriginOddJobStage.RETURN)
            cleaning.clear(worker.id, order.job.id)
        }
    }

    private suspend fun SequenceScope<Unit>.await(description: String, details: () -> String = { "" }, reached: () -> Boolean) {
        repeat(60) {
            yield(Unit)
            if (reached()) return
        }
        error("Cart did not reach the expected state: $description. ${details()}")
    }

    private fun floor(world: World, xs: IntRange, zs: IntRange, y: Int) {
        for (x in xs) for (z in zs) world.getBlockAt(x, y, z).setType(Material.STONE, false)
    }

    private fun point(x: Double, z: Double) = OriginScenePoint(x, 70.0, z, 0f, 0f, false)

    private fun cartLayout(x: Double, z: Double) = OriginForgeCartLayout(
        OriginWorkshopPoint(x, 70.0, z), 180f, "test:cart", Vector3f(3f), 0.5625, ItemDisplay.ItemDisplayTransform.GROUND,
    )

    private class CartOrder(private val worker: UUID, variant: OriginOddJobVariant) {
        private val progress = OriginOddJobsProgress(240_000L, false)
        private val offer = OriginOddJobOffer(UUID.randomUUID(), variant, 1, false)
        var job = requireNotNull(progress.begin(worker, offer, 1_000L, Long.MAX_VALUE, null, offer.kind))
            private set

        fun advance(action: OriginOddJobAction, stage: OriginOddJobStage): OriginOddJobSession {
            val result = progress.act(worker, action, 2_000L, 1)
            check(result is OriginOddJobStep.Changed) { "Order at ${job.stage} rejected $action: $result" }
            job = result.job
            check(job.stage == stage) { "$action reached ${job.stage}, expected $stage" }
            return job
        }
    }

    // Prescribed player input only. Paper owns the world, shapes and ticks.
    private class CartWorker(var pose: Location) {
        val id: UUID = UUID.randomUUID()
        val player: Player = Player::class.java.cast(Proxy.newProxyInstance(
            Player::class.java.classLoader, arrayOf(Player::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getUniqueId" -> id
                "getWorld" -> pose.world
                "getLocation" -> pose.clone()
                "getBodyYaw" -> 90f
                "getHeight" -> 1.8
                "isSneaking" -> false
                "playSound", "swingMainHand" -> null
                else -> error("Unexpected probe player call ${method.name}")
            }
        })
    }
}
