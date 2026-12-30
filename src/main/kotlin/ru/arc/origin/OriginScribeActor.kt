package ru.arc.origin

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import io.papermc.paper.event.player.PlayerTrackEntityEvent
import net.citizensnpcs.api.event.NPCLeftClickEvent
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.trait.CommandTrait
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.Villager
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
import ru.arc.origin.scene.OriginAmbientScenesModule
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.SpatialReach
import java.util.UUID
import ru.arc.origin.OriginScribeCast.Companion.active

/** One exclusive work pose. The persistent body and its target outlive any number of these leases. */
internal class OriginScribeActor(
    private val world: World, private val displays: PaperPacketDisplays, private val frame: Int, private val npcId: Int,
    private val uuid: UUID, val home: JobPoint,
) : AutoCloseable {
    private var body: OriginScribeBody? = null
    val displayCount get() = body?.displayCount ?: 0
    val audienceAt: ((JobPoint) -> PacketDisplayAudienceGroup)? = if (Artisan.byId(npcId) == null) null else { _ ->
        checkNotNull(body).group()
    }

    fun start(): Boolean {
        if (world.name != GUILD_WORLD || OriginScribeCast.identities[npcId] != uuid) return false
        val current = active[npcId] ?: OriginScribeBody(
            world, displays, frame, npcId, uuid, OriginSpawnModule.scribes != null,
        ).takeIf { it.mount(home, world.players) } ?: return false
        if (!current.begin(this, world, displays)) return false
        body = current
        return true
    }

    fun show(pose: ScribePose) = body?.work(this, pose) == true

    fun propPose(key: String) = if (key == "hammer") body?.poses?.part(key) else null

    override fun close() {
        val current = body ?: return
        body = null
        current.release(this)
    }

    companion object {
        fun feetOf(npcId: Int, entity: Entity): JobPoint? = active[npcId]?.feetOf(entity)
        fun irisFeet(entity: Entity) = feetOf(OriginMaster.IRIS.npcId, entity)

        fun swing(npc: NPC) {
            val actor = npc.entity as? LivingEntity ?: return
            actor.swingMainHand()
            swing(npc.id, actor, 3)
        }

        fun swing(id: Int, actor: LivingEntity, contact: Long, target: JobPoint? = null) {
            active[id]?.swing(actor, contact, target)
        }
    }
}

// Permanent service prompts belong to ARC. A working pose must not detach the name from the prompt.
private val serviceActors = buildMap {
    OriginMaster.entries.forEach { put(it.npcId, it.uuid) }
    for (role in listOf(Artisan.EDGAR, Artisan.REMI)) put(role.id, role.uuid)
}

