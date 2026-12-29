package ru.arc.origin

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Quaterniond
import org.joml.Vector3d
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class DiningMotion { REST, BITE, SIP, TOAST, TELL, LISTEN, WIPE, PONDER, PROTEST, SPLASH }

/** Each grip and item transform is computed in the same frame. The player's plate stays interactive. */
internal class DiningGuestRig(
    val id: Int,
    val seat: OriginDiningPoint,
    val config: OriginDiningLifeConfig,
    private val skin: (() -> ItemStack)? = null,
    private val hat: (() -> ItemStack)? = null,
    private val mug: (() -> ItemStack)? = null,
    private val fork: (() -> ItemStack)? = null,
    val solidTable: Boolean = false,
) {
    val style = config.guests.getValue(id)
    val heading = -Math.toRadians(seat.yaw.toDouble())
    // The hip stays on the tread. A full table can occupy the space just past its edge.
    val base = JobPoint(seat.x + .21 * sin(heading), seat.y, seat.z + .21 * cos(heading))
    private val hip = config.guestHip
    private val yaw = seat.yaw.toDouble()
    val eyes = base.offset(dy = hip + .915)
    val ahead = eyes.offset(sin(heading), -.035, cos(heading))

    /** Time is normalized to the same 64-key timeline used by the workers. */
    fun frame(
        motion: DiningMotion, t: Int, look: JobPoint = ahead, turn: Double = .0,
        plate: JobPoint? = null, dish: String = "",
    ): List<JobPart> {
        val idle = ScribePose(base, yaw, look, crouch = .735 - hip)
        val gesture = ScribeGesture(idle, t)
        with(gesture) {
            val draw = hold(0, 15, 48, 64)
            val raise = hold(4, 24, 42, 60)
            val beat = hold(19, 26, 28, 35) + .58 * hold(34, 39, 39, 47)
            val speaking = motion == DiningMotion.TELL || motion == DiningMotion.PROTEST
            val eating = motion == DiningMotion.BITE && plate != null
            val drinking = motion == DiningMotion.SIP && mug != null
            val wipe = motion == DiningMotion.WIPE
            val study = motion == DiningMotion.PONDER
            val recoil = if (motion == DiningMotion.SPLASH) hold(0, 6, 9, 29) else .0
            val nod = if (motion == DiningMotion.LISTEN) beat else .0
            val faceTable = when {
                eating || drinking || wipe -> hold(0, 14, 47, 64)
                else -> .0
            }
            val sip = if (drinking) hold(22, 32, 38, 48) else .0
            val taste = if (eating) hold(19, 37, 39, 53) else .0
            val reach = if (eating) hold(1, 16, 20, 35) else .0
            // Auto seats put the plate at one block. The fixed restaurant layout reaches 1.3.
            // Come in from the side for the near plate so the handle passes outside the cheek.
            val close = if (eating) {
                val forward = (requireNotNull(plate).x - seat.x) * sin(heading) + (plate.z - seat.z) * cos(heading)
                ((1.3 - forward) / .3).coerceIn(.0, 1.0)
            } else .0
            val lean = .032 + (.206 - .104 * close) * reach + .045 * taste - .108 * sip + .057 * nod +
                (if (speaking) .066 * beat else if (study) .080 * raise else .0) - .235 * recoil
            val talk = if (!speaking) .0 else if (motion == DiningMotion.PROTEST) 1.0 else .69
            val bodyTurn = turn.coerceIn(-23.0, 23.0) * (1 - faceTable) - 5.0 * beat * talk
            val gaze = when {
                eating -> mix(look, mix(requireNotNull(plate), point(.04, hip + .806, 1.4), taste), faceTable)
                drinking -> mix(look, point(.0, hip + .89 + .302 * sip, 1.25), faceTable)
                wipe -> mix(look, point(.0, hip + .858, 1.15), faceTable)
                else -> look.offset(dy = .29 * recoil - .179 * nod - (if (study) .11 * raise else .0))
            }
            val pose = idle.copy(yaw = yaw + bodyTurn, look = gaze, lean = lean)
            val head = scribeHead(pose, skin)
            val lip = head.localPoint(.0, -.140, .292)
            val props = ArrayList<JobPart>(4)
            val chest = ScribeGesture(pose, t)
            val r = chest.point(.325, hip + .282, .132)
            val l = chest.point(-.325, hip + .274, .136)
            var right = r
            var left = l
            if (mug != null) {
                val toast = if (motion == DiningMotion.TOAST) raise else .0
                val pass = if (drinking) hold(1, 26, 43, 63) else .0
                val gulp = hold(29, 32, 33, 36) + hold(36, 39, 40, 43)
                val tilt = sip * (.626 + .066 * gulp)
                val rotation = Quaterniond().rotationY(heading).rotateX(-tilt).rotateY(PI / 2)
                val scale = config.mug.scale.toDouble()
                val pixel = scale * 1.38 / 16
                val lift = config.mug.lift.toDouble()
                // In GROUND the handle runs along local +Z, the near edge is local +X.
                val rim = rotation.transform(Vector3d(2 * pixel, 5 * pixel - lift, .0))
                val contact = lip.offset(-rim.x, -rim.y, -rim.z)
                val table = point(-.308 - .04 * recoil, hip + .664 + .216 * toast, .420 + .094 * toast)
                val center = mix(table, contact, pass).offset(dy = .048 * sin(PI * pass))
                val cup = scribeHandheld("mug", center, Material.PAPER, rotation, scale, mug, .0).copy(ground = true, worldLight = true)
                props += cup
                left = cup.localPoint(.0, 2.85 * pixel - lift, 3.72 * pixel)
            }
            when {
                eating && fork != null -> {
                    val scale = config.fork.scale.toDouble()
                    val tip = scale * 10 / 16
                    val dip = hold(11, 18, 19, 26)
                    val bring = hold(18, 36, 39, 55)
                    val size = hold(0, 9, 53, 64)
                    val approach = .425 + .745 * close
                    val rotation = Quaterniond().rotationY(heading + approach + (2.33 - approach) * bring)
                        .rotateX(1.38 + .655 * dip - .08 * bring).rotateY(.49)
                    val end = rotation.transform(Vector3d(.0, tip, .0))
                    val food = requireNotNull(plate).offset(
                        -.14 * sin(heading) - .15 * cos(heading), if (dish == "fish") .093 else .147,
                        -.14 * cos(heading) + .15 * sin(heading))
                    val pickup = food.offset(dy = .154 * (1 - dip))
                    val bite = lip.offset(-.014 * cos(heading), .0, .014 * sin(heading))
                    // Preserve the wrist arc and retract along the same path clear of the face.
                    val target = mix(pickup, bite, bring).offset(dy = .053 * sin(PI * bring))
                    val arc = sin(PI * draw)
                    right = mix(r, target.offset(-end.x, -end.y, -end.z), draw)
                        .offset(-(.17 * cos(heading) + .09 * sin(heading)) * arc, .19 * arc,
                            (.17 * sin(heading) - .09 * cos(heading)) * arc)
                    if (size > .0) {
                        val tool = scribeHandheld("fork", right, Material.PAPER, rotation, scale * size, fork, .0)
                            .copy(ground = true, worldLight = true)
                        props += tool
                        val portion = hold(16, 19, 35, 39)
                        if (portion > .0) {
                            val color = when (dish) {
                                "egg" -> Material.YELLOW_CONCRETE
                                "fish" -> Material.ORANGE_TERRACOTTA
                                else -> Material.RED_TERRACOTTA
                            }
                            props += JobPart("bite", tool.localPoint(.0, tip - .010, .0), color,
                                .104 * portion, .074 * portion, .097 * portion, tool.yaw,
                                pitch = tool.pitch, basePitch = tool.basePitch, worldLight = true)
                        }
                    }
                    if (mug == null) left = mix(l, point(-.368, hip + .550, .404), draw)
                        .offset(dy = .088 * sin(PI * draw))
                }
                speaking -> {
                    right = mix(r, chest.point(.326 + .122 * beat, hip + .508 + .131 * beat * talk,
                        .389 + .108 * beat), draw).offset(dy = .098 * sin(PI * draw))
                    if (mug == null) left = mix(l, chest.point(-.322, hip + .551, .365), raise * talk)
                }
                wipe -> {
                    val pass = ease(23, 31) - ease(34, 43)
                    val touch = lip.offset(-.116 * cos(heading) * (1 - 1.45 * pass) + .124 * sin(heading),
                        -.012, .116 * sin(heading) * (1 - 1.45 * pass) + .124 * cos(heading))
                    right = mix(r, touch, raise).offset(-.079 * cos(heading) * sin(PI * raise),
                        .0, .079 * sin(heading) * sin(PI * raise))
                    val size = hold(2, 13, 51, 62)
                    if (size > .0) {
                        val cloth = right.offset(-.111 * sin(heading) * size, .0, -.111 * cos(heading) * size)
                        props += JobPart("napkin", cloth, Material.WHITE_WOOL, .235 * size, .227 * size, .034 * size, heading, worldLight = true)
                        props += JobPart("hem", cloth.offset(dy = -.076 * size), style.trim, .238 * size,
                            .026 * size, .038 * size, heading, worldLight = true)
                    }
                }
                study -> {
                    right = mix(r, head.localPoint(-.202, -.250, .235), raise)
                        .offset(dy = -.089 * sin(PI * raise))
                }
                motion == DiningMotion.SPLASH ->
                    right = mix(r, chest.point(.293, hip + .883, .356), hold(1, 10, 26, 53))
            }
            val body = scribeActorFrame(id, pose.copy(right = right, left = left), skin, this@DiningGuestRig)
            if (hat != null) style.hat?.let { props += it.on(head, hat) }
            return if (props.isEmpty()) body else body + props
        }
    }
}
