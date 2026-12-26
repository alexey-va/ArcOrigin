package ru.arc.origin.scene

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.util.BoundingBox
import ru.arc.npc.NpcRouteCell
import ru.arc.npc.findNpcGridPath
import ru.arc.npc.isNpcRouteSupportBoxAllowed
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.floor

class MountYardPlanTest : FreeSpec({
    lateinit var yard: OriginSceneDefinition

    beforeSpec {
        val root = Files.createTempDirectory("mount-yard-plan")
        try {
            MockBukkitTestRuntime.open().use {
                yard = OriginScenePlan.load(root).scene("mount-yard")
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    fun cycle(name: String) = yard.cycles.single { it.id == name }

    "mounted patrols cross separate crop fields in both directions and finish at home" {
        fun patrol(name: String, rider: Int, horse: Int): Set<NpcRouteCell> {
            val route = cycle(name)
            route.steps.first() shouldBe OriginSceneStep.Mount(rider, horse)
            route.steps.none { it is OriginSceneStep.Dismount } shouldBe true
            (route.cooldownMillis.last <= 3_000) shouldBe true
            val moves = route.steps.filterIsInstance<OriginSceneStep.Move>()
            moves.map { it.actorId }.toSet() shouldBe setOf(horse)
            val profile = yard.routeProfiles.getValue(moves.map { it.routeProfile }.distinct().single())
            profile.allowedSupportMaterials shouldBe setOf(Material.FARMLAND)
            profile.surfaceSearchRange shouldBe 2
            profile.maximumStepHeight shouldBe 1.0
            val farmland = BoundingBox(0.0, 0.0, 0.0, 1.0, 15.0 / 16.0, 1.0)
            isNpcRouteSupportBoxAllowed(Material.FARMLAND, farmland, profile) shouldBe true
            val home = yard.actors.getValue(horse).home
            yard.actors.getValue(rider).home shouldBe home
            val points = moves.map { yard.anchors.getValue(it.anchor) }
            points.last() shouldBe home
            val outward = listOf(home) + points.take(points.size / 2)
            outward.last() shouldBe home
            points.drop(points.size / 2) shouldBe outward.asReversed().drop(1)
            val cells = outward.map { it.cell() }.toSet()
            (cells.size >= 8) shouldBe true
            cells.forEach { profile.allows(it) shouldBe true }
            val length = outward.zipWithNext().sumOf { (a, b) -> abs(a.x - b.x) + abs(a.z - b.z) }
            (length >= 40.0) shouldBe true
            return cells
        }
        val west = patrol("iney-patrol", 412, 413)
        val east = patrol("bay-patrol", 414, 415)
        west.intersect(east) shouldBe emptySet()
    }

    "both paddock horses can graze and return without using the other pen" {
        val paddocks = listOf(
            Triple("buran-paddock", 422, "west-pen"),
            Triple("ryzhik-paddock", 423, "east-pen"),
        )
        for ((id, horse, profileId) in paddocks) {
            val steps = cycle(id).steps
            val moves = steps.filterIsInstance<OriginSceneStep.Move>()
            val profile = yard.routeProfiles.getValue(profileId)
            profile.snapRadius shouldBe 1
            moves.forEach {
                it.actorId shouldBe horse
                it.routeProfile shouldBe profileId
                profile.allows(yard.anchors.getValue(it.anchor).cell()) shouldBe true
            }
            val home = yard.actors.getValue(horse).home
            val graze = steps.indexOf(OriginSceneStep.Pose(horse, OriginScenePose.HORSE_GRAZE))
            val stand = steps.indexOf(OriginSceneStep.Pose(horse, OriginScenePose.STAND))
            (graze > 0 && stand > graze && stand < steps.indexOf(moves.last())) shouldBe true
            val grazingSpot = steps.take(graze).filterIsInstance<OriginSceneStep.Move>().last()
            (yard.anchors.getValue(grazingSpot.anchor).cell() != home.cell()) shouldBe true
            steps.subList(graze + 1, stand).any { it is OriginSceneStep.Wait && it.ticks > 0 } shouldBe true
            yard.anchors.getValue(moves.last().anchor) shouldBe home
        }
    }

    "the caravan retraces two distinct lanes and can reach every stop without entering either pen" {
        val groups = cycle("caravan-preparation").steps.filterIsInstance<OriginSceneStep.MoveGroup>()
        val route = yard.routeProfiles.getValue("caravan")
        route.allows(NpcRouteCell(67, -139)) shouldBe false // post beside the loading bay
        for (pen in listOf("west-pen", "east-pen")) {
            val bounds = yard.routeProfiles.getValue(pen).bounds
            for (x in bounds.minX..bounds.maxX) for (z in bounds.minZ..bounds.maxZ) {
                route.allows(NpcRouteCell(x, z)) shouldBe false
            }
        }
        groups.forEach {
            it.actorIds shouldBe listOf(441, 442)
            yard.routeProfiles.getValue(it.routeProfile) shouldBe route
        }
        for (lane in 0..1) {
            val stops = groups.map { yard.anchors.getValue(it.targetAnchors[lane]).cell() }
            val circuit = listOf(stops.last()) + stops
            (circuit.toSet().size >= 5) shouldBe true
            circuit shouldBe circuit.asReversed()
            // Check the route constraints in the packaged plan without inventing world obstacles.
            for ((from, to) in circuit.zipWithNext()) {
                findNpcGridPath(from, listOf(to), route) { true }?.last() shouldBe to
            }
        }
        groups.forEach { group ->
            group.targetAnchors.map { yard.anchors.getValue(it).cell() }.distinct().size shouldBe 2
        }
    }

    "the packer looks at the pad on the donkey while loading and unloading" {
        val steps = cycle("caravan-preparation").steps
        val pad = steps.filterIsInstance<OriginSceneStep.BlockDisplay>().single { it.key == "cargo-pad" }
        pad.followActorId shouldBe 442
        val stand = yard.anchors.getValue("caravan-animal-load")
        val base = OriginScenePropContract.actorAnchor(
            Location(null, stand.x, stand.y, stand.z, stand.yaw, stand.pitch), pad.followOffset,
        )
        val target = yard.anchors.getValue("packing-target")
        (abs(target.x - base.x) < 0.01 && abs(target.z - base.z) < 0.01) shouldBe true
        (abs(target.y - (base.y + pad.scale.y / 2)) < 0.01) shouldBe true
        steps.filterIsInstance<OriginSceneStep.LookAtAnchor>().single { it.actorId == 441 } shouldBe
            OriginSceneStep.LookAtAnchor(441, "packing-target", trackHeight = true)
        steps.filterIsInstance<OriginSceneStep.Swing>().filter { it.actorId == 441 }
            .map { it.feedbackAnchor } shouldBe List(8) { "packing-target" }
    }

    "native animal poses match the actors available in the yard" {
        val actors = yard.cycles.flatMap { it.steps }.filterIsInstance<OriginSceneStep.Pose>()
            .groupBy { it.pose }
        fun performers(pose: OriginScenePose) = actors.getValue(pose).map { it.actorId }.toSet()
        performers(OriginScenePose.SIT) shouldBe setOf(443, 444) // cat and dog
        performers(OriginScenePose.CAT_LIE) shouldBe setOf(443)
        performers(OriginScenePose.HORSE_GRAZE) shouldBe setOf(422, 423, 442) // both horses and the donkey
    }

    "each saddle part moves from the bench to the saddler to the rack and is then removed once" {
        val steps = cycle("saddler-work").steps
        val parts = steps.filterIsInstance<OriginSceneStep.BlockDisplay>().groupBy { it.key }
        parts.size shouldBe 19
        for (seat in parts.getValue("saddle-seat").filter { it.surface != null }) {
            val surface = yard.propSurfaces.getValue(requireNotNull(seat.surface))
            (abs(surface.lookTargetOffsetY - (seat.offset.y + seat.scale.y / 2)) < 0.01) shouldBe true
        }
        val carried = parts.values.flatten().filter { it.followActorId != null }
        carried.all { it.offset == OriginSceneVector.ZERO && it.followOffset != OriginSceneVector.ZERO } shouldBe true
        carried.map { it.followOffset }.toSet().size shouldBe parts.size
        val removed = steps.filterIsInstance<OriginSceneStep.RemoveDisplay>()
        removed.map { it.key }.sorted() shouldBe parts.keys.sorted()
        for ((key, changes) in parts) {
            changes.map { it.surface } shouldBe listOf("saddler-bench", null, "saddle-rack")
            changes.map { it.followActorId } shouldBe listOf(null, 369, null)
            (steps.indexOf(changes.last()) < steps.indexOf(OriginSceneStep.RemoveDisplay(key))) shouldBe true
        }
    }
})

private fun OriginScenePoint.cell() = NpcRouteCell(floor(x).toInt(), floor(z).toInt())
