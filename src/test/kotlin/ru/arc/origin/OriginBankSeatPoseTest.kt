package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginBankSeatPoseTest : StringSpec({
    val seat = JobPoint(-62.5, 78.5, 7.75)
    val stage = BankStage(seat, seat, seat, seat, seat)
    fun ahead(yaw: Double) = JobPoint(sin(-Math.toRadians(yaw)), .0, cos(Math.toRadians(yaw)))
    fun idle(visitor: BankVisitor, yaw: Double = .0, floor: Double = 78.0625, held: Material? = null,
             distance: Double = .75): ArtisanFrame {
        val feet = (seat - ahead(yaw) * -distance).copy(y = floor)
        val pose = ScribePose(feet, yaw, (feet - ahead(yaw) * -2.0).offset(dy = 1.34), strideWeight = .0)
        return bankFrame(visitor.actorId, pose, BankCue(visitor.cycle, "waiting", 0, stage), held)
    }
    fun BankVisitor.figure(frame: ArtisanFrame) =
        scribeActorFrame(actorId, frame.pose, bankVisitor = cycle).associateBy { it.key }
    fun close(a: Double, b: Double) = check(abs(a - b) < 1e-6) { "$a != $b" }

    "all ten visitors sit on the tread with both heels clear of the stair, on stone or carpet" {
        for (visitor in BankVisitor.entries) for (yaw in listOf(.0, 90.0, -90.0, 180.0)) {
            for (floor in listOf(78.0, 78.0625)) {
                val stand = idle(visitor, yaw, floor)
                val frame = bankSeatFrame(visitor, seat, yaw, stand, 1.0)
                val body = visitor.figure(frame)
                body.keys shouldBe visitor.figure(stand).keys
                frame.pose.look shouldBe stand.pose.look
                for (side in listOf("left", "right")) {
                    val thigh = body.getValue("$side-thigh")
                    val shin = body.getValue("$side-shin")
                    val boot = body.getValue("$side-boot")
                    close(thigh.at.y - thigh.depth * .5, seat.y)
                    close(thigh.pitch, -Math.PI / 2)
                    close(shin.pitch, .0)
                    close(boot.at.y - boot.height / 2, floor)
                    check((boot.at - seat).dot(ahead(yaw)) - boot.depth / 2 > .25)
                    val knee = thigh.localPoint(.0, -thigh.height / 2 + .0095, .0)
                    check(knee.near(shin.localPoint(.0, shin.height / 2 - .0095, .0), 1e-5))
                }
            }
        }
    }

    "shoulders lead the rise, then one boot at a time steps off and the original frame takes over" {
        for (visitor in BankVisitor.entries) {
            val stand = idle(visitor)
            fun rise(t: Double) = bankSeatFrame(visitor, seat, .0, stand, 1 - t)
            check(rise(1.0) === stand)
            val seated = visitor.figure(rise(.0))
            val lean = visitor.figure(rise(.35))
            check(lean.getValue("head").at.z > seated.getValue("head").at.z + .32)
            for (foot in listOf("left-boot", "right-boot")) {
                check(lean.getValue(foot).at.near(seated.getValue(foot).at, 1e-6))
            }
            val first = visitor.figure(rise(.55))
            val last = visitor.figure(rise(.85))
            check(first.getValue("right-boot").at.y > first.getValue("left-boot").at.y + .05)
            check(last.getValue("left-boot").at.y > last.getValue("right-boot").at.y + .05)
            val end = visitor.figure(stand)
            visitor.figure(rise(.99999)).forEach { (key, part) -> check(part.at.near(end.getValue(key).at, .00001)) }
        }
    }

    "the moving hems stay above the step even when the return route stops short" {
        for (visitor in listOf(BankVisitor.PASSBOOK, BankVisitor.TICKET, BankVisitor.BRIDE, BankVisitor.FARMER, BankVisitor.BAKER)) {
            val stand = idle(visitor, floor = 78.0, distance = .56)
            for (tick in 0..28) {
                val frame = bankSeatFrame(visitor, seat, .0, stand, tick / 28.0)
                for ((key, part) in visitor.figure(frame)) {
                    if (key !in setOf("skirt", "costume-skirt", "costume-flounce", "costume-apron", "rose--1")) continue
                    for (up in listOf(-.5, .5)) for (depth in listOf(-.5, .5)) {
                        val edge = part.localPoint(.0, up * part.height, depth * part.depth)
                        check(edge.z >= seat.z + .25 || edge.y >= seat.y - 1e-5) { "$visitor $key $tick $edge" }
                    }
                }
            }
        }
    }

    "the pick pivots in the palm and every layer of held cargo stays with its hand" {
        for (visitor in BankVisitor.entries) {
            val held = when (visitor) {
                BankVisitor.PASSBOOK -> Material.BOOK
                BankVisitor.TICKET -> Material.PAPER
                else -> null
            }
            val stand = idle(visitor, 90.0, held = held)
            fun grip(f: ArtisanFrame) = requireNotNull(if (held == null) f.pose.left else f.pose.right)
            check(stand.parts.isNotEmpty())
            for (tick in 0..14) {
                val frame = bankSeatFrame(visitor, seat, 90.0, stand, tick / 14.0)
                frame.parts.map { it.key } shouldBe stand.parts.map { it.key }
                for ((part, from) in frame.parts.zip(stand.parts)) {
                    if (visitor == BankVisitor.MINER) {
                        val handle = part.width * -3.5 / 16
                        check(part.localPoint(handle, handle, .0).near(grip(frame), .00001))
                    }
                    val delta = grip(stand) - from.at
                    val local = from.rotation().invert().transform(Vector3f(delta.x.toFloat(), delta.y.toFloat(), delta.z.toFloat()))
                    check(part.localPoint(local.x.toDouble(), local.y.toDouble(), local.z.toDouble()).near(grip(frame), .00001))
                    if (part.key == "bank-parcel") {
                        val offset = part.at - requireNotNull(frame.pose.right)
                        close(offset.dot(offset), .256 * .256)
                    }
                }
            }
        }
    }
})
