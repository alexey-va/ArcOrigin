package ru.arc.origin

import org.bukkit.Material

/** The queue borrows two Citizens identities. The silent spectator has no place or click in the queue. */
internal enum class BankCostume(
    val role: BankVisitor?,
    val shirt: Material, val forearm: Material, val trousers: Material, val belt: Material,
    private val skin: Material, private val hair: Material, private val iris: Material,
    val glove: Material = skin, val vest: Material = shirt,
) {
    MINER(BankVisitor.MINER,
        Material.ORANGE_TERRACOTTA, Material.TERRACOTTA, Material.CYAN_TERRACOTTA, Material.BLACK_WOOL,
        Material.TERRACOTTA, Material.BROWN_WOOL, Material.GRAY_TERRACOTTA,
        glove = Material.BLACK_TERRACOTTA, vest = Material.CYAN_TERRACOTTA),
    FISH(BankVisitor.FISH,
        Material.YELLOW_TERRACOTTA, Material.YELLOW_TERRACOTTA, Material.GRAY_WOOL, Material.BROWN_TERRACOTTA,
        Material.WHITE_TERRACOTTA, Material.LIGHT_GRAY_WOOL, Material.CYAN_TERRACOTTA, vest = Material.WHITE_WOOL),
    BRIDE(BankVisitor.BRIDE,
        Material.WHITE_WOOL, Material.WHITE_CONCRETE, Material.WHITE_WOOL, Material.PINK_TERRACOTTA,
        Material.WHITE_TERRACOTTA, Material.BROWN_TERRACOTTA, Material.GREEN_TERRACOTTA),
    COURIER(BankVisitor.COURIER,
        Material.LIGHT_BLUE_WOOL, Material.WHITE_TERRACOTTA, Material.BLUE_TERRACOTTA, Material.BROWN_TERRACOTTA,
        Material.WHITE_TERRACOTTA, Material.ORANGE_TERRACOTTA, Material.BLUE_TERRACOTTA),
    FARMER(BankVisitor.FARMER,
        Material.SMOOTH_SANDSTONE, Material.TERRACOTTA, Material.GREEN_WOOL, Material.RED_TERRACOTTA,
        Material.TERRACOTTA, Material.BLACK_TERRACOTTA, Material.BROWN_TERRACOTTA, vest = Material.GREEN_WOOL),
    GUARD(BankVisitor.GUARD,
        Material.IRON_BLOCK, Material.GRAY_WOOL, Material.GRAY_CONCRETE, Material.BROWN_TERRACOTTA,
        Material.TERRACOTTA, Material.GRAY_CONCRETE, Material.BLACK_CONCRETE, glove = Material.BROWN_TERRACOTTA),
    PIRATE(BankVisitor.PIRATE,
        Material.RED_WOOL, Material.WHITE_WOOL, Material.BLACK_WOOL, Material.YELLOW_TERRACOTTA,
        Material.TERRACOTTA, Material.BLACK_TERRACOTTA, Material.GREEN_CONCRETE),
    BAKER(BankVisitor.BAKER,
        Material.SMOOTH_SANDSTONE, Material.WHITE_TERRACOTTA, Material.BROWN_WOOL, Material.RED_TERRACOTTA,
        Material.WHITE_TERRACOTTA, Material.BROWN_WOOL, Material.BROWN_TERRACOTTA),
    SPECTATOR(null,
        Material.SMOOTH_SANDSTONE, Material.WHITE_TERRACOTTA, Material.GRAY_WOOL, Material.BROWN_TERRACOTTA,
        Material.WHITE_TERRACOTTA, Material.BROWN_TERRACOTTA, Material.BLACK_TERRACOTTA, vest = Material.CYAN_WOOL);

    companion object {
        private val byCycle = entries.associateBy { it.role?.cycle }
        fun forVisitor(npcId: Int, visitor: String) = byCycle[visitor]?.takeIf { it.role?.actorId == npcId }
    }

    /** Eyes, hair and hat pivot at the neck. Clothing turns with the torso, independently of the gaze. */
    fun dress(parts: MutableList<JobPart>, skull: JobPart, torso: JobPart, pose: ScribePose) {
        fun face(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            parts.add(JobPart("costume-$key", skull.localPoint(x, y, z), mat, w, h, d,
                skull.yaw, pitch = skull.pitch, worldLight = true))
        }
        fun cloth(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            parts.add(JobPart("costume-$key", torso.localPoint(x, y, z), mat, w, h, d,
                torso.yaw, pitch = torso.pitch, worldLight = true))
        }
        fun skirt(key: String, mat: Material, drop: Double, w: Double, h: Double, d: Double, lap: Double = .486) {
            // The skirt stays over the stepping knees when the visitor bows across the counter.
            val part = JobPart("costume-$key", pose.feet.offset(dy = pose.hipHeight - drop), mat, w, h, d,
                torso.yaw, worldLight = true)
            parts.add(pose.skirtPose(part, drop, lap))
        }

        val white = Material.WHITE_WOOL
        val gold = Material.GOLD_BLOCK
        val red = Material.RED_WOOL
        val black = Material.BLACK_WOOL
        val iron = Material.IRON_BLOCK
        val eyeHeight = when (this) {
            BRIDE, FARMER -> .105
            FISH, GUARD, SPECTATOR -> .055
            else -> .075
        }
        parts.add(JobPart("head", skull.at, skin, .482, .474, .482, skull.yaw, pitch = skull.pitch, worldLight = true))
        face("hair", hair, .0, .027, -.076, .502, .430, .358)
        for (s in intArrayOf(-1, 1)) {
            if (this == PIRATE && s == 1) continue
            face("eye-$s", Material.WHITE_CONCRETE, s * .125, -.030, .241, .120, eyeHeight, .016)
            face("iris-$s", iris, s * .094, -.025, .248, .069, eyeHeight + .012, .012)
        }
        when (this) {
            MINER -> {
                face("beard", hair, .0, -.180, .171, .501, .145, .191)
                face("nose", skin, .0, -.081, .263, .097, .099, .082)
                face("mouth", Material.BLACK_TERRACOTTA, .0, -.166, .266, .129, .043, .020)
                face("helmet", Material.YELLOW_CONCRETE, .0, .207, .0, .546, .191, .547)
                face("brim", Material.YELLOW_TERRACOTTA, .0, .116, .043, .604, .059, .672)
                face("housing", Material.GRAY_CONCRETE, .0, .225, .298, .203, .193, .098)
                face("lamp", Material.SEA_LANTERN, .0, .225, .355, .133, .127, .041)
                // One shirt insert cuts both braces out of the dungarees.
                cloth("neckline", shirt, .0, .230, .128, .251, .280, .039)
            }
            FISH -> {
                face("whiskers", Material.LIGHT_GRAY_WOOL, .0, -.171, .172, .503, .170, .201)
                face("chin", white, .0, -.268, .194, .304, .139, .154)
                face("nose", Material.TERRACOTTA, .0, -.104, .265, .105, .112, .088)
                face("beanie", Material.BLUE_TERRACOTTA, .0, .207, .0, .520, .206, .524)
                face("turnup", Material.BLUE_WOOL, .0, .119, .0, .574, .103, .571)
                face("pompom", red, -.041, .351, .026, .134, .126, .134)
                for (i in 0..1) cloth("stripe-$i", Material.BLUE_WOOL, .0, -.165 + i * .193, .0, .500, .093, .267)
            }
            BRIDE -> {
                face("lips", Material.PINK_TERRACOTTA, .0, -.162, .243, .112, .046, .022)
                face("fringe", hair, .0, .170, .141, .501, .150, .228)
                face("diadem", gold, .0, .144, .0, .522, .046, .535)
                face("rose", Material.PINK_WOOL, -.175, .203, .272, .128, .123, .060)
                face("veil", white, .0, .027, -.207, .603, .540, .157)
                cloth("train", white, .0, .014, -.168, .630, .911, .112)
                skirt("skirt", white, .112, .550, .248, .475, .322)
                skirt("flounce", Material.WHITE_CONCRETE, .298, .652, .145, .598, .213)
            }
            COURIER -> {
                face("smile", Material.RED_TERRACOTTA, -.037, -.146, .243, .133, .041, .020)
                face("curl", hair, .167, .066, .182, .137, .144, .145)
                face("cap", red, .0, .203, -.025, .553, .194, .562)
                face("visor", Material.RED_TERRACOTTA, .0, .103, .304, .521, .057, .239)
                face("badge", gold, .0, .210, .259, .120, .090, .027)
                cloth("strap", Material.BROWN_WOOL, .149, .111, .0, .105, .527, .293)
                cloth("satchel", Material.BROWN_TERRACOTTA, .094, -.164, .184, .335, .273, .128)
                cloth("clasp", gold, .094, -.132, .254, .081, .075, .033)
            }
            FARMER -> {
                face("smile", Material.RED_TERRACOTTA, .0, -.162, .244, .145, .052, .017)
                face("straw", Material.HAY_BLOCK, .0, .212, .0, .536, .224, .542)
                face("brim", Material.BAMBOO_PLANKS, .0, .111, .0, .864, .066, .815)
                face("leaf", Material.GREEN_WOOL, .125, .187, .277, .155, .081, .056)
                face("poppy", red, .228, .237, .276, .129, .128, .092)
                for (s in intArrayOf(-1, 1)) cloth("braid-$s", hair, s * .185, .156, .144, .084, .460, .093)
                skirt("skirt", trousers, .112, .552, .248, .465)
            }
            GUARD -> {
                face("helmet", iron, .0, .184, .0, .557, .221, .555)
                face("visor", Material.GRAY_CONCRETE, .0, .078, .0, .582, .064, .591)
                face("nasal", iron, .0, -.019, .270, .069, .214, .078)
                face("guard", iron, .0, -.171, .0, .537, .144, .552)
                face("plume", red, .0, .328, -.057, .102, .185, .408)
                cloth("tabard", Material.BLUE_WOOL, .0, .028, .138, .359, .642, .042)
                cloth("cross", gold, .0, .021, .162, .065, .305, .021)
                cloth("crossbar", gold, .0, .077, .171, .213, .067, .019)
            }
            PIRATE -> {
                face("patch", black, .126, -.027, .255, .153, .133, .030)
                face("string", black, .192, .014, .140, .130, .035, .247)
                face("goatee", hair, .0, -.194, .223, .191, .147, .091)
                face("earring", gold, -.255, -.113, .102, .060, .116, .072)
                face("bandana", red, .0, .099, .0, .519, .087, .532)
                face("tricorn", black, .0, .217, .0, .735, .159, .623)
                face("crown", black, .0, .330, .0, .393, .102, .496)
                face("coin", gold, .0, .234, .318, .117, .109, .037)
                cloth("shirtfront", Material.SMOOTH_SANDSTONE, .0, .071, .130, .193, .553, .038)
            }
            BAKER -> {
                face("moustache", hair, .0, -.125, .249, .282, .064, .053)
                face("nose", skin, .0, -.082, .266, .091, .096, .068)
                face("toque", white, .0, .197, .0, .521, .217, .526)
                face("puff", white, .0, .342, .0, .656, .134, .601)
                for (s in intArrayOf(-1, 1)) {
                    face("fold-$s", white, s * .143, .412 + s * .012, .0, .247, .113, .513)
                }
                // Gather the apron at the lap without moving its top edge below the scarf.
                val tuck = .128 * (pose.bench?.drape ?: .0)
                cloth("apron", white, .0, -.131 + tuck, .131, .417, .824 - 2 * tuck, .043)
                cloth("scarf", red, .0, .241, .0, .523, .104, .335)
            }
            SPECTATOR -> {
                // Receding hairline leaves the forehead bare. The sideburns read in profile at the wall.
                face("parting", hair, .0, .211, -.042, .504, .086, .425)
                for (s in intArrayOf(-1, 1)) {
                    face("temple-$s", Material.LIGHT_GRAY_WOOL, s * .243, .033, .096, .025, .180, .090)
                }
                face("mouth", Material.BROWN_TERRACOTTA, .0, -.161, .241, .139, .031, .018)
                cloth("collar", shirt, .0, .292, .0, .501, .079, .279)
                cloth("shirtfront", shirt, .0, .163, .130, .161, .400, .037)
                cloth("tie", Material.RED_TERRACOTTA, .0, .127, .155, .077, .356, .038)
                cloth("knot", red, .0, .254, .162, .119, .091, .043)
            }
        }
    }
}
