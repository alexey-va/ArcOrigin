package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import kotlin.math.abs

class OriginWorkshopBlueprintTest : FreeSpec({
    val plans = OriginWorkshopWood.entries.flatMap { wood ->
        OriginWorkshopFabric.entries.map { OriginWorkshopBlueprint(wood, it) }
    }

    "all four benches offer the same plans and mention the curtain only when theatre is on" {
        OriginWorkshopFabric.STARS.variant shouldBe 0
        OriginWorkshopFabric.WAVE.variant shouldBe 1
        for (role in OriginWorkshopTableRole.entries) {
            val screen = originWorkshopBlueprintScreen(role, theatre = true) { error("must wait for a click") }
            val local = originWorkshopBlueprintScreen(role, theatre = false) { error("must wait for a click") }
            local.body shouldBe listOf(screen.body.first(), screen.body.last())
            screen.columns shouldBe 2
            screen.buttons.map { it.id.value } shouldBe listOf(
                "workshop_oak_stars", "workshop_oak_wave", "workshop_dark_oak_stars", "workshop_dark_oak_wave",
            )
            screen.buttons.all { it.closeDialogBeforeAction } shouldBe true
            screen.exitButton?.closeDialogBeforeAction shouldBe true
        }
    }

    "every project keeps its timber and fabric through processing without altering the source geometry" {
        for (plan in plans) {
            val drill = originWorkshopBoardPieces(3)
            val finished = plan.style(drill)
            finished.all { it.material == plan.wood.planks } shouldBe true
            finished.map { it.center to it.size } shouldBe drill.map { it.center to it.size }
            drill.all { it.material == Material.OAK_PLANKS } shouldBe true
            plan.style(originWorkshopAssemblerLegPieces(true)).map { it.material } shouldBe
                listOf(plan.wood.leg, Material.IRON_BLOCK)
            plan.style(originWorkshopJoinedTopPieces(2, 2)).first().material shouldBe plan.wood.planks
            plan.style(originWorkshopFinishingPanelPieces(3, 3, 3, 3)).drop(1)
                .all { it.material == plan.wood.finish } shouldBe true
            plan.style(originWorkshopUpholsteryPieces(padded = true)).map { it.material } shouldBe
                listOf(plan.fabric.wool, Material.WHITE_WOOL)
        }
    }

    "blueprints seat the drilled board on the jig and preserve the original recipe on rollback" {
        val role = OriginWorkshopTableRole.CARPENTER
        val dimensions = OriginWorkshopTableDimensions.DEFAULT
        fun recipe(blueprints: Boolean) = originWorkshopGameRecipe(role, "test:chair", dimensions,
            OriginWorkshopMachineTuning(), OriginWorkshopPoint(-7.5, 0.405, 0.30), OriginWorkshopGameRules(),
            blueprints = blueprints)
        val old = recipe(false)
        val current = recipe(true)
        current.timedStages.mapValues { it.value.durationTicks } shouldBe old.timedStages.mapValues { it.value.durationTicks }
        val jig = originWorkshopTablePieces(role, 0).single { it.key == "carpenter-assembly-bed" }
        val board = current.interactions.getValue(OriginWorkshopGameStage.CARRY_BOARD_TO_JIG).target
        old.interactions.getValue(OriginWorkshopGameStage.CARRY_BOARD_TO_JIG).target.y shouldBe jig.y
        (abs(board.y - 0.04 - jig.y - jig.height / 2) < 1e-5) shouldBe true
        for (stage in listOf(OriginWorkshopGameStage.CARRY_LEG_LEFT, OriginWorkshopGameStage.CARRY_LEG_RIGHT)) {
            val leg = current.interactions.getValue(stage).target
            (abs(leg.y - 0.26 - board.y - 0.04) < 1e-5) shouldBe true
        }
    }

    "the white padding has its own control, distinct from the roll of coloured fabric" {
        fun recipe(blueprints: Boolean) = originWorkshopGameRecipe(OriginWorkshopTableRole.UPHOLSTERER,
            "test:sofa", OriginWorkshopTableDimensions.DEFAULT, OriginWorkshopMachineTuning(),
            OriginWorkshopPoint(-7.5, 0.405, 0.30), OriginWorkshopGameRules(), blueprints = blueprints)
        val padding = OriginWorkshopGameStage.UPHOLSTER_PICK_PADDING
        recipe(false).interactions.getValue(padding).control shouldBe "stock"
        recipe(true).interactions.getValue(padding).control shouldBe "padding"
    }

    "the thread runs from the supported spool to the needle guide" {
        val h = OriginWorkshopTableDimensions.DEFAULT.height
        val table = originWorkshopTablePieces(OriginWorkshopTableRole.UPHOLSTERER, 0).associateBy { it.key }
        val arm = table.getValue("upholsterer-sewing-arm")
        val guide = table.getValue("upholsterer-sewing-needle-guide")
        val line = originWorkshopThreadPieces()
        checkPieces(line)
        (abs(h + line.first().center.y - line.first().size.y / 2 - arm.y - arm.height / 2) < 1e-5) shouldBe true
        (abs(h + line.last().center.y - line.last().size.y / 2 - guide.y - guide.height / 2) < 1e-5) shouldBe true
    }

    "the needle progressively embroiders both edges and tucking restores the same design" {
        originWorkshopStitchCount(0.099) shouldBe 0
        originWorkshopStitchCount(0.10) shouldBe 1
        originWorkshopStitchCount(1.0) shouldBe 5
        for (plan in plans) {
            fun surface(seams: Int, strikes: Int, pad: Boolean = false, tucked: Int = 0) = plan.style(
                originWorkshopEmbroider(originWorkshopUpholsteryPieces(2, seams, pad, tucked),
                    plan.fabric, seams, strikes, pad, tucked),
            )
            val before = surface(0, 0)
            val partial = surface(0, 3)
            val first = surface(1, 0)
            val both = surface(2, 0)
            (before.size < partial.size && partial.size < first.size && first.size < both.size) shouldBe true
            both.drop(1).all { it.material == Material.GOLD_BLOCK } shouldBe true
            (surface(1, 5).size + 1) shouldBe both.size
            for (p in listOf(before, partial, first, both, surface(2, 0, true, 0), surface(2, 0, true, 2))) {
                p.filter { it.material == Material.WHITE_WOOL }.all { it.size.y == 0.08f } shouldBe true
                checkPieces(p)
            }
            fun stitches(p: List<OriginWorkshopWorkpiecePiece>) = p.filter { it.material == Material.GOLD_BLOCK }
                .map { it.center.x to it.center.z }
            stitches(surface(2, 0, true, 0)) shouldBe emptyList()
            stitches(surface(2, 0, true, 2)) shouldBe stitches(both)
        }
    }

    "all sixteen completed projects fit the real equipment bays and stand on the tabletop" {
        for (role in OriginWorkshopTableRole.entries) for (plan in plans) {
            val pieces = originWorkshopProjectPieces(role, plan)
            (pieces.size <= 20) shouldBe true
            pieces.any { it.material == plan.fabric.wool } shouldBe true
            pieces.any { it.material == plan.wood.planks } shouldBe true
            pieces.any { it.material == Material.GOLD_BLOCK } shouldBe true
            (abs(pieces.minOf { it.center.y - it.size.y / 2.0 }) < 1e-5) shouldBe true
            checkPieces(pieces)
            val hidden = originWorkshopFinishedAssemblyFixturePieceKeys(role) + ORIGIN_WORKSHOP_MACHINE_HIDDEN_IDLE_PIECES +
                setOf("upholsterer-cushion-base", "upholsterer-cushion-cover", "upholsterer-cushion-padding",
                    "upholsterer-sewing-fabric", "${role.key}-prop-0")
            for (d in listOf(OriginWorkshopTableDimensions.DEFAULT, OriginWorkshopTableDimensions(4.0, 1.8, 0.9))) {
                val at = originWorkshopProjectAnchor(role, d.height)
                val table = originWorkshopTablePieces(role, 0, d).filter { it.key !in hidden }
                for (p in pieces) {
                    val x = at.x + p.center.x
                    val y = at.y + p.center.y
                    val z = at.z + p.center.z
                    (abs(x) + p.size.x / 2 <= d.width / 2 && abs(z) + p.size.z / 2 <= d.depth / 2) shouldBe true
                    table.filter {
                        abs(it.x - x) < (it.width + p.size.x) / 2 - 1e-5 &&
                            abs(it.y - y) < (it.height + p.size.y) / 2 - 1e-5 &&
                            abs(it.z - z) < (it.depth + p.size.z) / 2 - 1e-5
                    }.map { it.key } shouldBe emptyList()
                }
            }
        }
    }
})

private fun checkPieces(pieces: List<OriginWorkshopWorkpiecePiece>) {
    pieces.forEachIndexed { index, a ->
        for (b in pieces.take(index)) {
            val overlap = abs(a.center.x - b.center.x) < (a.size.x + b.size.x) / 2 - 1e-5 &&
                abs(a.center.y - b.center.y) < (a.size.y + b.size.y) / 2 - 1e-5 &&
                abs(a.center.z - b.center.z) < (a.size.z + b.size.z) / 2 - 1e-5
            check(!overlap) { "Overlapping workshop pieces: $a and $b" }
        }
    }
}
