package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SEATED_KNEE = .423
internal const val THIGH_WIDTH = .239

/** Feet and grips are in world space. Only the body yaw uses Bukkit degrees. */
internal data class ScribePose @JvmOverloads constructor(
    val feet: JobPoint,
    val yaw: Double,
    val look: JobPoint,
    val right: JobPoint? = null,
    val left: JobPoint? = null,
    val lean: Double = .0,
    val crouch: Double = .0,
    val stride: Double = .0,
    // Authored steps settle both boots at stride zero. A walking cycle passes one boot over the other.
    val strideWeight: Double? = null,
    val smith: SmithStance? = null,
    val braced: Boolean = false,
    val bench: BankSeatPose? = null,
) {
    val step = sin(stride) * (strideWeight ?: 1.0)
    val lift = cos(stride) * (strideWeight ?: abs(step))
    val hipHeight = .735 - crouch + .024 * abs(step)
}

/** A prop can ease in and out of the walking arm swing without a snap on the first free frame. */
internal fun scribeRestHand(pose: ScribePose, right: Boolean): JobPoint {
    val side = if (right) 1 else -1
    val step = side * pose.step
    val yaw = Math.toRadians(pose.yaw)
    val z = .032 - .158 * step
    return pose.feet.offset(-side * cos(yaw) * .356 - sin(yaw) * z,
        .812 - pose.crouch + .067 * abs(step), -side * sin(yaw) * .356 + cos(yaw) * z)
}

/** Food, hats and the face share the same neck pivot, even through a nod. */
internal fun scribeHead(pose: ScribePose, skin: (() -> ItemStack)? = null): JobPart {
    val yaw = -Math.toRadians(pose.yaw)
    val forward = JobPoint(sin(yaw), .0, cos(yaw))
    val right = JobPoint(-cos(yaw), .0, sin(yaw))
    val neck = pose.feet.offset(forward.x * .720 * sin(pose.lean), pose.hipHeight + .720 * cos(pose.lean),
        forward.z * .720 * sin(pose.lean))
    val gaze = pose.look - neck.offset(dy = .195)
    val lateral = -gaze.dot(right)
    val ahead = gaze.dot(forward)
    // Let the body lead a turn when the prop passes behind the head. Clamping atan2 at ±π snaps across the neck.
    val follow = (.85 + ahead / hypot(gaze.x, gaze.z).coerceAtLeast(.23)).coerceIn(.0, 1.0)
    val heading = yaw + atan2(lateral, ahead.coerceAtLeast(.12)).coerceIn(-1.27, 1.27) * follow
    val pitch = atan2(-gaze.y, hypot(gaze.x, gaze.z)).coerceIn(-.72, .98)
    val head = neck.offset(sin(heading) * sin(pitch) * .201, cos(pitch) * .201, cos(heading) * sin(pitch) * .201)
    return JobPart("head", head, Material.PLAYER_HEAD, 1.0, yaw = heading, pitch = pitch, item = skin, fixed = true, worldLight = true)
}

/** The same rigid parts and hand contacts drive both the public scene and the offline preview. */
internal fun scribeActorFrame(
    npcId: Int, pose: ScribePose, skin: (() -> ItemStack)? = null, seated: DiningGuestRig? = null,
    bankVisitor: String? = null,
): List<JobPart> = scribeFigure(npcId, pose, skin, seated, bankVisitor?.let { BankCostume.forVisitor(npcId, it) })

/** The spectator turns above the hips while both boots remain planted towards the wall. */
internal fun scribeWallFrame(pose: ScribePose, stance: Double) =
    scribeFigure(null, pose, null, null, BankCostume.SPECTATOR, stance)

