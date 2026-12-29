package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.inventory.ItemStack
import kotlin.math.abs

class OriginSmithToolsTest : StringSpec({
    val stations = mapOf(
        Artisan.DORAN to (JobPoint(76.6215, 70.0, 79.2315) to JobPoint(75.5, 71.0, 80.5)),
        Artisan.EDGAR to (JobPoint(76.5, 70.0, 70.5) to JobPoint(76.5, 71.0, 71.5)),
    )
    val stack: () -> ItemStack = { error("Computing a pose must not request a Bukkit stack") }
    val pieces = setOf("handle", "ferrule", "head-metal", "face")

    "each smith draws one lit-by-world model about the fist and lands its actual north face on the iron" {
        for ((role, station) in stations) for (variant in 1..2) {
            val (feet, bench) = station
            val doran = role == Artisan.DORAN
            val requests = mutableListOf<String>()
            val sequence = smithSequence(feet, bench, variant, role) { requests.add(it); stack }
            val blocks = smithSequence(feet, bench, variant)
            val stow = if (variant == 1) 92 else 148
            val end = if (variant == 1) 100 else 160
            val size = if (doran) .8 else 1.344
            var previous = .0
            for (tick in 0..sequence.duration step 2) {
                val frame = sequence.frame(tick)
                val original = blocks.frame(tick)
                val tool = frame.parts.singleOrNull { it.key == "hammer" }
                val draw = (tool?.height ?: .0) / size
                check(abs(draw - previous) <= .344)
                check(if (tick < 32) draw >= previous else if (tick > stow) draw <= previous else draw == 1.0)
                previous = draw
                if (tick <= 20 || tick >= end) {
                    frame shouldBe original // Includes the entire whetstone pass.
                    continue
                }
                checkNotNull(tool)
                check(!tool.block && tool.ground && tool.worldLight && tool.brightness == null && tool.item === stack)
                check(frame.pose == original.pose)
                check(frame.parts - tool == original.parts.filterNot { it.key in pieces })
                // GROUND scales the model by 1/2 and turns it around Y. These are the pack's
                // north face centres in pixels, including the ground translation.
                val face = tool.localPoint(.0, (if (doran) 23 else 12) * tool.height / 32,
                    (if (doran) 5.5 else 4.5) * tool.width / 32)
                if (tick in 32..stow) {
                    val old = original.parts.single { it.key == "face" }
                    // JOML's float half-angle loses precision near a half-turn during wind-up.
                    val pressing = sequence.cues.any { tick == it.tick || tick == it.tick + 2 }
                    val tolerance = if (pressing) 1e-6 else 1e-4
                    check(face.near(old.localPoint(.0, -old.height / 2, .0), tolerance)) { "$role $variant $tick" }
                    sequence.cues.firstOrNull { it.tick == tick }?.let { check(face.near(it.at, 1e-6)) }
                } else {
                    val wrist = frame.pose.right!!
                    val delta = face - wrist
                    check(abs(delta.dot(delta) - draw * draw * (.525 * .525 + .155 * .155)) < 1e-6)
                }
            }
            requests shouldBe listOf(if (doran) "fantasy_npc:blacksmith_hammer" else "fantasy_npc:repaier_hammer")
        }
    }

    "a missing model retains every block and the raked clasp hammer never resolves a replacement" {
        for ((role, station) in stations) for (variant in 0..2) {
            val (feet, bench) = station
            var requests = 0
            val missing = smithSequence(feet, bench, variant, role) { requests++; null }
            val blocks = smithSequence(feet, bench, variant)
            for (tick in 0..blocks.duration step 2) check(missing.frame(tick) == blocks.frame(tick))
            requests shouldBe if (variant == 0) 0 else 1
        }
    }
})
