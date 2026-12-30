package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import kotlin.math.floor

/** A model is its own stable stack supplier. The packet renderer compares suppliers between poses. */
internal class OriginBankModel(val path: String, val keys: Set<String> = emptySet()) : () -> ItemStack {
    private val stack by lazy(LazyThreadSafetyMode.NONE) { originModel("arc:blokbank/$path") }
    override fun invoke() = stack

    fun at(part: JobPart, size: Double = 1.0, height: Double = size) = part.copy(
        material = Material.PAPER, width = size, height = height, depth = .0, itemDepth = size,
        item = this, fixed = true,
    )
}

/** Keep the original tracking, skin, grip and IK pivots. Only pieces sharing a transform can live in one mesh. */
internal object OriginBankModels {
    private class Rig(
        name: String,
        clothes: Set<String>,
        face: Set<String>? = null,
        cuffAt: String? = null,
        wall: Boolean = false,
    ) {
        private val coat = OriginBankModel("$name/coat", clothes + setOf("coat", "belt"))
        private val head = face?.let { OriginBankModel("$name/head", it + "head") }
        private val boots = if (wall) OriginBankModel("wall/boots", setOf("right-boot", "left-boot")) else null
        private val arms = cuffAt?.let { joint ->
            listOf("right", "left").associate { side ->
                val key = "$side-$joint"
                key to OriginBankModel("$name/$joint", setOf(key, "$side-cuff"))
            }
        }.orEmpty()
        private val absorbed = buildSet {
            addAll(coat.keys - "coat")
            if (head != null) addAll(head.keys - "head")
            if (boots != null) add("left-boot")
            for ((pivot, arm) in arms) addAll(arm.keys - pivot)
        }

        fun pose(parts: List<JobPart>) = buildList {
            for (part in parts) {
                val key = part.key
                if (key in absorbed) continue
                val arm = arms[key]
                add(when {
                    key == "coat" -> coat.at(part)
                    key == "head" && head != null -> head.at(part)
                    key == "right-boot" && boots != null -> boots.at(part)
                    // The cuff uses the same elbow fraction as the link. The palm has a fixed length.
                    arm != null -> arm.at(part, height = part.height)
                    else -> part
                })
            }
        }
    }

    private fun costume(style: BankCostume, clothes: String, face: String): Rig {
        fun keys(names: String) = names.split(' ').mapTo(mutableSetOf()) { "costume-$it" }
        val eyes = if (style == BankCostume.PIRATE) "eye--1 iris--1" else "eye--1 iris--1 eye-1 iris-1"
        return Rig(style.role?.cycle ?: "wall", keys(clothes), keys("hair $eyes $face"), wall = style == BankCostume.SPECTATOR)
    }

    private val nina = Rig("nina", setOf("blouse", "braid--1", "braid-1", "ribbon", "pin"), cuffAt = "sleeve")
    private val zina = Rig("passbook", setOf("bodice", "lace", "rose"), cuffAt = "forearm")
    private val taia = Rig("ticket", setOf("jacket", "shawl", "knot", "clasp", "pocket"), cuffAt = "forearm")
    private val visitors = BankCostume.entries.associateWith { style ->
        when (style) {
            BankCostume.MINER -> costume(style, "neckline", "beard nose mouth helmet brim housing lamp")
            BankCostume.FISH -> costume(style, "stripe-0 stripe-1", "whiskers chin nose beanie turnup pompom")
            BankCostume.BRIDE -> costume(style, "train", "lips fringe diadem rose veil")
            BankCostume.COURIER -> costume(style, "strap satchel clasp", "smile curl cap visor badge")
            BankCostume.FARMER -> costume(style, "braid--1 braid-1", "smile straw brim leaf poppy")
            BankCostume.GUARD -> costume(style, "tabard cross crossbar", "helmet visor nasal guard plume")
            BankCostume.PIRATE -> costume(style, "shirtfront", "patch string goatee earring bandana tricorn crown coin")
            BankCostume.BAKER -> costume(style, "scarf", "moustache nose toque puff fold--1 fold-1")
            BankCostume.SPECTATOR -> costume(style, "collar shirtfront tie knot", "parting temple--1 temple-1 mouth")
        }
    }

    fun actor(npcId: Int, visitor: String?, parts: List<JobPart>): List<JobPart> {
        val style = visitor?.let { BankCostume.forVisitor(npcId, it) }
        val rig = when {
            style != null -> visitors.getValue(style)
            npcId == Artisan.NINA.id -> nina
            npcId == Artisan.ZINAIDA.id -> zina
            npcId == Artisan.TAISIYA.id -> taia
            else -> return parts
        }
        return rig.pose(parts)
    }

    fun wall(parts: List<JobPart>) = visitors.getValue(BankCostume.SPECTATOR).pose(parts)

    private val props = mapOf(
        "bank-cover" to OriginBankModel("passbook", setOf("bank-cover", "bank-pages", "bank-binding", "bank-seal")),
        "bank-parcel" to OriginBankModel("parcel", setOf("bank-parcel", "bank-band", "bank-string", "bank-bow")),
        "list-sheet" to OriginBankModel("list", setOf("list-sheet", "list-heading", "list-ink", "list-total")),
        "ledger-cover" to OriginBankModel("ledger", setOf("ledger-cover", "ledger-side--1", "ledger-side-1")),
    )

    fun held(parts: List<JobPart>): List<JobPart> {
        val pivot = parts.firstOrNull() ?: return parts
        val model = props[pivot.key] ?: return parts
        return buildList {
            add(model.at(pivot))
            // The ledger's turning page has its own moving hinge.
            for (part in parts) if (part.key !in model.keys) add(part)
        }
    }

    private val back = OriginBankModel("bench", setOf("back", "crest", "left", "right"))
    fun bench(parts: List<JobPart>) = listOf(back.at(parts.first(), size = 2.0))

    // Inactive seats have one authored resting pose. The carpet raises the boot soles by one pixel.
    private val seats = BankVisitor.entries.associateWith { OriginBankModel("${it.cycle}/seat") }
    private val carpets = BankVisitor.entries.associateWith { OriginBankModel("${it.cycle}/carpet") }

    fun seated(visitor: BankVisitor, frame: ArtisanFrame, skin: (() -> ItemStack)?): List<JobPart> {
        val pose = frame.pose
        val floor = pose.feet.y - floor(pose.feet.y)
        val model = when (floor) {
            .0 -> seats.getValue(visitor)
            .0625 -> carpets.getValue(visitor)
            else -> {
                // A custom floor must keep the actual knee length.
                val parts = scribeActorFrame(visitor.actorId, pose, skin, bankVisitor = visitor.cycle)
                return actor(visitor.actorId, visitor.cycle, parts) + held(frame.parts)
            }
        }
        val base = JobPart("coat", pose.feet.offset(dy = pose.hipHeight), Material.PAPER, 1.0,
            yaw = -Math.toRadians(pose.yaw), worldLight = true)
        return buildList {
            add(model.at(base))
            if (visitor == BankVisitor.PASSBOOK || visitor == BankVisitor.TICKET) add(scribeHead(pose, skin))
            addAll(held(frame.parts))
        }
    }
}
