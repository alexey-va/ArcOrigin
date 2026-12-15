package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs

class OriginWaiterFoodTest : StringSpec({
    "guests have stable favourites covering all three meals in each venue" {
        for (ids in listOf(416..420, 433..436)) {
            ids.map(::waiterFavourite).toSet() shouldBe setOf("fish", "egg", "steak")
            ids.reversed().map(::waiterFavourite).reversed() shouldBe ids.map(::waiterFavourite)
        }
    }

    "garnishes keep their docks and can swap once after the base, with no replay or advance on preview" {
        val config = waiterTestConfig()
        val venue = config.venues.single { it.id == "restaurant" }
        for ((dish, recipe) in config.recipes) for (reverse in listOf(true, false)) {
            val progress = OriginWaiterProgress(180_000, 6_000)
            val player = UUID.randomUUID()
            val order = checkNotNull(progress.begin(player, waiterTarget().copy(dishId = dish), 0,
                OriginWaiterFamily.ASSEMBLED, recipe = recipe, restaurant = true))
            progress.guest(player, 433, venue.id, 1)
            fun serve(id: String, index: Int, commit: Boolean = true) = progress.assemble(
                player, order.id, venue.id, id, index, 2_000, commit = commit, completedAnimation = true)
            serve("herbs", 0) shouldBe OriginWaiterStep.Rejected(OriginWaiterRejection.WRONG_INGREDIENT)
            val base = (serve(dish, 0) as OriginWaiterStep.Changed).job
            val docked = waiterStationChoices(config, venue, base)
            docked.filter { it.next }.map { it.id } shouldBe recipe.drop(1).map { "ingredient:$it" }
            val (first, last) = if (reverse) recipe.drop(1).reversed() else recipe.drop(1)
            serve(first, 1, commit = false)
            progress.current(player, order.id) shouldBe base
            val seasoned = (serve(first, 1) as OriginWaiterStep.Changed).job
            waiterStationChoices(config, venue, seasoned).single() shouldBe docked.single { it.id == "ingredient:$last" }
            serve(first, 1) shouldBe OriginWaiterStep.Rejected(OriginWaiterRejection.STALE_ACTION)
            serve(first, 2) shouldBe OriginWaiterStep.Rejected(OriginWaiterRejection.WRONG_INGREDIENT)
            val ready = (serve(last, 2) as OriginWaiterStep.Changed).job
            ready.stage shouldBe OriginWaiterStage.PICKUP
            ready.assemblyOrder shouldBe listOf(dish, first, last)
            ready.quality shouldBe 100
            progress.finish(player, order.id) shouldBe null
            progress.refresh(player, ready.freshUntil)
            val reset = (progress.remake(player, order.id, venue.staffId, venue.id, ready.freshUntil) as OriginWaiterStep.Changed).job
            reset.assembled shouldBe 0
            reset.assemblyOrder shouldBe recipe
            base.copy(restaurant = false).nextIngredients() shouldBe listOf(recipe[1])
        }
    }

    "the cut, squeeze and sprinkle land on the serving, and drying removes the water" {
        val source = OriginDiningPoint(1.0, 71.015, 0.0, 90f)
        val top = OriginDiningPoint(0.0, 71.04, 0.0, 90f)
        fun pose(ingredient: String, p: Double) = waiterFoodPose(ingredient, source, top, p, "fish")
        pose("lemon", 0.0).pieces.none { it.id.startsWith("juice") } shouldBe true
        val lemon = pose("lemon", 0.53)
        lemon.pieces.any { it.id.startsWith("juice") } shouldBe true
        (lemon.pieces.first().w < pose("lemon", 0.0).pieces.first().w) shouldBe true
        pose("lemon", 1.0).pieces.none { it.id.startsWith("juice") } shouldBe true
        for (id in listOf("potato", "bacon")) {
            for (p in listOf(0.16, 0.39)) {
                val edge = pose(id, p).pieces.single { it.id == "blade" }
                (abs(edge.y - edge.h / 2) < 1e-7) shouldBe true
            }
            pose(id, 1.0).pieces.none { it.id == "blade" } shouldBe true
        }
        pose("herbs", 1.0).pieces.all { it.id.startsWith("pinch") } shouldBe true
        waiterSoap(OriginWaiterWash.RINSE, 1.0).size shouldBe 4
        waiterSoap(OriginWaiterWash.DRY, 0.0) shouldBe waiterSoap(OriginWaiterWash.RINSE, 1.0)
        waiterSoap(OriginWaiterWash.DRY, 0.48) shouldBe emptyList()
        for (ingredient in waiterFood.keys) for (step in 0..32) {
            val (anchor, pieces) = pose(ingredient, step / 32.0)
            pieces.map { it.id }.distinct().size shouldBe pieces.size
            (pieces.size <= 12) shouldBe true
            for (piece in pieces) {
                val tr = piece.transform(anchor)
                val center = tr.leftRotation.transform(Vector3f(tr.scale).mul(0.5f)).add(tr.translation)
                val expected = waiterStationLocal(anchor, piece.x, piece.y, piece.z)
                (abs(anchor.x + center.x - expected.x) + abs(anchor.y + center.y - expected.y) +
                    abs(anchor.z + center.z - expected.z) < 1e-6) shouldBe true
            }
        }
    }

    "the finished portions fit their measured empty plates with cutlery under the scene budget" {
        val top = OriginDiningPoint(0.0, 0.0, 0.0)
        for ((dish, recipe) in waiterTestConfig().recipes) {
            var count = waiterPlaceSetting.size
            for (ingredient in recipe) {
                val (anchor, pieces) = waiterFoodPose(ingredient, top, top, 1.0, dish)
                count += pieces.size
                for (piece in pieces) {
                    val tr = piece.transform(anchor)
                    for (x in listOf(0f, 1f)) for (z in listOf(0f, 1f)) {
                        val corner = tr.leftRotation.transform(Vector3f(x, 0f, z).mul(tr.scale)).add(tr.translation)
                        val edgeX = abs(anchor.x + corner.x)
                        val edgeZ = abs(anchor.z + corner.z)
                        if (dish == "fish") {
                            (edgeX <= 9 * 0.65 / 32 && edgeZ <= 7 * 0.65 / 32) shouldBe true
                        } else {
                            (edgeX <= 6 * 0.65 / 16 && edgeZ <= 6 * 0.65 / 16) shouldBe true
                            (edgeX <= 4 * 0.65 / 16 || edgeZ <= 4 * 0.65 / 16) shouldBe true
                        }
                    }
                }
            }
            (count <= 30) shouldBe true
        }
    }

    "neighbours keep their own counter and one visible composition hands over to the next worker" {
        val paper = MockBukkitTestRuntime.open()
        try {
            val first = paper.addPlayer("FirstCook")
            val second = paper.addPlayer("NextCook")
            val guest = paper.addPlayer("Spectator")
            val config = waiterTestConfig()
            val venue = config.venues.last()
            val layout = config.stations.getValue(venue.id)
            val counter = layout.prep.inWorld(paper.addSimpleWorld(OriginDiningLayout.WORLD))
            listOf(first, second, guest).forEach { it.teleport(counter) }
            val predicates = mutableListOf<(Player) -> Boolean>()
            val renderer = mockk<PaperPacketDisplays>(relaxed = true)
            every { renderer.createAudienceGroup(capture(predicates)) } answers { mockk(relaxed = true) }
            val stations = OriginWaiterStations { renderer }
            fun show(player: Player, stage: OriginWaiterStage) {
                val job = OriginWaiterJob(waiterTarget(venue.id), 0, 180_000, stage,
                    family = OriginWaiterFamily.ASSEMBLED, recipe = config.recipes.getValue("egg"), restaurant = true)
                stations.show(player, job.id, waiterStationChoices(config, venue, job), layout, 0, job) { ItemStack(Material.BOWL) }
            }
            show(first, OriginWaiterStage.ASSEMBLE)
            show(second, OriginWaiterStage.ASSEMBLE)
            val (work1, rack1, work2, rack2) = predicates
            work1(first) shouldBe true
            work2(first) shouldBe false
            work1(second) shouldBe false
            work2(second) shouldBe true
            listOf(work1(guest), work2(guest)) shouldBe listOf(true, false)
            show(first, OriginWaiterStage.WASH)
            listOf(work1(guest), work2(guest)) shouldBe listOf(true, true)
            show(first, OriginWaiterStage.PAYOUT)
            show(second, OriginWaiterStage.PAYOUT)
            listOf(rack1(guest), rack2(guest)) shouldBe listOf(true, false)
            rack1(second) shouldBe false
            rack2(second) shouldBe true
            stations.remove(first.uniqueId)
            rack2(guest) shouldBe true
            stations.close()
        } finally { paper.close() }
    }

    "only the worker sees choices, then the same food becomes public without publishing the glow" {
        val paper = MockBukkitTestRuntime.open()
        try {
            val world = paper.addSimpleWorld(OriginDiningLayout.WORLD)
            val worker = paper.addPlayer("Cook")
            val visitor = paper.addPlayer("Diner")
            val config = waiterTestConfig()
            val venue = config.venues.first()
            val layout = config.stations.getValue(venue.id)
            worker.teleport(layout.prep.inWorld(world).add(0.0, 0.0, 1.75))
            visitor.teleport(worker.location)
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                worker.gameMode = mode
                val renderer = mockk<PaperPacketDisplays>(relaxed = true)
                val blocks = mutableListOf<PacketBlockDisplay>()
                every { renderer.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
                val stations = OriginWaiterStations { renderer }
                val job = OriginWaiterJob(waiterTarget(venue.id).copy(dishId = "fish"), 0, 180_000,
                    stage = OriginWaiterStage.ASSEMBLE, family = OriginWaiterFamily.ASSEMBLED, restaurant = true,
                    recipe = config.recipes.getValue("fish"))
                fun show(ticket: OriginWaiterJob) = stations.show(worker, job.id, waiterStationChoices(config, venue, ticket),
                    layout, ticket.assembled, ticket) { ItemStack(Material.BOWL) }
                show(job)
                show(job)
                blocks.size shouldBe job.recipe.sumOf { waiterFood.getValue(it).size }
                val fish = blocks.first()
                verify { fish.isVisibleByDefault = false; fish.showTo(worker); fish.isGlowing = true }
                verify(exactly = 0) { fish.showTo(visitor) }
                stations.begin(worker, job, "ingredient:fish", layout, 1600, 0) { ItemStack(Material.BOWL) } shouldBe true
                stations.tick(800)
                show(job)
                verify { fish.isVisibleByDefault = true; fish.isGlowing = false }
                stations.aimed(visitor, 4.5) shouldBe null
                stations.tick(1600)
                show(job.copy(assembled = 1))
                verify(exactly = 0) { fish.remove() }
                blocks.size shouldBe job.recipe.sumOf { waiterFood.getValue(it).size }
                stations.close()
                verify(exactly = 1) { fish.remove() }
            }
        } finally { paper.close() }
    }
})