/** Citizens keeps position, equipment, identity and commands. Only its presentation is replaced. */
internal class OriginScribeBody(
    private val world: World, private val displays: PaperPacketDisplays, frame: Int, private val npcId: Int,
    private val uuid: UUID, val resident: Boolean,
) : Listener, AutoCloseable {
    private val hidden = mutableSetOf<Player>()
    private val repairClicks = mutableMapOf<UUID, Int>()
    private val artisan = Artisan.byId(npcId)
    private val bank = artisan?.bankActor == true
    private val guest = bank && artisan != Artisan.NINA
    private var backstage = false
    private var audience: PacketDisplayAudienceGroup? = null
    private val scale = scribeScale(npcId)
    private fun visibleTo(viewer: Player) = viewer in hidden && tracking?.admitted(viewer) != false
    // Work props are shared by both audiences. Only the body switches to its outlined copy.
    fun group() = audience ?: displays.createAudienceGroup(::visibleTo).also { audience = it }
    private var plain: PacketDisplayAudienceGroup? = null
    val poses = if (artisan == Artisan.DORAN || artisan == Artisan.EDGAR || artisan?.headwear != null)
        OriginFigurePoses(displays) else null
    private val delivery = if (bank) OriginBankDelivery(frame) else null
    private val outline = OriginFigureOutline(displays, world, frame, artisan == Artisan.GUIDE, poses != null,
        delivery?.pose, ::visibleTo)
    private val model = OriginJobScene(displays, world, frame, displayRange = 32f / 64f,
        localPose = delivery?.pose, poseAt = poses?.let { it::part }, audienceAt = {
            plain ?: displays.createAudienceGroup { visibleTo(it) && it !in outline }.also { plain = it }
        })
    private val wall = if (resident && artisan == Artisan.NINA) OriginBankWallDisplay(displays, world, frame, ::group) else null
    private val benches = if (resident && guest) OriginBankBenchDisplay(npcId, displays, world, frame, ::visibleTo) else null
    private val bankSpeech = if (resident && bank) OriginBankSpeech(npcId, displays, world, ::group) else null
    val displayCount get() = model.parts.size + outline.displayCount + (wall?.displayCount ?: 0) +
        (benches?.displayCount ?: 0) + (bankSpeech?.displayCount ?: 0) +
        (motion.guide?.displayCount ?: 0)
    private var native: LivingEntity? = null
    private val villager = artisan?.villager == true
    private val hat by lazy(LazyThreadSafetyMode.NONE) { artisan?.headwear?.resolve() }
    private var tracking: OriginScribeTracking? = null
    private var target: Interaction? = null
    private var skin: (() -> ItemStack)? = null
    private lateinit var feet: JobPoint
    private var work: OriginScribeActor? = null
    private val owner = "origin-scribe-$npcId"
    private val hideNameAtWork = serviceActors[npcId] != uuid
    private val motion = OriginScribeFollow(npcId, ::visibleTo)
    private var lastPose: ScribePose? = null
    private var figure = emptyList<JobPart>()
    private var transition: ScribePose? = null
    private var blend = 0

    fun feetOf(entity: Entity) = feet.takeIf { native === entity && target?.isValid == true }

    val snowEntity get() = native

    fun replaces(viewer: Player, actor: LivingEntity) =
        native === actor && viewer in hidden && tracking?.admitted(viewer) != false

    /** The native citizen is hidden with hideEntity or concealed only on the wire. */
    fun snowFigure(hit: Interaction, viewer: Player? = null): List<JobPart>? {
        if (target !== hit || !hit.isValid || hidden.isEmpty()) return null
        val actor = native ?: return null
        if (actor.isDead || citizen()?.entity !== actor) return null
        if (viewer != null) {
            if (viewer.world !== world || !viewer.canSee(hit) || !replaces(viewer, actor)) return null
            if (tracking != null && (!viewer.seesActor(actor) || !actor.isTrackedBy(viewer))) return null
        } else if (hidden.none { tracking?.admitted(it) != false }) return null
        return figure
    }

    private fun citizen(): NPC? {
        if (world.name != GUILD_WORLD || OriginScribeCast.identities[npcId] != uuid) return null
        val npc = diningRegistry()?.getById(npcId) ?: return null
        if (npc.id != npcId || npc.uniqueId != uuid || !npc.isSpawned) return null
        val body = npc.entity as? LivingEntity ?: return null
        if (villager && body !is Villager || !villager && body !is Player) return null
        // Citizens transforms the UUID version nibble for its PLAYER entity.
        return npc.takeIf { body.uniqueId == npc.minecraftUniqueId && body.isValid && body.world.uid == world.uid &&
            body.isVisibleByDefault && !body.isInvisible }
    }

    fun mount(home: JobPoint, players: List<Player>): Boolean = guarded {
        val actor = citizen()?.entity as? LivingEntity ?: return@guarded false
        if (npcId in active || !actor.location.jobPoint().near(home, .30)) return@guarded false
        feet = home
        val viewers = players.filter { !it.hasMetadata("NPC") && withinStage(it) }
        if (!resident && artisan == null && viewers.any { !it.seesActor(actor) }) return@guarded false
        if (viewers.none { it.seesActor(actor) }) return@guarded false
        if (actor is Player) {
            if (!actor.playerProfile.hasTextures()) return@guarded false
            skin = actorHead(actor)
        }
        native = actor
        if (bank || artisan?.greetsVisitors == true || resident && artisan == Artisan.EDGAR) {
            if (!Bukkit.getPluginManager().isPluginEnabled("packetevents")) return@guarded false
            tracking = OriginScribeTracking(actor.entityId)
        }
        active[npcId] = this
        target = world.spawn(home.inWorld(world), Interaction::class.java) {
            it.isPersistent = false
            it.isInvulnerable = true
            it.isVisibleByDefault = false
            it.setGravity(false)
            it.isResponsive = true
            it.interactionWidth = (.73 * scale).toFloat()
            it.interactionHeight = (1.86 * scale).toFloat()
        }
        Bukkit.getPluginManager().registerEvents(this, ArcOriginPlugin.instance)
        viewers.forEach { if (it.seesActor(actor)) hide(it, actor) }
        if (resident && (bank || artisan?.greetsVisitors == true)) {
            // The profile, clothing and real hand items must appear in the very first display frame.
            val pose = motion.sample(actor, false, false, hidden) ?: return@guarded false
            return@guarded render(pose, carry = true).also { if (it) showWallGuest() }
        }
        val eye = actor.eyeLocation
        render(ScribePose(home, actor.location.yaw.toDouble(), eye.add(eye.direction).jobPoint()))
    }

    fun begin(scene: OriginScribeActor, at: World, renderer: PaperPacketDisplays): Boolean {
        if (world !== at || renderer !== displays || work != null && work !== scene) return false
        if (resident && native?.location?.jobPoint()?.near(scene.home, .30) != true) return false
        return guarded {
            val actor = native ?: return@guarded false
            if (citizen()?.entity !== actor || target?.isValid != true ||
                !actor.location.jobPoint().near(scene.home, .30)) return@guarded false
            if (work == null) {
                work = scene
                motion.guide?.close()
                if (resident) transition()
                if (hideNameAtWork) OriginNpcHolograms.setNameHiddenTemporarily(npcId, owner, true)
            }
            true
        }
    }

    fun work(scene: OriginScribeActor, pose: ScribePose): Boolean {
        if (work !== scene) return false
        return guarded {
            val actor = native ?: return@guarded false
            if (actor !== citizen()?.entity || !actor.location.jobPoint().near(scene.home, .30) ||
                !pose.feet.near(scene.home, 3.2)) return@guarded false
            if (!resident && artisan != null) world.players.forEach(::reconcile)
            render(pose)
        }
    }

    fun release(scene: OriginScribeActor) {
        if (work !== scene) return
        if (!resident || hidden.isEmpty()) return close()
        work = null
        transition()
        motion.reset()
        restoreName()
    }

    private fun transition() {
        transition = lastPose
        blend = 0
    }

    fun swing(actor: LivingEntity, contact: Long, target: JobPoint?) {
        if (actor === native && work == null) motion.swing(contact, target)
    }

    fun update(currentWorld: World, viewers: List<Player>?, greetings: DeskGreetingSettings) = guarded {
        if (currentWorld !== world || target?.isValid != true) return@guarded false
        if (viewers != null) {
            viewers.forEach(::reconcile)
            if (hidden.isEmpty() && work == null) return@guarded false
        }
        if (work != null) return@guarded true
        val actor = native ?: return@guarded false
        if (actor !== citizen()?.entity) return@guarded false
        showWallGuest()
        val next = motion.sample(actor, viewers != null, transition != null, hidden, greetings)
        motion.guide?.show(displays, feet, world, greetings.guide)
        if (next != null && !render(next, carry = true)) return@guarded false
        if (next == null) delivery?.settle(Bukkit.getCurrentTick())?.let(::displayFrame)
        if (!backstage) bankSpeech?.tick(OriginAmbientScenesModule.bankLine(npcId), Bukkit.getCurrentTick())
        true
    }

    private fun showWallGuest() {
        wall?.show(OriginAmbientScenesModule.bankWallGuest(), Bukkit.getCurrentTick(), hidden)
    }

    private fun render(nextPose: ScribePose, carry: Boolean = false): Boolean {
        val hit = target ?: return false
        if (!hit.isValid) return false
        val pose = transition?.let { from ->
            // The same keyed parts interpolate on the client. Never stretch a figure over a teleport.
            if (++blend >= 3 || !from.feet.near(nextPose.feet, 3.2)) {
                transition = null
                nextPose
            } else blendScribePose(from, nextPose, blend / 3.0)
        } ?: nextPose
        val visitor = motion.bankVisitor
        benches?.show(OriginAmbientScenesModule.bankStage(), visitor, skin)
        val offstage = guest && visitor == null
        if (backstage != offstage) {
            backstage = offstage
            for (viewer in hidden) {
                if (offstage) viewer.hideEntity(ArcOriginPlugin.instance, hit)
                else viewer.showEntity(ArcOriginPlugin.instance, hit)
            }
        }
        if (offstage) {
            // The seated copy now owns this place. Clear the route figure and its hitbox together.
            bankSpeech?.close()
            delivery?.clear()
            if (figure.isNotEmpty()) {
                model.show(emptyList())
                outline.show(emptyList())
            }
            figure = emptyList()
            feet = pose.feet
            lastPose = null
            return true
        }
        val sourceFigure = scribeActorFrame(npcId, pose, skin, bankVisitor = visitor).scaledFigure(pose.feet, scale)
        val skull = sourceFigure.first { it.key == "head" }
        val head = skull.at
        val next = pose.feet.offset((head.x - pose.feet.x) * .38, .0, (head.z - pose.feet.z) * .38)
        val at = next.inWorld(world)
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) ||
            (!hit.location.jobPoint().near(next, .001) && !hit.teleport(at))) return false
        val top = (head.y - pose.feet.y + (if (villager) .30 else .24) * scale).toFloat()
        if (hit.interactionHeight != top) hit.interactionHeight = top
        feet = pose.feet
        lastPose = pose
        val worn = hat?.let { artisan?.headwear?.on(skull, it) }
        val held = if (carry) motion.held(pose).scaledFigure(pose.feet, scale) else emptyList()
        // Keep authored geometry for snow hits, the reach check and speech. Pack only the visible copy.
        figure = sourceFigure
        bankSpeech?.follow(sourceFigure, held, pose.feet)
        val parts = if (bank) OriginBankModels.actor(npcId, visitor, sourceFigure) else sourceFigure
        val frame = if (worn == null && held.isEmpty()) parts else buildList {
            addAll(parts)
            if (worn != null) add(worn)
            addAll(if (bank) OriginBankModels.held(held) else held)
        }
        if (delivery == null || delivery.submit(Bukkit.getCurrentTick(), feet, frame, feet.nearViewer(hidden, 12.0))) {
            displayFrame(frame)
        }
        return true
    }

    private fun displayFrame(frame: List<JobPart>) {
        model.show(frame)
        outline.show(frame)
    }

    private inline fun guarded(action: () -> Boolean): Boolean {
        val ok = try { action() } catch (failure: Exception) {
            warn("ORIGIN_CHARMS phase=ACTOR_STOPPED npc={}", npcId, failure)
            false
        }
        if (!ok) close()
        return ok
    }

    // Bukkit exposes distinct Player and Entity overloads. Keep player visibility checks on the original path.
    private fun Player.seesActor(actor: LivingEntity) = if (actor is Player) canSee(actor) else canSee(actor)

    private fun withinStage(viewer: Player): Boolean {
        if (bank && !OriginAmbientScenesModule.bankVisible(npcId, uuid, viewer.y)) return false
        if (!resident && artisan == null) return true
        val range = when {
            bank && OriginAmbientScenesModule.bankStage()?.seats != null -> OriginScribeCast.BANK_RANGE
            resident && viewer in hidden -> OriginScribeCast.EXIT_RANGE
            else -> OriginScribeCast.RANGE
        }
        return viewer.location.jobPoint().near(feet, range)
    }

    private fun hide(viewer: Player, actor: LivingEntity) {
        if (viewer in hidden) return
        outline.bind(viewer, actor)
        if (tracking?.set(viewer, actor, true) != false) {
            hidden.add(viewer)
            benches?.enter(viewer)
            if (tracking == null) viewer.hideEntity(ArcOriginPlugin.instance, actor)
            if (!backstage) target?.let { viewer.showEntity(ArcOriginPlugin.instance, it) }
        } else outline.remove(viewer)
    }

    private fun reconcile(viewer: Player) {
        val actor = native ?: return
        if (viewer.hasMetadata("NPC")) return
        if (viewer.world.uid != world.uid || !withinStage(viewer) || tracking != null && !viewer.seesActor(actor)) {
            if (hidden.remove(viewer)) {
                benches?.leave(viewer)
                target?.let { viewer.hideEntity(ArcOriginPlugin.instance, it) }
                try { restore(viewer, actor) } finally { outline.remove(viewer) }
            }
        } else if (viewer !in hidden) {
            if (viewer.seesActor(actor)) hide(viewer, actor) else if (!resident && artisan == null) close()
        } else if (tracking?.selected(viewer) == false) {
            target?.let { viewer.hideEntity(ArcOriginPlugin.instance, it) }
            hidden.remove(viewer)
            benches?.leave(viewer)
            outline.remove(viewer)
            if (viewer.seesActor(actor)) hide(viewer, actor)
        } else {
            outline.update(viewer)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) = reconcile(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onWorld(event: PlayerChangedWorldEvent) = reconcile(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        hidden.remove(event.player)
        benches?.leave(event.player)
        motion.guide?.forget(event.player)
        outline.remove(event.player)
        repairClicks.remove(event.player.uniqueId)
        tracking?.forget(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTrack(event: PlayerTrackEntityEvent) {
        if (event.entity !== native || event.player !in hidden || tracking == null) return
        // Pairing can replace the entity without changing the viewer, e.g. after a chunk resend.
        val viewer = event.player
        val actor = native ?: return
        tracking?.pairing(viewer)
        OriginSpawnModule.scribes?.afterPairing {
            if (actor === native && viewer in hidden && actor.isTrackedBy(viewer)) tracking?.set(viewer, actor, true)
        }
    }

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
        if (OriginPortalsModule.snowInput(player.uniqueId)) return
        val hit = target ?: return
        if (backstage || !hit.isValid || player !in hidden || !player.isOnline || player.isDead ||
            player.world.uid != world.uid || player.gameMode == GameMode.SPECTATOR || !player.canSee(hit)) return
        val actor = native ?: return
        val npc = citizen()?.takeIf { it.entity === actor } ?: return
        if (tracking != null && (!player.seesActor(actor) || !actor.isTrackedBy(player))) return
        val eye = player.eyeLocation
        val ray = eye.direction
        val reach = SpatialReach.NativeInteraction.distance(player).coerceAtMost(4.5)
        val contact = hit.boundingBox.expand(.08).rayTrace(eye.toVector(), ray, reach) ?: return
        val distance = eye.toVector().distance(contact.hitPosition)
        if (world.rayTraceBlocks(eye, ray, distance, FluidCollisionMode.NEVER, true) != null) return
        if (motion.waving) transition()
        motion.pause()
        motion.guide?.dismiss(player)
        val event = if (hand == CommandTrait.Hand.RIGHT) NPCRightClickEvent(npc, player) else NPCLeftClickEvent(npc, player)
        // Citizens' EventListen dispatches the trait separately, after consumers have had a chance to cancel.
        // A service click can synchronously close the borrowed actor. Still dispatch the command
        // for the original, visible citizen if the handler accepted it and did not replace the NPC.
        val entity = npc.entity
        if (event.callEvent() && citizen() === npc && npc.entity === entity &&
            (target === hit || (target == null && npcId !in active && player.canSee(entity)))) {
            if (artisan == Artisan.DORAN && hand == CommandTrait.Hand.RIGHT) {
                // Match the native forge listener's two-tick limit only after Citizens accepts the click.
                val tick = Bukkit.getCurrentTick()
                val previous = repairClicks[player.uniqueId]
                if (previous != null && tick - previous in 0..1) return
                repairClicks[player.uniqueId] = tick
                // Citizens received the click above. Denizen listens for a Bukkit click on the real
                // NPC, which this Interaction replaces. Use the same task without firing a second click.
                openDoranRepair(player, npc)
            } else npc.getTraitNullable(CommandTrait::class.java)?.dispatch(player, hand)
        }
    }

    private fun restoreName() {
        if (hideNameAtWork && diningRegistry()?.getById(npcId)?.uniqueId == uuid) {
            OriginNpcHolograms.setNameHiddenTemporarily(npcId, owner, false)
        }
    }

    private fun restore(viewer: Player, actor: LivingEntity) {
        if (tracking != null) tracking?.set(viewer, actor, false)
        else if (viewer.isOnline && actor.isVisibleByDefault) viewer.showEntity(ArcOriginPlugin.instance, actor)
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
        release { motion.guide?.close() }
        release { bankSpeech?.close() }
        release { wall?.close() }
        release { benches?.close() }
        release { plain?.close() }
        plain = null
        release { audience?.close() }
        audience = null
        hidden.forEach { release { restore(it, actor) } }
        hidden.clear()
        release(outline::close)
        release { tracking?.close() }
        tracking = null
        if (work != null) release {
            restoreName()
        }
        work = null
    }
}
