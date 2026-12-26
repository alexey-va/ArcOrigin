package ru.arc.origin

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.ResolvableProfile
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.citizensnpcs.api.event.NPCLeftClickEvent
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.trait.CommandTrait
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.SpatialReach
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Borrow only visibility. Citizens keeps its real position, equipment, skin and commands throughout.
 * The single nonpersistent Interaction is the moving player-sized target for both mouse buttons.
 */
internal class OriginScribeActor(
    private val world: World, displays: PaperPacketDisplays, frame: Int, private val npcId: Int,
    private val uuid: UUID, private val home: JobPoint,
) : Listener, AutoCloseable {
    companion object {
        private val kaspar = UUID.fromString("62049fcc-626d-4551-83c4-e81d824f5822")
        private val active = mutableMapOf<Int, OriginScribeActor>()

        fun irisFeet(entity: Entity): JobPoint? = active[OriginMaster.IRIS.npcId]
            ?.takeIf { it.native === entity && it.target?.isValid == true }?.feet
    }

    private val model = OriginJobScene(displays, world, frame, displayRange = 24f / 64f)
    private val hidden = mutableSetOf<Player>()
    private var native: Player? = null
    private var target: Interaction? = null
    private var skin: (() -> ItemStack)? = null
    private var feet = home
    private val owner = "origin-scribe-$npcId"

    private fun citizen(): NPC? {
        if (world.name != GUILD_WORLD || !((npcId == 399 && uuid == kaspar) ||
                (npcId == OriginMaster.IRIS.npcId && uuid == OriginMaster.IRIS.uuid))) return null
        val npc = diningRegistry()?.getById(npcId) ?: return null
        if (npc.id != npcId || npc.uniqueId != uuid || !npc.isSpawned) return null
        val player = npc.entity as? Player ?: return null
        // Citizens transforms the UUID version nibble for its PLAYER entity.
        return npc.takeIf { player.uniqueId == npc.minecraftUniqueId && player.isValid && player.world.uid == world.uid &&
            player.isVisibleByDefault && !player.isInvisible && player.location.jobPoint().near(home, .30) }
    }

    fun start(): Boolean = guarded {
        val actor = citizen()?.entity as? Player ?: return@guarded false
        if (native != null) return@guarded native === actor && target?.isValid == true
        if (npcId in active) return@guarded false
        val profile = actor.playerProfile
        if (!profile.hasTextures()) return@guarded false
        val viewers = world.players.filterNot { it.hasMetadata("NPC") }
        if (viewers.any { !it.canSee(actor) }) return@guarded false
        val head by lazy(LazyThreadSafetyMode.NONE) {
            ItemStack.of(Material.PLAYER_HEAD).apply {
                setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(profile))
            }
        }
        skin = { head }
        native = actor
        active[npcId] = this
        feet = home
        target = world.spawn(home.inWorld(world), Interaction::class.java) {
            it.isPersistent = false
            it.isInvulnerable = true
            it.setGravity(false)
            it.isResponsive = true
            it.interactionWidth = .73f
            it.interactionHeight = 1.86f
        }
        Bukkit.getPluginManager().registerEvents(this, ArcOriginPlugin.instance)
        OriginNpcHolograms.setNameHiddenTemporarily(npcId, owner, true)
        viewers.forEach { hide(it, actor) }
        val eye = actor.eyeLocation
        show(ScribePose(home, actor.location.yaw.toDouble(), eye.add(eye.direction).jobPoint()))
    }

    fun show(pose: ScribePose): Boolean = guarded {
        val hit = target ?: return@guarded false
        if (!hit.isValid || native !== citizen()?.entity || !pose.feet.near(home, 3.2)) return@guarded false
        val parts = scribeActorFrame(npcId, pose, skin)
        val head = parts.first { it.key == "head" }.at
        val next = pose.feet.offset((head.x - pose.feet.x) * .38, .0, (head.z - pose.feet.z) * .38)
        val at = next.inWorld(world)
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) ||
            (!hit.location.jobPoint().near(next, .001) && !hit.teleport(at))) return@guarded false
        val top = (head.y - pose.feet.y + .24).toFloat()
        if (hit.interactionHeight != top) hit.interactionHeight = top
        feet = pose.feet
        model.show(parts)
        true
    }

    private inline fun guarded(action: () -> Boolean): Boolean {
        val ok = try { action() } catch (failure: Exception) {
            warn("ORIGIN_CHARMS phase=ACTOR_STOPPED npc={}", npcId, failure)
            false
        }
        if (!ok) close()
        return ok
    }

    private fun hide(viewer: Player, actor: Player) {
        if (hidden.add(viewer)) viewer.hideEntity(ArcOriginPlugin.instance, actor)
    }

    private fun reconcile(viewer: Player) {
        val actor = native ?: return
        if (viewer.hasMetadata("NPC")) return
        if (viewer.world.uid != world.uid) {
            if (hidden.remove(viewer)) restore(viewer, actor)
        } else if (viewer !in hidden) {
            if (viewer.canSee(actor)) hide(viewer, actor) else close()
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) = reconcile(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onWorld(event: PlayerChangedWorldEvent) = reconcile(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) { hidden.remove(event.player) }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onClick(event: PlayerInteractEntityEvent) {
        if (event.rightClicked !== target || event.hand != EquipmentSlot.HAND) return
        event.isCancelled = true
        click(event.player, CommandTrait.Hand.RIGHT)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onAttack(event: PrePlayerAttackEntityEvent) {
        if (event.attacked !== target || event.willAttack() && event.isCancelled) return
        event.isCancelled = true
        click(event.player, CommandTrait.Hand.LEFT)
    }

    private fun click(player: Player, hand: CommandTrait.Hand) {
        val hit = target ?: return
        if (!hit.isValid || player !in hidden || !player.isOnline || player.isDead ||
            player.world.uid != world.uid || player.gameMode == GameMode.SPECTATOR || !player.canSee(hit)) return
        val npc = citizen()?.takeIf { it.entity === native } ?: return
        val eye = player.eyeLocation
        val ray = eye.direction
        val reach = SpatialReach.NativeInteraction.distance(player).coerceAtMost(4.5)
        val contact = hit.boundingBox.expand(.08).rayTrace(eye.toVector(), ray, reach) ?: return
        val distance = eye.toVector().distance(contact.hitPosition)
        if (world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null) return
        val event = if (hand == CommandTrait.Hand.RIGHT) NPCRightClickEvent(npc, player) else NPCLeftClickEvent(npc, player)
        // Citizens' EventListen dispatches the trait separately, after consumers have had a chance to cancel.
        if (event.callEvent() && target === hit && citizen() === npc) {
            npc.getTraitNullable(CommandTrait::class.java)?.dispatch(player, hand)
        }
    }

    private fun restore(viewer: Player, actor: Player) {
        if (viewer.isOnline && actor.isVisibleByDefault) viewer.showEntity(ArcOriginPlugin.instance, actor)
    }

    override fun close() {
        val actor = native ?: return
        native = null
        active.remove(npcId, this)
        skin = null
        val hit = target
        target = null
        fun release(action: () -> Unit) {
            try { action() } catch (failure: Exception) {
                warn("ORIGIN_CHARMS phase=ACTOR_RESET_FAILED npc={}", npcId, failure)
            }
        }
        release { HandlerList.unregisterAll(this) }
        release { hit?.remove() }
        release(model::close)
        hidden.forEach { release { restore(it, actor) } }
        hidden.clear()
        release {
            // ARC drops the lease on NPC removal. The numeric ID can already belong to a replacement.
            if (diningRegistry()?.getById(npcId)?.uniqueId == uuid) {
                OriginNpcHolograms.setNameHiddenTemporarily(npcId, owner, false)
            }
        }
    }
}

/** Feet and grips are in world space. Only the body yaw uses Bukkit degrees. */
internal data class ScribePose(
    val feet: JobPoint,
    val yaw: Double,
    val look: JobPoint,
    val right: JobPoint? = null,
    val left: JobPoint? = null,
    val lean: Double = .0,
    val crouch: Double = .0,
    val stride: Double = .0,
)

/** A prop can ease in and out of the walking arm swing without a snap on the first free frame. */
internal fun scribeRestHand(pose: ScribePose, right: Boolean): JobPoint {
    val side = if (right) 1 else -1
    val step = side * sin(pose.stride)
    val yaw = Math.toRadians(pose.yaw)
    val z = .032 - .158 * step
    return pose.feet.offset(-side * cos(yaw) * .356 - sin(yaw) * z,
        .812 - pose.crouch + .067 * abs(step), -side * sin(yaw) * .356 + cos(yaw) * z)
}

/** The same rigid parts and hand contacts drive both the public scene and the offline preview. */
internal fun scribeActorFrame(npcId: Int, pose: ScribePose, skin: (() -> ItemStack)? = null): List<JobPart> = buildList {
    require(npcId == 399 || npcId == 402)
    val kaspar = npcId == 399
    val yaw = -Math.toRadians(pose.yaw)
    val forward = JobPoint(sin(yaw), .0, cos(yaw))
    val right = JobPoint(-cos(yaw), .0, sin(yaw))
    val stride = sin(pose.stride)
    val hip = .735 - pose.crouch + .024 * abs(stride)
    val lean = pose.lean
    fun local(side: Double, y: Double, z: Double) =
        pose.feet.offset(right.x * side + forward.x * z, y, right.z * side + forward.z * z)
    fun body(side: Double, up: Double, z: Double = .0) =
        local(side, hip + up * cos(lean) - z * sin(lean), up * sin(lean) + z * cos(lean))
    fun cloth(key: String, mat: Material, side: Double, up: Double, z: Double, w: Double, h: Double, d: Double) {
        add(JobPart(key, body(side, up, z), mat, w, h, d, yaw, pitch = lean))
    }

    val black = Material.BLACK_WOOL
    val gold = Material.GOLD_BLOCK
    val red = Material.RED_WOOL
    val green = Material.GREEN_CONCRETE
    val white = Material.WHITE_WOOL
    val pale = Material.SMOOTH_SANDSTONE
    val slate = Material.CYAN_TERRACOTTA
    val coat = if (kaspar) red else green
    val stripe = if (kaspar) gold else black
    val hand = if (kaspar) pale else Material.BLACK_TERRACOTTA

    cloth("coat", coat, .0, .373, .0, .494, .738, .253)
    cloth("belt", black, .0, .048, .0, .507, .082, .273)
    cloth("buckle", gold, .0, .049, .151, .099, .079, .037)
    if (kaspar) {
        cloth("tabard", pale, .0, .365, .134, .326, .541, .029)
        cloth("beard", Material.SNOW_BLOCK, .0, .595, .170, .322, .310, .096)
        cloth("beard-tip", white, .0, .419, .177, .192, .105, .078)
        cloth("stole", gold, .0, -.171, .143, .169, .387, .033)
        cloth("stole-inset", red, .0, -.165, .165, .075, .361, .022)
    } else {
        cloth("stripe", black, .0, .462, .0, .502, .110, .261)
        cloth("hem", black, .0, .236, .0, .501, .086, .260)
        cloth("collar", black, .0, .657, .0, .505, .098, .264)
        cloth("apron", slate, .0, .069, .138, .405, .406, .044)
        cloth("pocket", Material.GRAY_WOOL, .0, .047, .165, .235, .109, .022)
        cloth("lock", Material.OXIDIZED_COPPER, .187, .428, .176, .081, .626, .077)
        cloth("lock-tip", Material.PRISMARINE_BRICKS, .186, .135, .184, .067, .163, .075)
    }

    // Rotate the skull around the neck. A FIXED player head is a half-block cube.
    val neck = body(.0, .720)
    val gaze = pose.look - neck.offset(dy = .195)
    val lateral = -gaze.dot(right)
    val ahead = gaze.dot(forward)
    // Let the body lead a turn when the prop passes behind the head. Clamping atan2 at ±π snaps across the neck.
    val follow = (.85 + ahead / hypot(gaze.x, gaze.z).coerceAtLeast(.23)).coerceIn(.0, 1.0)
    val heading = yaw + atan2(lateral, ahead.coerceAtLeast(.12)).coerceIn(-1.27, 1.27) * follow
    val pitch = atan2(-gaze.y, hypot(gaze.x, gaze.z)).coerceIn(-.72, .98)
    val head = neck.offset(sin(heading) * sin(pitch) * .201, cos(pitch) * .201, cos(heading) * sin(pitch) * .201)
    add(JobPart("head", head, Material.PLAYER_HEAD, 1.0, yaw = heading, pitch = pitch, item = skin, fixed = true))

    for (side in intArrayOf(1, -1)) {
        val name = if (side == 1) "right" else "left"
        val step = side * stride
        val sole = .085 * maxOf(.0, side * cos(pose.stride)) * abs(stride)
        val boot = if (kaspar) .124 else .231
        val ankle = local(side * .123, sole + boot, .196 * step)
        val knee = local(side * .123, (sole + boot + hip) * .50, .098 * step + .50 * pose.crouch + sole)
        val thigh = local(side * .123, hip + .018, .0)
        fun leg(key: String, mat: Material, top: JobPoint, end: JobPoint, w: Double) {
            val v = top - end
            add(JobPart("$name-$key", top - v * .5, mat, w, sqrt(v.dot(v)) + .019, w, yaw,
                pitch = atan2(v.dot(forward), v.y)))
        }
        leg("thigh", if (kaspar) white else slate, thigh, knee, .239)
        leg("shin", if (kaspar) pale else white, knee, ankle, .231)
        add(JobPart("$name-boot", local(side * .123, sole + boot / 2, .196 * step + .020),
            if (kaspar) Material.WHITE_TERRACOTTA else Material.BROWN_TERRACOTTA, .241, boot, .278, yaw))
        if (!kaspar) {
            add(JobPart("$name-trim", local(side * .123, sole + .172, .196 * step + .020),
                white, .244, .042, .285, yaw))
            cloth("$name-strap", slate, side * .127, .464, .137, .050, .472, .022)
        }

        val shoulder = body(side * .357, .656)
        val rest = scribeRestHand(pose, side == 1)
        val grip = (if (side == 1) pose.right else pose.left) ?: rest
        // Two equal links fold down and out, even when both hands work on the same page.
        val reach = grip - shoulder
        val length2 = reach.dot(reach)
        val pole = right * (side * .66) - forward * .40 - JobPoint(.0, 1.0, .0)
        val bend = pole - reach * (pole.dot(reach) / length2.coerceAtLeast(.000001))
        val lift = grip - rest
        val flex = (.18 + 3.2 * sqrt(lift.dot(lift))).coerceAtMost(1.0)
        val offset = flex * sqrt(maxOf(.0004, .313 * .313 - length2 * .25) / (bend.dot(bend) + .16))
        val elbow = (grip - reach * .5).offset(bend.x * offset, bend.y * offset, bend.z * offset)
        fun link(key: String, mat: Material, top: JobPoint, end: JobPoint, w: Double, start: Double, stop: Double) {
            val v = top - end
            val length = sqrt(v.dot(v)).coerceAtLeast(.001)
            // Carry the sleeve's width along the shortest arc from a relaxed, forward-reaching arm.
            // A plain atan2(x,z) would spin the cuff by half a turn as the wrist passes under the elbow.
            val axis = v * (1.0 / length)
            val bisector = (axis - forward * .8).offset(dy = .6)
            val width = bisector * (axis.dot(right) / axis.dot(bisector).coerceAtLeast(.000001)) - right
            // Decompose the width, length and depth axes into JobPart's X-Y-X order.
            val sine = hypot(width.y, width.z)
            val base = if (sine < .000001) atan2(axis.z, axis.y) else atan2(width.y, -width.z)
            val pitch = if (sine < .000001) .0 else atan2(axis.x, width.y * axis.z - width.z * axis.y)
            add(JobPart("$name-$key", top - v * ((start + stop) * .5), mat, w, length * (stop - start),
                w, atan2(sine, width.x), pitch = pitch, basePitch = base))
        }
        link("sleeve", coat, shoulder, elbow, .225, -.255, 1.09)
        link("band", stripe, shoulder, elbow, .231, .158, if (kaspar) .309 else .53)
        link("cuff", stripe, shoulder, elbow, .237, .813, 1.077)
        link("forearm", if (kaspar) pale else green, elbow, grip, .195, -.110, .88)
        add(JobPart("$name-hand", grip, hand, .189, .180, .191, yaw))
    }
}
