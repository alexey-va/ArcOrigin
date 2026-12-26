package ru.arc.origin.scene

import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.trait.LookClose
import net.citizensnpcs.api.trait.trait.Equipment as CitizensEquipment
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Lidded
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.AbstractHorse
import org.bukkit.entity.Cat
import org.bukkit.entity.Entity
import org.bukkit.entity.Pose as BukkitPose
import org.bukkit.entity.Sittable
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import ru.arc.npc.NpcRouteRotation
import ru.arc.npc.npcRouteYaw
import ru.arc.npc.smoothNpcRotation
import ru.arc.origin.ArcOriginPlugin
import ru.arc.origin.Artisan
import ru.arc.origin.OriginArtisan
import ru.arc.origin.jobPoint
import ru.arc.origin.OriginJobScene
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays

/** Open only authored fence gates; leave them open so recovery never closes across a player. */
internal fun openOriginSceneStallGates(world: World, points: List<OriginScenePoint>): Boolean {
    val gates = points.map { point ->
        val at = point.inWorld(world)
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        val block = at.block
        val gate = block.blockData as? org.bukkit.block.data.type.Gate ?: return false
        block to gate
    }
    gates.forEach { (block, gate) -> if (!gate.isOpen) {
        gate.isOpen = true
        block.setBlockData(gate, true)
    } }
    return true
}

/** A failure retained by [OriginSceneResources] for an explicit cleanup retry. */
internal data class OriginSceneCleanupFailure(
    val resource: String,
    val id: String,
    val failure: Exception,
)

/**
 * Owns the temporary native resources used by one ambient scene cycle.
 *
 * The owner deliberately keeps the Citizens NPC object and the exact hand
 * snapshot rather than depending on an entity being spawned during cleanup.
 * Every resource is registered before its fallible mutation where the API
 * permits it, so a partial operation remains retryable instead of becoming a
 * leaked world side effect.
 */
