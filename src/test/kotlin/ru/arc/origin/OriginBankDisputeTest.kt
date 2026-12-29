package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2

class OriginBankDisputeTest : StringSpec({
    val stage = BankStage(
        JobPoint(-63.41, 79.0, 14.4), JobPoint(-63.65, 78.0625, 13.23),
        JobPoint(-65.1, 78.0625, 12.25), JobPoint(-64.5, 78.0625, 11.5), JobPoint(-62.95, 78.0, 15.48),
    )
    val plays = mapOf(
        BankVisitor.MINER to 6, BankVisitor.FISH to 5, BankVisitor.BRIDE to 7, BankVisitor.COURIER to 6,
        BankVisitor.FARMER to 5, BankVisitor.GUARD to 7, BankVisitor.PIRATE to 7, BankVisitor.BAKER to 6,
    )
    fun frame(play: BankVisitor, line: Int, tick: Int, id: Int = play.actorId): ArtisanFrame {
        val feet = when (id) {
            play.actorId -> stage.window
            play.next.actorId -> stage.aside
            else -> stage.teller
        }
        val target = if (id == play.actorId) stage.teller else stage.window
        val yaw = Math.toDegrees(atan2(feet.x - target.x, target.z - feet.z))
        return bankFrame(id, ScribePose(feet, yaw, target.offset(dy = 1.624)),
            BankCue(play.cycle, "beat-$line", tick, stage), null)
    }

    // FIXED item pixels run right and down. Test the visible edge, not the display centre.
    fun JobPart.pixel(x: Double, y: Double): JobPoint {
        val v = rotation().transform(Vector3f(((x - 8) * width / 16).toFloat(), ((8 - y) * height / 16).toFloat(), 0f))
        return at.offset(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
    }

    "the pick and the crust touch wood for both sampling parities before the wrist kicks back" {
        fun pick(t: Int) = frame(BankVisitor.MINER, 3, t).parts.single().pixel(14.0, 12.0)
        fun bread(t: Int) = frame(BankVisitor.BAKER, 3, t).parts.single().pixel(15.0, 8.0)
        for (t in 12..13) {
            for (hit in listOf(pick(t), bread(t))) {
                check(abs(hit.y - stage.counter.y) < .000001 && hit.near(stage.counter, .43))
            }
        }
        check(pick(7).y > pick(12).y + .8 && pick(17).y > pick(12).y + .14)
        check(bread(7).y > bread(12).y + .4 && bread(19).y > bread(12).y + .7)
        check(frame(BankVisitor.MINER, 3, 16, Artisan.NINA.id).pose.lean < -.18)
    }

    "the tail slaps the other palm and the parcel slides back while still held" {
        fun tail(t: Int): Double {
            val fish = frame(BankVisitor.FISH, 3, t)
            val delta = fish.parts.single().pixel(14.0, 4.0) - requireNotNull(fish.pose.right)
            return delta.dot(delta)
        }
        check(tail(8) > .35 * .35 && tail(17) > .13 * .13)
        for (t in 14..15) check(tail(t) in 0.0064..0.0100)
        fun box(line: Int, t: Int): JobPart {
            val courier = frame(BankVisitor.COURIER, line, t)
            val box = courier.parts.single { it.key == "bank-parcel" }
            for (grip in listOf(courier.pose.left, courier.pose.right)) {
                val arm = requireNotNull(grip) - box.at
                check(abs(arm.dot(arm) - .256 * .256) < .000001)
            }
            return box
        }
        val delivered = box(1, 10)
        check(box(1, 5).at.y > delivered.at.y + .26)
        for (t in 0..30) check(abs(box(2, t).at.y - BANK_BOX_HALF - stage.counter.y) < .000001)
        check(box(2, 20).at.z < delivered.at.z - .16)
        check(box(3, 8).at.z < box(2, 20).at.z - .1)
        val pointing = frame(BankVisitor.COURIER, 3, 15)
        val carried = pointing.parts.single { it.key == "bank-parcel" }
        check(carried.at.near(requireNotNull(pointing.pose.left), .257))
        check(!carried.at.near(requireNotNull(pointing.pose.right), .4))
    }

    "the next visitor keeps the same prop on either route and an interrupted cue leaves nothing behind" {
        val cargo = mapOf(
            BankVisitor.MINER to Material.IRON_PICKAXE, BankVisitor.FISH to Material.SALMON,
            BankVisitor.BRIDE to Material.ROSE_BUSH, BankVisitor.COURIER to Material.STRIPPED_OAK_WOOD,
            BankVisitor.FARMER to Material.POTATO, BankVisitor.GUARD to Material.IRON_SWORD,
            BankVisitor.PIRATE to Material.MAP, BankVisitor.BAKER to Material.BREAD,
        )
        for (play in plays.keys + BankVisitor.TICKET) {
            val visitors = if (play == BankVisitor.TICKET) listOf(play.next) else listOf(play, play.next)
            for (person in visitors) {
                val steps = if (person == play) listOf("approach", "exit", "home")
                    else listOf("attend", "next-exit", "next-home")
                for ((i, step) in steps.withIndex()) {
                    val feet = stage.queue.offset(1.7 * i, .0, -.54 * i)
                    val walk = ScribePose(feet, 171.0 - 97 * i, stage.teller, stride = i * 1.48, strideWeight = 1.0)
                    val body = bankFrame(person.actorId, walk, BankCue(play.cycle, step, 7, stage), null)
                    body.parts.firstOrNull()?.material shouldBe cargo[person]
                    check(body.parts.all { it.worldLight && it.at.near(requireNotNull(body.pose.left), .4) })
                    bankFrame(person.actorId, walk, null, null).parts shouldBe emptyList()
                }
            }
        }
    }

    "each new line has a gesture and no cut jumps across the held poses" {
        for ((play, count) in plays) {
            val actors = listOf(play.actorId, play.next.actorId, Artisan.NINA.id)
            for (line in 1..count) {
                var moves = false
                for (id in actors) {
                    val start = frame(play, line, 0, id)
                    val end = frame(play, line, 38, id)
                    if (line > 1) {
                        val before = frame(play, line - 1, 46, id)
                        check(requireNotNull(before.pose.left).near(requireNotNull(start.pose.left), .001))
                        check(requireNotNull(before.pose.right).near(requireNotNull(start.pose.right), .001))
                        check(before.parts.map { it.key } == start.parts.map { it.key })
                        for ((a, b) in before.parts.zip(start.parts)) check(a.at.near(b.at, .001))
                    }
                    val during = frame(play, line, 15, id).pose
                    if (during != start.pose || end.pose != start.pose) moves = true
                }
                check(moves) { "No action in ${play.cycle} line $line" }
            }
        }
    }

    "on the guard's turn the sword clears the counter, then the whole room puts its hands up" {
        val guard = BankVisitor.GUARD
        for (line in 3..7) for (t in 0..38) {
            val sword = frame(guard, line, t).parts.single()
            val tip = sword.pixel(16.0, .0)
            check(tip.y > stage.window.y && (tip.z < 14 || tip.y >= stage.counter.y))
        }
        for (id in listOf(Artisan.NINA.id, guard.next.actorId)) {
            val surrender = frame(guard, 5, 18, id).pose
            check(requireNotNull(surrender.left).y > surrender.feet.y + 1.66)
            check(requireNotNull(surrender.right).y > surrender.feet.y + 1.66)
        }
    }
})
