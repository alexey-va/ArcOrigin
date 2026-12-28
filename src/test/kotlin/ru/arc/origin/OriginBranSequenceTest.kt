package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.origin.scene.OriginArtisanStep
import ru.arc.origin.scene.OriginBranPractice
import ru.arc.origin.scene.OriginScenePlan
import ru.arc.origin.scene.OriginSceneStep
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.hypot

class OriginBranSequenceTest {
    private fun JobPart.pixel(x: Double, y: Double): JobPoint {
        val p = rotation().transform(Vector3f(((x - 8) * width / 16).toFloat(), ((8 - y) * height / 16).toFloat(), 0f))
        return at.offset(p.x.toDouble(), p.y.toDouble(), p.z.toDouble())
    }

    @Test
    fun `whole practice keeps the iron grip in hand and the last opaque pixel on the armour stand`() {
        MockBukkitTestRuntime.open().use {
            val forge = OriginScenePlan.load(Files.createTempDirectory("bran-poses")).scene("forge")
            val cycle = forge.cycles.single { it.id == "blade-practice" }
            val performance = cycle.steps.filterIsInstance<OriginArtisanStep>().single()
            assertEquals(Artisan.BRAN, performance.role)
            val stand = forge.anchors.getValue("dummy-stage").let { JobPoint(it.x, it.y, it.z) }
            val dummy = forge.anchors.getValue(performance.bench).let { JobPoint(it.x, it.y, it.z) }
            val actions = cycle.steps.subList(cycle.steps.indexOf(performance) + 1, cycle.stepIds.indexOf(performance.through) + 1)
            val drill = OriginBranPractice(dummy, actions)
            assertEquals(24, drill.hits.size)
            assertEquals(6, drill.hits.values.map { it.at }.distinct().size)
            assertTrue(drill.hits.keys.zipWithNext().count { (a, b) -> b - a >= 24 } >= 5)
            val points = drill.hits.mapValues { it.value.at }
            // Citizens may stop up to 0.35 blocks short, including on an oblique approach.
            for (feet in listOf(stand, stand.offset(-.35), stand.offset(-.23, .0, .26),
                stand.offset(-.22, .0, -.26), stand.offset(-.01, .0, .349))) {
                val sequence = OriginBranSequence(feet, dummy, points, drill.duration)
                assertEquals(sequence.frame(0), sequence.frame(drill.duration))
                val idle = sequence.frame(0)
                val carried = scribeEquipment(idle.pose, ItemStack(Material.IRON_SWORD), actorId = Artisan.BRAN.id).single()
                assertEquals(carried.width, idle.parts.single().width)
                assertTrue(carried.pixel(15.5, .5).near(idle.parts.single().pixel(15.5, .5), 1e-5))
                val sample = scribeEquipment(idle.pose, ItemStack(Material.IRON_SWORD), actorId = Artisan.EDGAR.id).single()
                assertEquals(.59, sample.width)
                for (tick in 0..drill.duration step OriginArtisan.FRAME) {
                    val (pose, parts) = sequence.frame(tick)
                    val sword = parts.single()
                    assertEquals(Material.IRON_SWORD, sword.material)
                    assertTrue(sword.fixed && !sword.block)
                    val grip = checkNotNull(pose.right)
                    assertTrue(sword.pixel(4.5, 11.5).near(grip, .00001), "grip at $tick")
                    assertTrue(pose.feet.near(feet, .30), "feet at $tick")
                    // Granite wall posts at (71,73) and (72,72) border the outside of the return cut.
                    val tip = sword.pixel(15.5, .5)
                    assertTrue(!tip.near(grip, .85), "full length at $tick")
                    assertTrue(tip.x < 72.20 && (tip.x < 71.20 || tip.z < 73.20), "wall at $feet tick $tick")
                    val figure = scribeActorFrame(Artisan.BRAN.id, pose)
                    val head = figure.single { it.key == "head" }
                    // Both ends of the guard and the pommel clear the half-block skull on the way back.
                    for (pixel in listOf(sword.pixel(2.5, 6.5), sword.pixel(8.5, 12.5), sword.pixel(.5, 14.5))) {
                        val delta = pixel - head.at
                        val p = head.rotation().transformInverse(Vector3f(delta.x.toFloat(), delta.y.toFloat(), delta.z.toFloat()))
                        assertTrue(maxOf(abs(p.x), abs(p.y), abs(p.z)) > .25f, "hilt at $feet tick $tick")
                    }
                    val impact = points[tick] ?: continue
                    assertTrue(tip.near(impact, .00001), "blade at $tick")
                    val loaded = sequence.frame(tick - 4)
                    val windup = loaded.parts.single().pixel(15.5, .5)
                    val driving = sequence.frame(tick - 2).parts.single().pixel(15.5, .5)
                    val finish = sequence.frame(tick + 4).parts.single().pixel(15.5, .5)
                    assertTrue(loaded.pose.right!!.y > feet.y + 1.59, "grip above shoulder at $tick")
                    assertTrue(windup.y > feet.y + 2.25, "edge above crown at $tick")
                    assertTrue(loaded.pose.lean < -.08 && pose.lean > .15, "weight transfer at $tick")
                    assertTrue(abs(loaded.pose.yaw - pose.yaw) > 12, "turn into the cut at $tick")
                    assertTrue(driving.y > impact.y + .5 && finish.y < impact.y - .19, "through-cut at $tick")
                    val depth = hypot(impact.x - dummy.x, impact.z - dummy.z)
                    assertTrue(depth in 0.12..0.20)
                    assertTrue(figure.single { it.key == "right-hand" }.at.near(sword.pixel(4.5, 11.5), .00001))
                    assertTrue((figure.size + parts.size) <= 22)
                }
            }
        }
    }

    @Test
    fun `combat or an off-frame contact cannot enter the jointed fallback span`() {
        val target = JobPoint(1.15, 1.1, .0)
        val strike = OriginSceneStep.Swing(355, 4, 14, feedbackAnchor = "dummy", contactTicks = 4,
            particle = "CRIT", sound = "ENTITY_ARMOR_STAND_HIT",
            contactOffset = ru.arc.origin.scene.OriginSceneVector(-.16, .11, -.03))
        fun drill(swing: OriginSceneStep.Swing) = OriginBranPractice(target,
            listOf(OriginSceneStep.Wait(16), swing, OriginSceneStep.Wait(20)))
        assertEquals(4, drill(strike).hits.size)
        assertThrows(IllegalArgumentException::class.java) { drill(strike.copy(damageTargetNpcId = 364, damageAmount = 1.0)) }
        assertThrows(IllegalArgumentException::class.java) { drill(strike.copy(periodTicks = 13)) }
        assertThrows(IllegalArgumentException::class.java) { drill(strike.copy(feedbackAnchor = "hammer-anvil")) }
        assertThrows(IllegalArgumentException::class.java) { drill(strike.copy(actorId = 358)) }
    }
}
