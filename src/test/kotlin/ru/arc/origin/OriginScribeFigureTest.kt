package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack

class OriginScribeFigureTest : StringSpec({
    val feet = JobPoint(.0, .0, .0)
    val idle = ScribePose(feet, .0, feet.offset(dy = 1.65, dz = 1.0))
    val budgets = mapOf(
        399 to 22, OriginMaster.IRIS.npcId to 26, Artisan.CHRIS.id to 22, Artisan.MATEO.id to 28,
        Artisan.DORAN.id to 21, Artisan.EDGAR.id to 21, Artisan.EMMA.id to 21,
        Artisan.JASPER.id to 21, Artisan.REMI.id to 27,
    )

    "all nine figures keep the same displays, faces and articulated limbs at rest and at work" {
        val skin: () -> ItemStack = { error("geometry must not resolve the skin") }
        val work = ScribePose(feet, 180.0, feet.offset(dy = .93, dz = -.7),
            feet.offset(.27, 1.14, -.62), feet.offset(-.28, .98, -.47), lean = .34, crouch = .15, stride = 1.1)
        for ((id, limit) in budgets) {
            val rest = scribeActorFrame(id, idle, skin)
            val moving = scribeActorFrame(id, work, skin)
            check(rest.size <= limit) { "NPC $id uses ${rest.size} body displays, budget $limit" }
            (rest + moving).all { it.worldLight } shouldBe true
            val parts = moving.associateBy { it.key }
            parts.size shouldBe moving.size
            moving.map { it.key to it.material } shouldBe rest.map { it.key to it.material }
            val head = parts.getValue("head")
            if (Artisan.byId(id)?.villager == true) {
                head.material shouldBe Material.TERRACOTTA
                check(parts.keys.containsAll(listOf("brow", "nose", "eye--1", "eye-1", "iris--1", "iris-1")))
            } else {
                head.material shouldBe Material.PLAYER_HEAD
                check(head.fixed && head.item === skin)
            }
            for ((side, grip) in listOf("right" to work.right, "left" to work.left)) {
                parts.getValue("$side-hand").at shouldBe grip
                for (joint in listOf("sleeve", "cuff", "forearm", "thigh", "shin", "boot")) {
                    check(parts.getValue("$side-$joint").block)
                }
            }
        }
    }

    "the merged clothing leaves the belt, shoulder straps and shirt details visible from the front" {
        for (id in budgets.keys) {
            val parts = scribeActorFrame(id, idle).associateBy { it.key }
            fun front(key: String) = parts.getValue(key).let { it.at.z + it.depth / 2 }
            check(front("belt") > front("coat"))
            when (id) {
                399 -> check(front("stole-inset") > front("stole") && front("stole") > front("belt"))
                OriginMaster.IRIS.npcId -> check(front("lock") > front("pocket") && front("pocket") > front("belt"))
                else -> {
                    check(front("buckle") > front("belt"))
                    if (id == Artisan.CHRIS.id || id == Artisan.MATEO.id) {
                        check(front("shirtfront") > front("vest"))
                        check(minOf(front("buttons"), front("tie")) > front("shirtfront"))
                    } else {
                        val apron = parts.getValue("apron")
                        val collar = parts.getValue("collar")
                        val top = apron.at.y + apron.height / 2
                        collar.material shouldBe parts.getValue("coat").material
                        check(collar.width < apron.width && collar.at.y < top && collar.at.y + collar.height / 2 > top)
                        check(minOf(front("collar"), front("pocket"), front("belt")) > front("apron"))
                    }
                }
            }
        }
    }
})
