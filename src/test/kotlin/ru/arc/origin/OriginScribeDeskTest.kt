package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlin.math.cos
import kotlin.math.sin

class OriginScribeDeskTest : StringSpec({
    val desk = OriginScribeDesk(JobPoint(46.85, 71.0, -38.18))

    "the nib follows the growing end of each stroke on either page" {
        for (page in 0..1) {
            for ((row, tick) in listOf(4, 8, 11).withIndex()) {
                val parts = desk.parts(CharmOrder.DIVER, CharmStage.WRITING, 0, page, tick / 16.0)
                val nib = parts.single { it.key == "scribe-nib" }
                val tip = nib.at.offset(-sin(nib.pitch) * nib.height / 2, -cos(nib.pitch) * nib.height / 2)
                val line = parts.single { it.key == "scribe-word$row-$page" }
                val end = line.width / 2 * if (row == 1) -1 else 1
                val point = line.at.offset(end * cos(line.yaw),
                    end * sin(line.yaw) * sin(line.basePitch), -end * sin(line.yaw) * cos(line.basePitch))
                tip.near(point, .010) shouldBe true
                parts.none { it.target != null || it.glow != null } shouldBe true
            }
        }
    }

    "the same illustrated boards fold shut and the quill comes home in either page order" {
        for (order in CharmOrder.entries) {
            val open = desk.parts(order, CharmStage.BINDING, 3, -1, .0)
            for (last in 0..1) {
                val written = 3 xor (1 shl last)
                desk.parts(order, CharmStage.WRITING, written, last, 1.0) shouldBe open
            }
            val shut = desk.parts(order, CharmStage.BINDING, 3, -1, 1.0)
            val result = desk.parts(order, CharmStage.HANDOVER, 3, -1, .0)
            result.map { it.copy(glow = null, target = null, focusTarget = null) } shouldBe shut
            val keys = open.map { it.key }
            keys.distinct() shouldBe keys
            for (step in 0..5) {
                val turning = desk.parts(order, CharmStage.BINDING, 3, -1, step / 5.0)
                turning.map { it.key } shouldBe keys
                turning.none { it.target != null || it.glow != null } shouldBe true
            }
            result.filter { it.target == CHARM_ITEM }.map { it.key }.toSet() shouldBe
                setOf("scribe-cover0", "scribe-cover1", "scribe-spine")
            result.all { it.block } shouldBe true
        }
    }
})
