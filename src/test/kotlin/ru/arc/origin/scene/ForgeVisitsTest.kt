package ru.arc.origin.scene

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.origin.Artisan
import ru.arc.origin.JobPoint
import ru.arc.origin.OriginScribeFollow
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.util.UUID

class ForgeVisitsTest : StringSpec({
    // Plan validation resolves Paper material tags even when the test only inspects the route.
    fun forgePlan() = MockBukkitTestRuntime.open().use {
        OriginScenePlan.load(Files.createTempDirectory("forge-visits")).scene("forge")
    }

    "waiting for a delayed screen and two customers blocks only the speakers until the last close" {
        val first = UUID(1, 2)
        val second = UUID(3, 4)
        val visits = ForgeVisits()
        visits.begin(first, 358, 0)
        visits.begin(second, 358, 200)
        visits.active(2_999) { _, _ -> false } shouldBe setOf(358)
        visits.active(3_200) { user, actor -> user == first && actor == 358 } shouldBe setOf(358)
        visits.begin(second, 349, 3_300)
        visits.active(6_500) { _, _ -> true } shouldBe setOf(349, 358)
        visits.active(6_600) { _, _ -> false } shouldBe emptySet()
        visits.active(6_700) { _, _ -> true } shouldBe emptySet()
    }

    "a second conversation stops the return walk and delays it again including Savva at the supply" {
        val forge = forgePlan()
        val viewer = UUID(1, 2)
        for ((actor, name) in listOf(351 to "ore-inspection", 355 to "blade-practice", 358 to "hammer-rhythm")) {
            val cycle = forge.cycles.single { it.id == name }
            val visits = ForgeVisits()
            var starts = 0
            fun tick(now: Long, open: Boolean, moving: Boolean = false) {
                val talking = visits.active(now) { _, _ -> open }
                visits.resume(talking, { moving }) { id, job ->
                    id shouldBe actor
                    job shouldBe cycle
                    starts++
                    true
                }
            }
            visits.begin(viewer, actor, 0) shouldBe false
            visits.interrupted(cycle)
            tick(4_000, true)
            starts shouldBe 0
            tick(5_000, false)
            tick(6_000, false, moving = true)
            starts shouldBe 1
            visits.begin(viewer, actor, 6_200) shouldBe true
            tick(10_000, true)
            starts shouldBe 1
            tick(11_000, false)
            tick(12_000, false)
            tick(13_000, false)
            starts shouldBe 2
            visits.begin(viewer, actor, 14_000) shouldBe false
        }
    }

    "the paper hammer stays stowed and a conversation cancels a blow before contact" {
        MockBukkitTestRuntime.open().use { runtime ->
            val actor = runtime.addPlayer("Doran")
            val motion = OriginScribeFollow(Artisan.DORAN.id)
            fun pose() = checkNotNull(motion.sample(actor, true, false, emptySet()))
            actor.inventory.setItemInMainHand(ItemStack(Material.PAPER))
            motion.held(pose()).isEmpty() shouldBe true
            val other = OriginScribeFollow(Artisan.REMI.id)
            other.held(checkNotNull(other.sample(actor, true, false, emptySet()))).single().material shouldBe Material.PAPER
            actor.inventory.setItemInMainHand(ItemStack(Material.MACE))
            val idle = pose()
            motion.swing(6, JobPoint(actor.x, actor.y + 1.0, actor.z + 1.0))
            (pose() == idle) shouldBe false
            motion.pause()
            pose() shouldBe idle
            motion.sample(actor, false, false, emptySet()) shouldBe null
        }
    }

    "each anvil blow has time to lift and recover and both solo workers take short breaks" {
        val forge = forgePlan()
        val tools = mutableMapOf<Int, String>()
        for (cycle in forge.cycles) {
            tools.clear()
            if (cycle.id in listOf("blade-practice", "hammer-rhythm")) cycle.cooldownMillis shouldBe 4_000L..7_000L
            for (step in cycle.steps) {
                if (step is OriginSceneStep.Equip) tools[step.actorId] = step.material
                if (step is OriginSceneStep.Swing && step.actorId in setOf(349, 358) &&
                    tools[step.actorId] == "MACE" && (step.feedbackSurface == "master-work-surface" ||
                        step.feedbackAnchor == "hammer-anvil")) {
                    step.contactTicks shouldBe 12L
                    (step.periodTicks - step.contactTicks >= 6L) shouldBe true
                }
            }
        }
    }
})
