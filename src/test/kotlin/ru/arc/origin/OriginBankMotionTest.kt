package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.origin.scene.OriginPensionScene
import ru.arc.origin.scene.OriginScenePlan
import ru.arc.origin.scene.OriginSceneStep
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import kotlin.math.abs

class OriginBankMotionTest : StringSpec({
    lateinit var stage: BankStage
    beforeSpec {
        val dir = Files.createTempDirectory("bank-rig-")
        try {
            MockBukkitTestRuntime.open().use {
                val scene = OriginScenePlan.load(dir, mergeDefaults = true).scene(OriginPensionScene.ID)
                stage = BankStage(scene)
                fun step(play: String, key: String) = scene.cycles.single { it.id == play }.let {
                    it.steps[it.stepIds.indexOf(key)]
                }
                val knock = step("passbook", "bang") as OriginSceneStep.Swing
                Triple(knock.repetitions, knock.periodTicks, knock.contactTicks) shouldBe Triple(2, 9L, 3L)
                (step("passbook", "wave") as OriginSceneStep.Swing).contactTicks shouldBe 3L
                (step("ticket", "tap") as OriginSceneStep.Swing).contactTicks shouldBe 3L
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    fun pose(at: JobPoint, yaw: Double) = ScribePose(at, yaw, at.offset(dy = 1.65, dz = 1.0))
    fun frame(who: Artisan, at: JobPoint, yaw: Double, play: String, step: String, tick: Int, item: Material?) =
        bankFrame(who.id, pose(at, yaw), BankCue(play, step, tick, stage), item)
    fun ArtisanFrame.part(key: String) = parts.single { it.key == key }
    fun close(a: Double, b: Double) = check(abs(a - b) < 1e-6) { "$a != $b" }

    "three distinct costumes retain native heads, elbow joints and stable display keys during a stride" {
        val skin: () -> ItemStack = { error("geometry must not load a player profile") }
        val cast = mapOf(Artisan.NINA to "braid-1", Artisan.ZINAIDA to "rose", Artisan.TAISIYA to "shawl")
        cast.forEach { (actor, detail) ->
            val start = pose(stage.queue, 13.0)
            val idle = bankFrame(actor.id, start, null, null)
            idle.parts shouldBe emptyList()
            val rest = scribeActorFrame(actor.id, idle.pose, skin)
            val walk = scribeActorFrame(actor.id, bankFrame(actor.id,
                start.copy(stride = 1.2, strideWeight = 1.0), null, null).pose, skin)
            rest.map { it.key to it.material } shouldBe walk.map { it.key to it.material }
            check(rest.size <= 24 && rest.all { it.worldLight })
            check(rest.any { it.key == detail })
            check(rest.single { it.key == "head" }.let { it.item === skin && it.material == Material.PLAYER_HEAD })
            for (side in listOf("left", "right")) {
                fun joint(key: String) = rest.single { it.key == "$side-$key" }
                check(joint("sleeve").rotation() != joint("forearm").rotation())
                check(joint("hand").at.near(requireNotNull(if (side == "right") idle.pose.right else idle.pose.left), .001))
                check(joint("boot").at != walk.single { it.key == "$side-boot" }.at)
            }
        }
    }

    "both strikes meet the wood on either sampling parity and lift the same book between contacts" {
        fun knock(t: Int) = frame(Artisan.ZINAIDA, stage.window, -13.0, "passbook", "bang", t, Material.BOOK)
        for (t in listOf(2, 3, 10, 11)) {
            val cover = knock(t).part("bank-cover")
            close(cover.at.y - cover.height / 2, stage.counter.y)
            check(cover.at.near(stage.counter, .33))
        }
        check(knock(8).part("bank-cover").at.y > stage.counter.y + .5)
        check(knock(2).pose.lean > knock(8).pose.lean)
    }

    "the book changes hands without moving by a pixel or losing its seal" {
        fun zina(step: String, t: Int, item: Material?) =
            frame(Artisan.ZINAIDA, stage.aside, -135.0, "passbook", step, t, item)
        fun taya(step: String, t: Int, item: Material?) =
            frame(Artisan.TAISIYA, stage.queue, -27.0, "passbook", step, t, item)
        val giving = zina("wave", 2, Material.BOOK)
        val taking = taya("lower", 0, Material.BOOK)
        giving.parts shouldBe taking.parts
        giving.part("bank-pages").at shouldBe stage.exchange
        check(requireNotNull(giving.pose.right).near(stage.exchange, .16))
        check(requireNotNull(taking.pose.left).near(stage.exchange, .16))
        taya("wave", 2, null).parts shouldBe emptyList()
        zina("lower", 0, null).parts shouldBe emptyList()
        check(!taya("lower", 22, Material.BOOK).part("bank-pages").at.near(stage.exchange, .15))
    }

    "the ledger leaf swings about a fixed spine with the cashier's hand on the turning edge" {
        val pages = (0..14).map { tick ->
            val read = frame(Artisan.NINA, stage.teller, 157.0, "passbook", "read", tick, Material.WRITABLE_BOOK)
            val page = read.part("ledger-leaf")
            check(page.at.near(requireNotNull(read.pose.right), .185))
            val v = page.rotation().transform(Vector3f(-.109f, .0f, .0f))
            page.at.offset(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
        }
        check(pages.all { it.near(pages.first(), .00001) })
    }

    "the shopping list slides on the counter, returns, then leaves with Taya" {
        fun paper(step: String, t: Int) =
            frame(Artisan.TAISIYA, stage.window, -14.0, "ticket", step, t, Material.PAPER).part("list-sheet")
        val drop = paper("tap", 2)
        val delivered = paper("read", 12)
        check(delivered.at.z - drop.at.z > .30)
        for (tick in 0..44) {
            val list = paper("read", tick)
            close(list.at.y - list.height * .5, stage.counter.y)
        }
        check(paper("wait-news", 55).at.near(drop.at, .001))
        check(paper("wait-laugh", 0).at.y > drop.at.y + .1)
        val cashier = frame(Artisan.NINA, stage.teller, 157.0, "ticket", "wait-list", 3, null)
        check(requireNotNull(cashier.pose.left).near(delivered.at, .23))
        cashier.parts shouldBe emptyList()
    }
})