internal class OriginSceneResources(
    private val smoothRotation: (NPC, Float, Float) -> NpcRouteRotation = ::smoothNpcRotation,
    createDisplays: () -> PaperPacketDisplays = { ArcOriginPlugin.instance.propDisplays() },
) {
    // Borrow the generation owner only when this cycle actually creates a visual prop.
    private val renderer by lazy(createDisplays)
    private data class RotationSnapshot(
        val actor: NPC,
        val entity: Entity,
        val world: World,
        val yaw: Float,
        val pitch: Float,
        var owner: NpcRouteRotation? = null,
    )

    private data class HandSnapshot(
        val id: Int,
        val npc: NPC,
        val original: ItemStack?,
    )

    private data class PoseSnapshot(
        val id: Int,
        val entity: Entity,
        val pose: BukkitPose,
        val fixedPose: Boolean,
        val sitting: Boolean?,
        val catLyingDown: Boolean?,
        val catHeadUp: Boolean?,
        val horseEatingGrass: Boolean?,
    )

    private data class HoldSnapshot(val entity: LivingEntity, val ai: Boolean, val collidable: Boolean, val gravity: Boolean)
    private val holds = linkedMapOf<Int, HoldSnapshot>()

    /** Keeps a leased animal still at a care point without moving or teleporting it. */
    fun hold(actor: NPC) {
        val entity = actor.entity as LivingEntity
        holds.putIfAbsent(actor.id, HoldSnapshot(entity, entity.hasAI(), entity.isCollidable, entity.hasGravity()))
        entity.setAI(false)
        entity.isCollidable = false
        entity.setGravity(false)
        entity.velocity = org.bukkit.util.Vector()
    }

    fun releaseHold(actor: NPC) = releaseHold(actor.id)

    private fun releaseHold(id: Int) {
        val snapshot = holds[id] ?: return
        if (snapshot.entity.isValid) {
            snapshot.entity.setAI(snapshot.ai)
            snapshot.entity.isCollidable = snapshot.collidable
            snapshot.entity.setGravity(snapshot.gravity)
        }
        holds.remove(id)
    }

    private val hands = linkedMapOf<Int, HandSnapshot>()
    private val poses = linkedMapOf<Int, PoseSnapshot>()
    private val containers = linkedSetOf<Location>()
    private val displays = linkedMapOf<String, PacketBlockDisplay>()
    private val items = linkedMapOf<String, PacketItemDisplay>()
    private val rotations = linkedMapOf<Int, RotationSnapshot>()
    private data class IdleLook(val trait: LookClose, val enabled: Boolean, val random: Boolean)
    private val lookClose = linkedMapOf<Int, IdleLook>()
    private val usingItems = linkedMapOf<Int, LivingEntity>()

    private var kitchen: OriginJobScene? = null
    private var artisan: OriginArtisan? = null

    fun borrow(actor: NPC, role: Artisan): OriginArtisan? {
        check(artisan == null)
        if (actor.id != role.id || actor.uniqueId != role.uuid || !actor.isSpawned) return null
        val at = actor.entity.location
        val model = OriginArtisan(actor.entity.world, renderer, role, at.jobPoint())
        artisan = model
        if (model.start()) return model
        releaseArtisan()
        return null
    }

    fun releaseArtisan() {
        artisan?.close()
        artisan = null
    }

    fun kitchen(world: World, frameTicks: Int): OriginJobScene =
        kitchen ?: OriginJobScene(renderer, world, frameTicks).also { kitchen = it }

    val displayCount: Int
        get() = displays.size + items.size + (kitchen?.parts?.size ?: 0) + (artisan?.displayCount ?: 0)

    /** Equips the scene item while preserving the first observed hand state. */
    fun equip(actor: NPC, material: Material) {
        equip(actor, ItemStack(material))
    }

    /** The same equipment lease also supports configured custom items. */
    fun equip(actor: NPC, item: ItemStack) {
        val actorId = actor.id
        val equipment = actor.getOrAddTrait(CitizensEquipment::class.java)
        if (actorId !in hands) {
            hands[actorId] = HandSnapshot(
                id = actorId,
                npc = actor,
                original = equipment.get(CitizensEquipment.EquipmentSlot.HAND)?.clone(),
            )
        }
        equipment.set(CitizensEquipment.EquipmentSlot.HAND, item.clone())
    }

    /** Owns the original facing for a seated gesture or workstation action. */
    fun face(actor: NPC, target: Location) {
        check(actor.isSpawned && actor.entity.world == target.world)
        facePoint(actor, target)
    }

    /** Conversation yaw is independent of mounted eye offsets and target-height compensation. */
    fun faceHorizontal(actor: NPC, target: Location, pitch: Float = 0f) {
        check(actor.isSpawned && actor.entity.world == target.world)
        val origin = actor.entity.location
        val yaw = npcRouteYaw(origin.x, origin.z, target.x, target.z)
        faceRotation(actor, yaw, pitch)
    }

    /** Absolute work point, measured from eyes, never from Citizens' feet-based target. */
    fun facePoint(actor: NPC, target: Location) {
        check(actor.isSpawned && actor.entity.world == target.world)
        captureFacing(actor)
        faceOriginScenePoint(actor, target, smoothRotation)?.let { owner ->
            rotations.getValue(actor.id).owner = owner
        }
    }

    /** The caller schedules this only while the scene is active. A later gesture or route wins. */
    fun followEyes(actor: NPC, partner: NPC): (() -> Boolean)? {
        if (!partner.isSpawned) return null
        val target = partner.entity
        return followEyes(actor, target) { partner.isSpawned && partner.entity === target }
    }

    fun followEyes(actor: NPC, target: LivingEntity): (() -> Boolean)? =
        followEyes(actor, target) { target.isValid && !target.isDead }

    private fun followEyes(actor: NPC, target: Entity, available: () -> Boolean): (() -> Boolean)? {
        if (!actor.isSpawned || !available() || actor.navigator.isNavigating) return null
        val source = actor.entity
        val world = source.world
        if (target.world != world) return null
        fun eyes(entity: Entity) = (entity as? LivingEntity)?.eyeLocation ?: entity.location
        var from = eyes(source)
        var to = eyes(target)
        captureFacing(actor)
        val snapshot = rotations.getValue(actor.id)
        var lease = faceOriginScenePoint(actor, to, smoothRotation) ?: return null
        snapshot.owner = lease
        return refresh@{
            if (rotations[actor.id] !== snapshot || snapshot.owner !== lease || !lease.isLatestOwner ||
                !actor.isSpawned || actor.entity !== source || !available() ||
                source.world != world || target.world != world || actor.navigator.isNavigating) return@refresh false
            val here = eyes(source)
            val there = eyes(target)
            if (here.distanceSquared(from) + there.distanceSquared(to) > 0.0001) {
                lease = faceOriginScenePoint(actor, there, smoothRotation) ?: return@refresh false
                snapshot.owner = lease
                from = here
                to = there
            }
            true
        }
    }

    private fun faceRotation(actor: NPC, yaw: Float, pitch: Float) {
        captureFacing(actor)
        rotations.getValue(actor.id).owner = smoothRotation(actor, yaw, pitch)
    }

    fun captureFacing(actor: NPC) {
        if (actor.id in rotations) return
        val entity = actor.entity
        rotations[actor.id] = RotationSnapshot(
            actor = actor,
            entity = entity,
            world = entity.world,
            yaw = (entity as? LivingEntity)?.bodyYaw ?: entity.yaw,
            pitch = entity.pitch,
        )
        if (actor.id !in lookClose && actor.hasTrait(LookClose::class.java)) {
            val trait = actor.getTraitNullable(LookClose::class.java)
            if (trait != null) {
                val idle = IdleLook(trait, trait.isEnabled, trait.isRandomLook)
                lookClose[actor.id] = idle
                // Citizens evaluates random looks even when nearby-player tracking is off.
                if (idle.random) trait.setRandomLook(false)
                trait.lookClose(false)
            }
        }
    }

    /** Starts the native eating/drinking pose without consuming an item or running its effects. */
    fun useItem(actor: NPC) {
        val entity = actor.entity as? LivingEntity ?: return
        if (actor.id !in usingItems && entity.hasActiveItem()) return
        usingItems[actor.id] = entity
        entity.startUsingItem(org.bukkit.inventory.EquipmentSlot.HAND)
    }

    /**
     * A bounded packet prop for short, small scenes. Durable/interactive meals
     * stay with their domain owner; this lease removes only its own props.
     * Model support lift must come from the configured model/context bounds.
     */
    fun item(
        key: String,
        location: Location,
        stack: ItemStack,
        scale: Float,
        supportLift: Float,
        interpolationTicks: Int = 4,
    ): PacketItemDisplay {
        require(scale.isFinite() && scale in 0.01f..4f)
        require(supportLift.isFinite())
        require(interpolationTicks in 0..59)
        val display = items[key]?.takeIf { it.isValid } ?: run {
            check(displayCount < 4) { "Small scene prop budget exceeded" }
            renderer.spawnItem(location, stack).also { items[key] = it }
        }
        display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.GROUND
        display.billboard = Display.Billboard.FIXED
        display.viewRange = 0.5f
        display.displayWidth = 2f
        display.displayHeight = 2f
        display.shadowRadius = 0f
        display.itemStack = stack
        display.teleportDuration = interpolationTicks
        display.teleport(location)
        display.interpolationDelay = 0
        display.interpolationDuration = interpolationTicks
        display.transformation = Transformation(
            Vector3f(0f, supportLift, 0f), AxisAngle4f(), Vector3f(scale, scale, scale), AxisAngle4f(),
        )
        return display
    }

    fun removeItem(key: String) {
        val item = items[key] ?: return
        if (item.isValid) item.remove()
        items.remove(key)
    }

    /** Creates or updates one ItemsAdder-backed portable prop under the scene display key. */
    fun updateItemDisplay(
        key: String,
        location: Location,
        stack: ItemStack,
        context: OriginSceneItemDisplayContext,
        scale: OriginSceneVector,
        interpolationTicks: Int,
    ): Boolean {
        scale.requirePositive("origin scene item display scale")
        scale.requireBounded("origin scene item display scale", 4.0)
        require(scale.x >= 0.01 && scale.y >= 0.01 && scale.z >= 0.01) {
            "origin scene item display scale values must be at least 0.01"
        }
        require(interpolationTicks in 0..59)
        require(!stack.type.isAir) { "origin scene item display $key cannot use AIR" }
        var created = false
        val display = items[key]?.takeIf { it.isValid }
            ?: run {
                items.remove(key)
                check(displayCount < 4) { "Small scene prop budget exceeded" }
                val spawned = renderer.spawnItem(location, stack)
                // Register before consumer mutation so failed setup is still owned for cleanup.
                items[key] = spawned
                created = true
                spawned
            }

        display.itemDisplayTransform = context.bukkitTransform()
        display.billboard = Display.Billboard.FIXED
        display.viewRange = 0.5f
        display.displayWidth = 2f
        display.displayHeight = 2f
        display.shadowRadius = 0f
        display.itemStack = stack.clone()
        display.interpolationDelay = -1
        display.interpolationDuration = interpolationTicks
        display.teleportDuration = interpolationTicks
        display.teleport(location)
        // Keep model-context placement separate from the level entity yaw in the location.
        display.transformation = Transformation(
            Vector3f(),
            AxisAngle4f(),
            Vector3f(scale.x.toFloat(), scale.y.toFloat(), scale.z.toFloat()),
            AxisAngle4f(),
        )
        return created
    }

    private fun OriginSceneItemDisplayContext.bukkitTransform(): ItemDisplay.ItemDisplayTransform = when (this) {
        OriginSceneItemDisplayContext.NONE -> ItemDisplay.ItemDisplayTransform.NONE
        OriginSceneItemDisplayContext.GROUND -> ItemDisplay.ItemDisplayTransform.GROUND
        OriginSceneItemDisplayContext.FIXED -> ItemDisplay.ItemDisplayTransform.FIXED
        OriginSceneItemDisplayContext.HEAD -> ItemDisplay.ItemDisplayTransform.HEAD
    }

    /** A small geometric workstation prop, with an explicit lower-corner anchor. */
    fun solid(key: String, location: Location, material: Material, scale: Vector3f): PacketBlockDisplay {
        require(material.isBlock && scale.x > 0 && scale.y > 0 && scale.z > 0)
        check(displays[key]?.isValid == true || displayCount < 4) { "Small scene prop budget exceeded" }
        val display = displays[key]?.takeIf { it.isValid }
            ?: renderer.spawnBlock(location, material.createBlockData()).also { displays[key] = it }
        display.block = material.createBlockData()
        display.viewRange = 0.5f
        display.displayWidth = 2f
        display.displayHeight = 2f
        display.teleportDuration = 4
        display.teleport(location)
        display.transformation = Transformation(Vector3f(), AxisAngle4f(), Vector3f(scale), AxisAngle4f())
        return display
    }

    /** Captures the original native pose once, then applies a configured pose. */
    fun setPose(actor: NPC, pose: OriginScenePose) {
        val entity = actor.entity
        capturePose(actor.id, entity)
        when (pose) {
            OriginScenePose.STAND -> clearMovementPose(entity)
            OriginScenePose.SIT -> {
                clearMovementPose(entity)
                (entity as? Sittable)?.setSitting(true) ?: entity.setPose(BukkitPose.SITTING, true)
            }
            OriginScenePose.CAT_LIE -> {
                require(entity is Cat) {
                    "origin scene CAT_LIE requires a Cat entity, got ${entity.type}"
                }
                clearMovementPose(entity)
                entity.setLyingDown(true)
            }
            OriginScenePose.HORSE_GRAZE -> {
                require(entity is AbstractHorse) {
                    "origin scene HORSE_GRAZE requires an AbstractHorse entity, got ${entity.type}"
                }
                clearMovementPose(entity)
                entity.setEatingGrass(true)
            }
        }
    }

    /** Clears movement-blocking pose state while retaining the original snapshot. */
    fun clearMovementPose(actor: NPC) {
        val entity = actor.entity
        capturePose(actor.id, entity)
        clearMovementPose(entity)
    }

    /**
     * Changes a block's lid state and owns an opening until it is explicitly
     * closed. A non-container is a contract violation, not a silent no-op.
     */
    fun setContainer(location: Location, open: Boolean) {
        val lidded = requireLidded(location)
        val ownedLocation = location.clone()
        if (open) {
            // Keep ownership before open(): failed opening must be retryable in
            // cleanup, even when the block state is only partially applied.
            containers += ownedLocation
            lidded.open()
        } else {
            lidded.close()
            containers.remove(ownedLocation)
        }
    }

    /**
     * Creates or updates one non-persistent display using the same transform
     * semantics as the scene runtime. The return value reports creation, not
     * whether the display was updated.
     */
    fun updateDisplay(
        key: String,
        world: World,
        resolved: OriginSceneResolvedProp,
        step: OriginSceneStep.BlockDisplay,
        rotationYDegrees: Float = step.rotationYDegrees,
    ): Boolean {
        val material = requireNotNull(Material.matchMaterial(step.material)?.takeIf(Material::isBlock)) {
            "origin scene display $key requires a block material: ${step.material}"
        }
        val location = Location(world, resolved.x, resolved.y, resolved.z)
        var created = false
        val display = displays[key]?.takeIf { it.isValid }
            ?: run {
                // An invalid old entity is no longer useful, but the key must
                // be replaced by the newly owned entity if spawning succeeds.
                displays.remove(key)
                val spawned = renderer.spawnBlock(location, material.createBlockData())
                displays[key] = spawned
                created = true
                spawned
            }

        display.block = material.createBlockData()
        display.teleport(location)
        display.interpolationDelay = -1
        display.interpolationDuration = step.interpolationTicks
        display.teleportDuration = step.interpolationTicks.coerceAtMost(59)
        display.transformation = if (step.rotationXDegrees != 0f) {
            OriginScenePropContract.poseTransform(step, rotationYDegrees = rotationYDegrees)
        } else {
            Transformation(
                Vector3f(resolved.translationX, resolved.translationY, resolved.translationZ),
                AxisAngle4f(Math.toRadians(rotationYDegrees.toDouble()).toFloat(), 0f, 1f, 0f),
                Vector3f(step.scale.x.toFloat(), step.scale.y.toFloat(), step.scale.z.toFloat()),
                AxisAngle4f(),
            )
        }
        return created
    }

    fun hasDisplay(key: String): Boolean = displays[key]?.isValid == true || items[key]?.isValid == true

    fun poseDisplay(part: OriginSceneStep.BlockDisplay, pose: OriginSceneStep.PropPose) {
        val display = checkNotNull(displays[part.key]?.takeIf { it.isValid }) { "Missing scene part ${part.key}" }
        display.interpolationDelay = 0
        display.interpolationDuration = pose.ticks
        display.transformation = OriginScenePropContract.poseTransform(part, pose)
    }

    /** Removes one owned display; a failed removal remains owned for cleanup. */
    fun removeDisplay(key: String): Boolean {
        val blockDisplay = displays[key]
        val itemDisplay = items[key]
        if (blockDisplay == null && itemDisplay == null) return false
        var failure: Exception? = null
        try {
            if (blockDisplay?.isValid == true) blockDisplay.remove()
            if (blockDisplay != null) displays.remove(key)
        } catch (problem: Exception) {
            failure = problem
        }
        try {
            if (itemDisplay?.isValid == true) itemDisplay.remove()
            if (itemDisplay != null) items.remove(key)
        } catch (problem: Exception) {
            val current = failure
            if (current == null) failure = problem else current.addSuppressed(problem)
        }
        failure?.let { throw it }
        return true
    }

    /**
     * Attempts every currently owned resource. Successful resources are
     * removed from ownership; failures stay registered for a later retry.
     */
    fun cleanup(): List<OriginSceneCleanupFailure> = cleanup(restoreFacing = true, returning = false)

    /** A route supplies its own final pose. Keep Citizens idle until that route releases the actor. */
    fun cleanupForReturn(restoreFacing: Boolean) = cleanup(restoreFacing, returning = true)

    private fun cleanup(restoreFacing: Boolean, returning: Boolean): List<OriginSceneCleanupFailure> {
        val failures = mutableListOf<OriginSceneCleanupFailure>()

        try {
            releaseArtisan()
        } catch (failure: Exception) {
            failures += OriginSceneCleanupFailure("display", "artisan", failure)
        }
        try {
            kitchen?.close()
            kitchen = null
        } catch (failure: Exception) {
            failures += OriginSceneCleanupFailure("display", "kitchen", failure)
        }

        holds.keys.toList().forEach { id ->
            try { releaseHold(id) } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("hold", id.toString(), failure)
            }
        }

        usingItems.toMap().forEach { (id, entity) ->
            try {
                if (entity.isValid) entity.clearActiveItem()
                usingItems.remove(id)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("using-item", id.toString(), failure)
            }
        }

        hands.values.toList().forEach { snapshot ->
            try {
                val equipment = snapshot.npc.getOrAddTrait(CitizensEquipment::class.java)
                equipment.set(
                    CitizensEquipment.EquipmentSlot.HAND,
                    snapshot.original?.clone(),
                )
                hands.remove(snapshot.id)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("hand", snapshot.id.toString(), failure)
            }
        }

        containers.toList().forEach { location ->
            try {
                requireLidded(location).close()
                containers.remove(location)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("container", location.toString(), failure)
            }
        }

        poses.values.toList().forEach { snapshot ->
            try {
                restorePose(snapshot)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("pose", snapshot.id.toString(), failure)
            }
        }

        displays.toMap().forEach { (key, display) ->
            try {
                if (display.isValid) display.remove()
                displays.remove(key)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("display", key, failure)
            }
        }

        items.toMap().forEach { (key, item) ->
            try {
                if (item.isValid) item.remove()
                items.remove(key)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("item", key, failure)
            }
        }
        rotations.toMap().forEach { (id, snapshot) ->
            try {
                val actor = snapshot.actor
                if (
                    restoreFacing && actor.isSpawned &&
                    actor.entity === snapshot.entity &&
                    actor.entity.world == snapshot.world &&
                    snapshot.owner?.isLatestOwner == true &&
                    !actor.navigator.isNavigating
                ) {
                    smoothRotation(actor, snapshot.yaw, snapshot.pitch)
                } else snapshot.owner?.close()
                rotations.remove(id)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("rotation", id.toString(), failure)
            }
        }
        if (!returning) failures += releaseIdleLook()
        return failures
    }

    fun releaseIdleLook(): List<OriginSceneCleanupFailure> {
        val failures = mutableListOf<OriginSceneCleanupFailure>()
        lookClose.toMap().forEach { (id, snapshot) ->
            try {
                if (snapshot.random) snapshot.trait.setRandomLook(true)
                snapshot.trait.lookClose(snapshot.enabled)
                lookClose.remove(id)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("look-close", id.toString(), failure)
            }
        }

        return failures
    }

    /** Restores pose snapshots after a return route has stopped moving actors. */
    fun restorePoses() {
        val failures = mutableListOf<OriginSceneCleanupFailure>()
        poses.values.forEach { snapshot ->
            try {
                restorePose(snapshot)
            } catch (failure: Exception) {
                failures += OriginSceneCleanupFailure("pose", snapshot.id.toString(), failure)
            }
        }
        if (failures.isNotEmpty()) {
            throw IllegalStateException("Origin scene pose restoration failed").apply {
                failures.forEach { addSuppressed(it.failure) }
            }
        }
    }

    private fun requireLidded(location: Location): Lidded =
        requireNotNull(location.block.state as? Lidded) {
            "origin scene resource at $location is not a lidded block"
        }

    private fun capturePose(id: Int, entity: Entity) {
        if (id in poses) return
        val cat = entity as? Cat
        val horse = entity as? AbstractHorse
        poses[id] = PoseSnapshot(
            id = id,
            entity = entity,
            pose = entity.pose,
            fixedPose = entity.hasFixedPose(),
            sitting = (entity as? Sittable)?.isSitting,
            catLyingDown = cat?.isLyingDown,
            catHeadUp = cat?.isHeadUp,
            horseEatingGrass = horse?.isEatingGrass,
        )
    }

    private fun clearMovementPose(entity: Entity) {
        entity.setPose(BukkitPose.STANDING, false)
        (entity as? Sittable)?.setSitting(false)
        (entity as? Cat)?.setLyingDown(false)
        (entity as? AbstractHorse)?.setEatingGrass(false)
    }

    private fun restorePose(snapshot: PoseSnapshot) {
        snapshot.entity.setPose(snapshot.pose, snapshot.fixedPose)
        snapshot.sitting?.let { (snapshot.entity as Sittable).setSitting(it) }
        val cat = snapshot.entity as? Cat
        snapshot.catLyingDown?.let { cat?.setLyingDown(it) }
        snapshot.catHeadUp?.let { cat?.setHeadUp(it) }
        snapshot.horseEatingGrass?.let { (snapshot.entity as AbstractHorse).setEatingGrass(it) }
    }
}

/** Caller owns the actor's lifecycle; the target is an absolute world point. */
internal fun faceOriginScenePoint(
    actor: NPC,
    target: Location,
    smoothRotation: (NPC, Float, Float) -> NpcRouteRotation = ::smoothNpcRotation,
): NpcRouteRotation? {
    check(actor.isSpawned && actor.entity.world == target.world)
    val eye = (actor.entity as? LivingEntity)?.eyeLocation ?: actor.entity.location
    val direction = target.toVector().subtract(eye.toVector())
    if (direction.lengthSquared() < 1e-8) return null
    val look = eye.clone().setDirection(direction)
    return smoothRotation(actor, look.yaw, look.pitch)
}