private fun scribeFigure(
    npcId: Int?, pose: ScribePose, skin: (() -> ItemStack)?, seated: DiningGuestRig?,
    costume: BankCostume?, fixedStance: Double? = null,
): List<JobPart> = buildList {
    val artisan = npcId?.let(Artisan::byId)
    val bank = artisan?.bankActor == true
    val guest = seated?.style
    require(npcId == 399 || npcId == 402 || artisan != null || guest != null || costume == BankCostume.SPECTATOR)
    val kaspar = npcId == 399
    val yaw = -Math.toRadians(pose.yaw)
    val forward = JobPoint(sin(yaw), .0, cos(yaw))
    val right = JobPoint(-cos(yaw), .0, sin(yaw))
    val stride = pose.step
    val hip = pose.hipHeight
    val lean = pose.lean
    fun local(side: Double, y: Double, z: Double) =
        pose.feet.offset(right.x * side + forward.x * z, y, right.z * side + forward.z * z)
    fun body(side: Double, up: Double, z: Double = .0) =
        local(side, hip + up * cos(lean) - z * sin(lean), up * sin(lean) + z * cos(lean))
    fun cloth(key: String, mat: Material, side: Double, up: Double, z: Double, w: Double, h: Double, d: Double) {
        add(JobPart(key, body(side, up, z), mat, w, h, d, yaw, pitch = lean, worldLight = true))
    }

    val black = Material.BLACK_WOOL
    val gold = Material.GOLD_BLOCK
    val red = Material.RED_WOOL
    val green = Material.GREEN_CONCRETE
    val white = Material.WHITE_WOOL
    val pale = Material.SMOOTH_SANDSTONE
    val slate = Material.CYAN_TERRACOTTA
    val coat = costume?.shirt ?: guest?.coat ?: artisan?.shirt ?: if (kaspar) red else green
    val stripe = guest?.trim ?: artisan?.trim ?: if (kaspar) gold else black
    val hand = costume?.glove ?: if (guest != null) Material.WHITE_TERRACOTTA else artisan?.glove ?: if (kaspar) pale else Material.BLACK_TERRACOTTA
    val trousers = costume?.trousers ?: artisan?.trousers

    val skull = scribeHead(pose, skin)
    val torso = JobPart("coat", body(.0, .373), costume?.vest ?: coat, .494, .738, .253, yaw, pitch = lean, worldLight = true)
    add(torso)
    cloth("belt", costume?.belt ?: if (bank) Material.BROWN_TERRACOTTA else black, .0, .048, .013, .507, .076, .300)
    if (costume != null) {
        costume.dress(this, skull, torso, pose)
    } else if (bank) {
        // The skirt follows the hips, leaving the two shins and boots free to step under its hem.
        val hem = if (artisan == Artisan.ZINAIDA) .326 else .238
        val skirt = pose.skirtPose(JobPart("skirt", local(.0, hip - hem / 2 + .01, .0), artisan.trousers,
            .535, hem, .334, yaw, worldLight = true), hem / 2 - .01)
        add(skirt)
        when (artisan) {
            Artisan.NINA -> {
                cloth("blouse", artisan.apron, .0, .402, .130, .316, .582, .041)
                for (s in intArrayOf(-1, 1)) {
                    cloth("braid-$s", Material.BROWN_WOOL, s * .179, .460, .158, .068, .496, .070)
                }
                cloth("ribbon", stripe, .0, .571, .159, .242, .068, .045)
                cloth("pin", gold, .0, .564, .188, .069, .084, .025)
            }
            Artisan.ZINAIDA -> {
                cloth("bodice", artisan.apron, .0, .307, .0, .502, .456, .279)
                cloth("lace", Material.WHITE_TERRACOTTA, .0, .540, .147, .197, .217, .045)
                cloth("rose", stripe, -.144, .480, .170, .109, .112, .052)
                for (s in intArrayOf(-1, 1)) {
                    val at = if (pose.bench == null) local(s * .157, hip - .159 + s * .052, s * .174)
                        else skirt.localPoint(-s * .157, (-.006 + s * .052) * skirt.height / hem,
                            s * (skirt.depth / 2 + .007) + if (s < 0) .029 * pose.bench.drape else .0)
                    add(JobPart("rose-$s", at, if (s == 1) Material.PINK_WOOL else stripe,
                        .114, .103, .030, yaw, pitch = skirt.pitch, worldLight = true))
                }
            }
            Artisan.TAISIYA -> {
                cloth("jacket", artisan.apron, .0, .349, .0, .506, .535, .284)
                cloth("shawl", stripe, .0, .607, .0, .553, .151, .331)
                cloth("knot", stripe, .082, .464, .163, .109, .192, .048)
                cloth("clasp", gold, .082, .564, .197, .073, .073, .034)
                cloth("pocket", coat, -.135, .215, .152, .158, .139, .029)
            }
            else -> Unit
        }
    } else if (guest != null) {
        cloth("shirtfront", pale, .0, .472, .132, .142, .376, .030)
        if (guest.tankard) {
            cloth("scarf", stripe, .0, .61, .012, .514, .103, .304)
            cloth("knot", stripe, .103, .499, .164, .088, .176, .044)
        } else {
            cloth("lapel", stripe, .0, .360, .0, .508, .347, .274)
            cloth("brooch", gold, .0, .575, .164, .072, .077, .035)
        }
    } else if (artisan != null) {
        cloth("buckle", gold, .0, .049, .151, .099, .079, .037)
        if (artisan == Artisan.MILA) {
            // The ledger keeper wears brass-pinned leather straps over her claret tunic.
            cloth("bodice", artisan.apron, .0, .256, .132, .478, .319, .031)
            for (s in intArrayOf(-1, 1)) {
                cloth("strap-$s", artisan.apron, s * .158, .535, .133, .071, .332, .029)
                cloth("stud-$s", gold, s * .158, .428, .158, .052, .052, .021)
            }
            cloth("collar", stripe, .0, .648, .139, .244, .088, .038)
        } else if (artisan == Artisan.GRIGORY) {
            cloth("vest", artisan.apron, .0, .364, .0, .508, .576, .279)
            cloth("placket", stripe, .0, .341, .144, .078, .502, .025)
            for (i in 0..2) cloth("button-$i", gold, .0, .223 + i * .134, .160, .041, .041, .017)
            cloth("collar", coat, .0, .614, .142, .135, .134, .037)
        } else if (artisan == Artisan.CHRIS || artisan == Artisan.MATEO || artisan == Artisan.ARTHUR || artisan == Artisan.GUIDE) {
            // Layer the shirt over a single waistcoat so the two sides meet below the buttons.
            cloth("vest", artisan.apron, .0, .351, .135, .490, .484, .033)
            cloth("shirtfront", white, .0, .440, .143, .142, .406, .040)
            if (artisan == Artisan.ARTHUR) {
                cloth("tie", stripe, .0, .474, .174, .073, .288, .044)
                cloth("knot", stripe, .0, .617, .178, .110, .074, .054)
                cloth("pin", gold, -.155, .522, .161, .076, .034, .020)
            } else {
                cloth("tie", stripe, .0, .597, .174, .187, .066, .044)
                cloth("buttons", if (artisan == Artisan.CHRIS) gold else black, .0, .330, .167, .030, .199, .023)
            }
        } else {
            // The shirt neckline cuts two shoulder straps out of one continuous apron.
            cloth("apron", artisan.apron, .0, .229, .137, .404, .914, .039)
            cloth("collar", coat, .0, .618, .142, .258, .169, .035)
            cloth("pocket", if (artisan == Artisan.JASPER) Material.LIGHT_GRAY_WOOL else Material.SPRUCE_PLANKS,
                -.078, .233, .162, .146, .086, .022)
        }
    } else if (kaspar) {
        cloth("tabard", pale, .0, .365, .134, .326, .541, .029)
        cloth("beard", Material.SNOW_BLOCK, .0, .595, .170, .322, .310, .096)
        cloth("beard-tip", white, .0, .419, .177, .192, .105, .078)
        // The gold border continues over the belt as its buckle.
        cloth("stole", gold, .0, -.138, .151, .152, .453, .037)
        cloth("stole-inset", red, .0, -.165, .165, .075, .361, .022)
    } else {
        cloth("stripe", black, .0, .462, .0, .502, .110, .261)
        cloth("hem", black, .0, .236, .0, .501, .086, .260)
        cloth("apron", slate, .0, .069, .138, .405, .406, .044)
        cloth("pocket", Material.GRAY_WOOL, .0, .047, .165, .235, .109, .022)
        cloth("lock", Material.OXIDIZED_COPPER, .187, .397, .176, .081, .688, .077)
    }

    val heading = skull.yaw
    val pitch = skull.pitch
    val head = skull.at
    if (artisan?.villager == true) {
        fun face(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            val depth = y * sin(pitch) + z * cos(pitch)
            val center = head.offset(x * cos(heading) + depth * sin(heading), y * cos(pitch) - z * sin(pitch),
                depth * cos(heading) - x * sin(heading))
            add(JobPart(key, center, mat, w, h, d, heading, pitch = pitch, worldLight = true))
        }
        face("head", Material.TERRACOTTA, .0, .032, .0, .495, .538, .477)
        face("brow", Material.BROWN_TERRACOTTA, .0, .030, .245, .398, .062, .033)
        face("nose", Material.DRIPSTONE_BLOCK, .0, -.124, .303, .124, .239, .144)
        for (s in intArrayOf(-1, 1)) {
            face("eye-$s", white, s * .129, -.030, .242, .120, .062, .017)
            face("iris-$s", Material.GREEN_CONCRETE, s * .102, -.030, .253, .061, .063, .011)
        }
    } else if (costume == null) {
        add(skull)
    }

    // A smith twists above the belt. The feet stay lined up with the work, even at full wind-up.
    val smith = pose.smith
    val stance = fixedStance ?: seated?.heading ?: smith?.heading ?: yaw
    val aheadLeg = if (stance == yaw) forward else JobPoint(sin(stance), .0, cos(stance))
    fun legAt(side: Double, y: Double, z: Double, planted: Double = 1.0): JobPoint {
        // The free-side boot bears the weight all the way through a series of blows.
        val lead = if (pose.braced && side < .0) .225 else .0
        if (smith == null && seated == null && fixedStance == null) return local(side, y, z + lead * planted)
        val depth = z + (lead - (smith?.advance ?: .0)) * planted
        return pose.feet.offset(-cos(stance) * side + aheadLeg.x * depth, y, sin(stance) * side + aheadLeg.z * depth)
    }

    val covered = seated?.solidTable == true
    val bench = pose.bench
    for (side in intArrayOf(1, -1)) {
        val name = if (side == 1) "right" else "left"
        val step = side * stride
        val transfer = bench?.step(side) ?: .0
        val sole = if (bench == null) .085 * maxOf(.0, side * pose.lift) else .26 * transfer * (1 - transfer)
        val boot = if (kaspar) .124 else .231
        val foot = bench?.ankle(transfer) ?: if (seated == null) .196 * step else SEATED_KNEE
        val ankle = legAt(side * .123, sole + boot, foot)
        val knee = when {
            seated != null -> legAt(side * .123, hip, if (covered) .274 else SEATED_KNEE)
            bench != null -> legAt(side * .123, hip - (hip - boot - sole) * .5 * (1 - bench.fold),
                bench.knee(foot, pose.crouch))
            else -> legAt(side * .123, (sole + boot + hip) * .50, .098 * step + .50 * pose.crouch + sole, .35)
        }
        val thigh = legAt(side * .123, hip + .018 * (1 - (bench?.fold ?: .0)), .0, .0)
        fun leg(key: String, mat: Material, top: JobPoint, end: JobPoint, w: Double) {
            val v = top - end
            add(JobPart("$name-$key", top - v * .5, mat, w, sqrt(v.dot(v)) + .019, w, stance,
                pitch = atan2(v.dot(aheadLeg), v.y), worldLight = true))
        }
        leg("thigh", trousers ?: if (kaspar) white else slate, thigh, knee, THIGH_WIDTH)
        if (!covered) {
            leg("shin", trousers ?: if (seated != null) slate else if (kaspar) pale else white, knee, ankle, .231)
            add(JobPart("$name-boot", legAt(side * .123, sole + boot / 2, foot + .020),
                if (kaspar) Material.WHITE_TERRACOTTA else Material.BROWN_TERRACOTTA, .241, boot, .278, stance, worldLight = true))
        }
        if (artisan == null && !kaspar && guest == null && costume == null) {
            add(JobPart("$name-trim", legAt(side * .123, sole + .172, .196 * step + .020),
                white, .244, .042, .285, yaw, worldLight = true))
            cloth("$name-strap", slate, side * .127, .464, .137, .050, .472, .022)
        }

        val socket = body(side * .357, .656)
        val rest = scribeRestHand(pose, side == 1)
        val grip = (if (side == 1) pose.right else pose.left) ?: rest
        val hammer = if (side == 1) smith else null
        val shoulder = when {
            hammer != null -> hammer.shoulder(socket, grip)
            bank -> {
                val extend = ((grip - socket).dot(forward) - .31).coerceIn(.0, .35) * .28
                socket.offset(forward.x * extend, (grip.y - socket.y + .10).coerceIn(.0, .4) * .15, forward.z * extend)
            }
            else -> socket
        }
        // Two equal links fold down and out, even when both hands work on the same page.
        val reach = grip - shoulder
        val length2 = reach.dot(reach)
        val pole = right * (side * .66) - forward * .40 - JobPoint(.0, 1.0, .0)
        val bend = pole - reach * (pole.dot(reach) / length2.coerceAtLeast(.000001))
        val lift = grip - rest
        val flex = (.18 + 3.2 * sqrt(lift.dot(lift))).coerceAtMost(1.0)
        val offset = flex * sqrt(maxOf(.0004, .313 * .313 - length2 * .25) / (bend.dot(bend) + .16))
        val relaxed = (grip - reach * .5).offset(bend.x * offset, bend.y * offset, bend.z * offset)
        val elbow = hammer?.elbow(shoulder, grip, relaxed) ?: relaxed
        fun link(key: String, mat: Material, top: JobPoint, end: JobPoint, w: Double, start: Double, stop: Double) {
            val v = top - end
            val length = sqrt(v.dot(v)).coerceAtLeast(.001)
            // Carry the sleeve's width along the shortest arc from a relaxed, forward-reaching arm.
            // A plain atan2(x,z) would spin the cuff by half a turn as the wrist passes under the elbow.
            val axis = v * (1.0 / length)
            val bisector = (axis - forward * .8).offset(dy = .6)
            val width = hammer?.width(axis) ?: (bisector * (axis.dot(right) / axis.dot(bisector).coerceAtLeast(.000001)) - right)
            // Decompose the width, length and depth axes into JobPart's X-Y-X order.
            val sine = hypot(width.y, width.z)
            val base = if (sine < .000001) atan2(axis.z, axis.y) else atan2(width.y, -width.z)
            val pitch = if (sine < .000001) .0 else atan2(axis.x, width.y * axis.z - width.z * axis.y)
            add(JobPart("$name-$key", top - v * ((start + stop) * .5), mat, w, length * (stop - start),
                w, atan2(sine, width.x), pitch = if (key == "hand") pitch + Math.PI / 2 else pitch, basePitch = base, worldLight = true))
        }
        link("sleeve", coat, shoulder, elbow, .225, -.255, 1.09)
        if (costume == null) {
            if (bank && artisan != Artisan.NINA) link("cuff", stripe, elbow, grip, .207, .512, .778)
            else link("cuff", stripe, shoulder, elbow, .237, .813, 1.077)
        }
        val forearm = costume?.forearm ?: if (artisan == Artisan.NINA) hand else guest?.coat ?: artisan?.shirt ?: if (kaspar) pale else green
        // A bare wrist must stay behind the flat palm, even at maximum elbow flexion.
        link("forearm", forearm, elbow, grip, if (costume == BankCostume.SPECTATOR) .157 else .195, -.110, .88)
        if (hammer == null && !bank) {
            add(JobPart("$name-hand", grip, hand, .189, .180, .191, yaw, worldLight = true))
        } else {
            // Continue the forearm through the knuckles when grasping a handle or a document.
            val half = .090 / sqrt((elbow - grip).dot(elbow - grip)).coerceAtLeast(.001)
            link("hand", hand, elbow, grip, .189, 1 - half, 1 + half)
        }
    }
}
