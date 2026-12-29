package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f

class OriginBankCostumeTest : StringSpec({
    val skin: () -> ItemStack = { error("building a frame must not resolve a profile") }
    val feet = JobPoint(-63.5, 78.0625, 13.5)
    val idle = ScribePose(feet, .0, feet.offset(dy = 1.65, dz = 2.0))
    val moving = idle.copy(yaw = 38.0, lean = .21, stride = 1.2, strideWeight = 1.0,
        look = feet.offset(.14, .96, .88), right = feet.offset(-.50, 1.19, .28), left = feet.offset(.10, 1.01, .40))
    val headwear = mapOf(
        BankVisitor.MINER to "lamp", BankVisitor.FISH to "pompom", BankVisitor.BRIDE to "diadem",
        BankVisitor.COURIER to "visor", BankVisitor.FARMER to "poppy", BankVisitor.GUARD to "plume",
        BankVisitor.PIRATE to "patch", BankVisitor.BAKER to "toque",
    )
    fun frame(id: Int, visitor: String?, pose: ScribePose = idle) =
        scribeActorFrame(id, pose, skin, bankVisitor = visitor)

    "native heads and clothing survive the original stories and unrelated or mismatched visitor keys" {
        for (role in listOf(BankVisitor.PASSBOOK, BankVisitor.TICKET)) {
            val original = frame(role.actorId, null)
            frame(role.actorId, role.cycle) shouldBe original
            frame(role.actorId, "unknown") shouldBe original
            val head = original.single { it.key == "head" }
            check(head.material == Material.PLAYER_HEAD && head.item === skin && head.fixed)
        }
        for (role in headwear.keys) {
            val other = if (role.actorId == Artisan.ZINAIDA.id) Artisan.TAISIYA.id else Artisan.ZINAIDA.id
            for (id in listOf(other, Artisan.NINA.id, Artisan.REMI.id, 399)) {
                frame(id, role.cycle) shouldBe frame(id, null)
            }
        }
    }

    "each new visitor has a stable local face and fits the body budget while walking and reaching" {
        headwear.keys shouldBe BankVisitor.entries.toSet() - setOf(BankVisitor.PASSBOOK, BankVisitor.TICKET)
        for ((role, mark) in headwear) {
            val rest = frame(role.actorId, role.cycle)
            val walk = frame(role.actorId, role.cycle, moving)
            check(rest.size <= 28 && rest.distinctBy { it.key }.size == rest.size) { role.cycle }
            rest.map { it.key to it.material } shouldBe walk.map { it.key to it.material }
            check((rest + walk).all { it.block && it.worldLight && it.item == null })
            val parts = walk.associateBy { it.key }
            val original = rest.associateBy { it.key }
            val head = parts.getValue("head")
            val anchor = scribeHead(moving)
            head.at shouldBe anchor.at
            head.yaw shouldBe anchor.yaw
            head.pitch shouldBe anchor.pitch
            for (key in listOf("costume-eye--1", "costume-iris--1", "costume-$mark")) {
                val part = parts.getValue(key)
                val offset = original.getValue(key).at - original.getValue("head").at
                val local = original.getValue("head").rotation().conjugate()
                    .transform(Vector3f(offset.x.toFloat(), offset.y.toFloat(), offset.z.toFloat()))
                val expected = head.localPoint(local.x.toDouble(), local.y.toDouble(), local.z.toDouble())
                check(part.at.near(expected, .00001) && part.rotation() == head.rotation()) { "${role.cycle} $key" }
            }
            for ((side, grip) in listOf("right" to moving.right, "left" to moving.left)) {
                check(parts.getValue("$side-hand").at.near(requireNotNull(grip), .00001))
                check(parts.getValue("$side-boot").at != original.getValue("$side-boot").at)
            }
        }
    }
})
