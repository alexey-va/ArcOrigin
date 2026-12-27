package ru.arc.origin

import org.bukkit.Color
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal data class OriginWaiterStationsLayout(
    val prep: OriginDiningPoint, val sink: OriginDiningPoint, val rack: OriginDiningPoint,
    val standHeight: Double = 0.0,
    val cook: OriginDiningPoint? = null,
) {
    fun surface(point: OriginDiningPoint) = point.copy(y = point.y + standHeight)
}
internal data class OriginWaiterStationChoice(
    val id: String, val point: OriginDiningPoint, val material: Material, val next: Boolean,
    val dishId: String? = null, val emptyPlate: Boolean = false, val action: String? = id,
)
internal data class OriginWaiterStationHit(val requestId: UUID, val action: String, val stepIndex: Int)
/** Surface-local positions are shared by the renderer, hit test and source preview. */
internal fun waiterStationPoint(anchor: OriginDiningPoint, index: Int, count: Int): OriginDiningPoint {
    val side = (index - (count - 1) / 2.0) * 0.5
    val yaw = Math.toRadians(anchor.yaw.toDouble())
    return anchor.copy(x = anchor.x + cos(yaw) * side, y = anchor.y + 0.015, z = anchor.z + sin(yaw) * side)
}

internal fun waiterStationRayDistance(eyeX: Double, eyeY: Double, eyeZ: Double, dx: Double, dy: Double, dz: Double,
    point: OriginDiningPoint, range: Double, compact: Boolean = false): Double? {
    val yaw = Math.toRadians(point.yaw.toDouble())
    val x = eyeX - point.x
    val z = eyeZ - point.z
    val eye = Vector(x * cos(yaw) + z * sin(yaw), eyeY - point.y, -x * sin(yaw) + z * cos(yaw))
    val direction = Vector(dx * cos(yaw) + dz * sin(yaw), dy, -dx * sin(yaw) + dz * cos(yaw))
    // The prop's visible edge and the counter immediately below it accept the same click.
    return waiterStationBounds(compact).rayTrace(eye, direction, range)?.hitPosition?.distance(eye)
}

private fun waiterStationBounds(compact: Boolean): BoundingBox {
    val radius = if (compact) 0.225 else 0.36
    return BoundingBox(-radius, -0.03, -radius, radius, if (compact) 0.16 else 0.35, radius)
}

/** A native hitbox carries the input. The original rotated ray test selects and validates the action. */
internal fun waiterStationInputBox(point: OriginDiningPoint, compact: Boolean): OriginWorkshopAabb {
    val bounds = waiterStationBounds(compact)
    val yaw = Math.toRadians(point.yaw.toDouble())
    val radius = bounds.maxX * (abs(cos(yaw)) + abs(sin(yaw)))
    return OriginWorkshopAabb(point.x - radius, point.y + bounds.minY, point.z - radius,
        point.x + radius, point.y + bounds.maxY, point.z + radius)
}

internal fun waiterStationChoices(config: OriginWaiterConfig, venue: OriginWaiterVenue, job: OriginWaiterJob): List<OriginWaiterStationChoice> {
    val layout = config.stations[venue.id] ?: return emptyList()
    return when (job.stage) {
        OriginWaiterStage.ASSEMBLE -> job.recipe.distinct().mapIndexedNotNull { index, ingredient ->
            if (ingredient !in job.assemblyOrder.drop(job.assembled)) null else OriginWaiterStationChoice("ingredient:$ingredient",
                waiterStationIngredientPoint(layout, index, job.recipe.distinct().size),
                config.ingredients[ingredient] ?: Material.BOWL, ingredient in job.nextIngredients())
        }
        OriginWaiterStage.PICKUP -> listOf(OriginWaiterStationChoice("pickup",
            waiterStationPickupPoint(layout, job.family == OriginWaiterFamily.ASSEMBLED), Material.BOWL, true, job.dish.id))
        OriginWaiterStage.REWORK -> listOf(OriginWaiterStationChoice("remake", layout.surface(layout.prep), Material.BOWL, true))
        OriginWaiterStage.RETURN_DISHES, OriginWaiterStage.WASH -> buildList {
            val action = job.washing.getOrNull(job.washed) ?: return@buildList
            // The rack centre belongs to the clean stack; every tool has the same free sink-side dock.
            val point = waiterStationPoint(layout.surface(layout.sink), 2, 3)
            add(OriginWaiterStationChoice("wash:${action.name}", point, when (action) {
                OriginWaiterWash.SCRAPE -> Material.WOODEN_SHOVEL
                OriginWaiterWash.SOAK -> Material.LIGHT_BLUE_DYE
                OriginWaiterWash.SOAP -> Material.SLIME_BALL
                OriginWaiterWash.RINSE -> Material.WATER_BUCKET
                OriginWaiterWash.DRY -> Material.PAPER
            }, true))
            if (job.stage == OriginWaiterStage.WASH) add(OriginWaiterStationChoice("plate",
                waiterStationPoint(layout.surface(layout.sink), 0, 2).let { it.copy(y = it.y - 0.015) },
                Material.BOWL, false, job.dish.id, true, action = "wash:${action.name}"))
        }
        OriginWaiterStage.PAYOUT -> listOf(OriginWaiterStationChoice("clean-plate", layout.surface(layout.rack),
            Material.BOWL, false, job.dish.id, true, action = null))
        else -> emptyList()
    }
}

private const val STATION_VIEW_RANGE = 0.4f

/** Station work is physical; each worker owns the controls and guidance for their own order. */
internal class OriginWaiterStations(
    private val createOwner: () -> PaperPacketDisplays = { PaperPacketDisplays(ArcOriginPlugin.instance, "dining-waiter-stations") },
) : AutoCloseable {
    private class Prop(var choice: OriginWaiterStationChoice, val display: PacketItemDisplay) {
        var shared = false
        var highlight: PacketItemDisplay? = null

        fun remove() {
            highlight?.remove()
            display.remove()
        }
    }
    private data class Action(val job: OriginWaiterJob, val action: String, val layout: OriginWaiterStationsLayout,
        val startedAt: Long, val durationMillis: Long, val plateStart: OriginDiningPoint,
        val toolStart: OriginDiningPoint, val ingredientStart: OriginDiningPoint?, val stackHeight: Double,
        val label: String)
    private data class Cooking(val job: OriginWaiterJob, val layout: OriginWaiterStationsLayout,
        val preparationMillis: Long, val label: String, val readyLabel: String,
        val item: (OriginWaiterStationChoice) -> ItemStack?)
    private class FoodModel {
        val blocks = mutableMapOf<String, PacketBlockDisplay>()
        var frame: WaiterFoodPose? = null
        var shared = false
        var highlighted = false
        fun remove() = blocks.values.forEach { it.remove() }
    }

    private data class Scene(var requestId: UUID, var stepIndex: Int, val worker: Player,
        val audience: PacketDisplayAudienceGroup, val rackAudience: PacketDisplayAudienceGroup,
        var station: OriginDiningPoint? = null, var rack: OriginDiningPoint? = null,
        val props: MutableMap<String, Prop> = linkedMapOf(), var action: Action? = null,
        var cooking: Cooking? = null, var label: PacketTextDisplay? = null,
        var labelText: String? = null, var pot: PacketBlockDisplay? = null,
        var lastEffectAt: Long = Long.MIN_VALUE,
        val food: MutableMap<String, FoodModel> = mutableMapOf(),
        var ingredients: List<OriginWaiterStationChoice> = emptyList())
    private var owner: PaperPacketDisplays? = null
    private var controls: OriginJobControls? = null
    private val scenes = mutableMapOf<UUID, Scene>()
    private fun renderer() = owner ?: createOwner().also { owner = it }
    private fun key(choice: OriginWaiterStationChoice) = if (choice.id in setOf("pickup", "plate", "assembly-plate")) "dish" else choice.id

    // A worker keeps their own counter. Spectators see one visible order per counter, preferring
    // work in motion. The clean stack stays on its own rack after the worker changes stations.
    private fun visibleTo(worker: Player, viewer: Player, onRack: Boolean = false): Boolean {
        if (!viewer.canSee(worker)) return false
        if (worker.uniqueId == viewer.uniqueId) return true
        val scene = scenes[worker.uniqueId] ?: return false
        fun Scene.point() = if (onRack) rack else station
        val point = scene.point() ?: return false
        if (scenes[viewer.uniqueId]?.point() == point) return false
        return scenes.values.asSequence().filter { candidate ->
            candidate.point() == point && candidate.worker.isOnline && viewer.canSee(candidate.worker) &&
                (onRack || candidate.props["dish"]?.shared == true || candidate.cooking != null)
        }.minByOrNull { if (!onRack && it.action != null) 0 else 1 } === scene
    }

    fun show(player: Player, requestId: UUID, choices: List<OriginWaiterStationChoice>, layout: OriginWaiterStationsLayout?,
        stepIndex: Int, job: OriginWaiterJob? = null, now: Long = 0L, preparationMillis: Long = 6_000L,
        cookingLabel: String = "", readyLabel: String = "", item: (OriginWaiterStationChoice) -> ItemStack?) {
        try {
            val scene = scenes.getOrPut(player.uniqueId) {
                Scene(requestId, stepIndex, player, renderer().createAudienceGroup { visibleTo(player, it) },
                    renderer().createAudienceGroup { visibleTo(player, it, onRack = true) })
            }
            val action = scene.action
            // Guide refreshes must not reset or replace an in-flight workpiece before its domain commit.
            if (action != null && action.job.id == requestId && job != null &&
                action.job.stage == job.stage && action.job.assembled == job.assembled && action.job.washed == job.washed) return
            if (action != null) finishAction(player, scene)
            if (scene.requestId != requestId) clearTransient(scene)
            scene.requestId = requestId
            scene.stepIndex = stepIndex
            val cooking = job != null && layout != null && job.stage == OriginWaiterStage.PICKUP &&
                job.family != OriginWaiterFamily.ASSEMBLED
            scene.station = when {
                layout == null || job?.stage == OriginWaiterStage.PAYOUT -> null
                cooking -> layout.cook ?: layout.prep
                job?.stage == OriginWaiterStage.WASH || job?.stage == OriginWaiterStage.RETURN_DISHES -> layout.sink
                choices.isNotEmpty() -> layout.prep
                else -> null
            }
            val desired = choices.toMutableList()
            if (job?.stage == OriginWaiterStage.ASSEMBLE && layout != null) desired += OriginWaiterStationChoice(
                "assembly-plate", waiterStationPlatePoint(layout), Material.BOWL, false, job.dish.id, true, null)
            if (cooking) {
                val state = Cooking(checkNotNull(job), checkNotNull(layout), preparationMillis.coerceAtLeast(1),
                    cookingLabel, readyLabel, item)
                scene.cooking = state
                desired.removeAll { it.id == "pickup" }
                desired += OriginWaiterStationChoice("pickup", waiterStationPickupPoint(layout, false), Material.BOWL,
                    now >= job.readyAt, job.dish.id, now < job.readyAt, if (now >= job.readyAt) "pickup" else null)
            } else {
                scene.cooking = null
                scene.pot?.remove(); scene.pot = null
                clearLabel(scene)
            }
            if (job?.restaurant == true && layout != null) {
                serveFood(player, scene, job, layout, desired)
            } else clearFood(scene)
            val desiredKeys = desired.map(::key).toSet()
            scene.props.keys.filter { !it.startsWith("clean-plate") && it !in desiredKeys &&
                !(job?.stage == OriginWaiterStage.ASSEMBLE && it.startsWith("assembled-ingredient-")) &&
                !(cooking && it.startsWith("cooking-")) }.toList().forEach { scene.props.remove(it)?.remove() }
            for (choice in desired) {
                if (choice.id == "clean-plate") {
                    if (scene.props["dish"] != null) settlePlate(player, scene, choice.point)
                    else if (scene.props.keys.none { it.startsWith("clean-plate") }) put(player, scene, key(choice), choice, item)
                } else put(player, scene, key(choice), choice, item)
            }
            if (scene.props.keys.any { it.startsWith("clean-plate") }) scene.rack = layout?.rack
            scene.cooking?.let { animateCooking(player, scene, it, now) }
        } catch (failure: Exception) {
            remove(player.uniqueId)
            throw failure
        }
    }

    /** Called only after the domain owner accepts a pending action, before it removes the carry prop. */
    fun begin(player: Player, jobBefore: OriginWaiterJob, action: String, layout: OriginWaiterStationsLayout,
        durationMillis: Long, now: Long, label: String = "", item: (OriginWaiterStationChoice) -> ItemStack?): Boolean {
        val scene = scenes[player.uniqueId] ?: return false
        if (scene.requestId != jobBefore.id || scene.action != null || durationMillis <= 0 ||
            !(action.startsWith("ingredient:") || action.startsWith("wash:"))) return false
        val tool = scene.props[action]
        val choice = tool?.choice ?: scene.ingredients.firstOrNull { it.id == action } ?: return false
        val returning = jobBefore.stage == OriginWaiterStage.RETURN_DISHES
        val plateStart = if (returning) {
            val config = OriginDiningLayout.lifeConfig
            waiterStationLocal(OriginDiningPoint(player.x, player.y, player.z, player.bodyYaw),
                config.handSide, config.handHeight - if (player.isSneaking) 0.25 else 0.0, config.handForward)
        } else scene.props["dish"]?.choice?.point ?: waiterStationSinkPoint(layout)
        val platePoint = if (action.startsWith("ingredient:")) waiterStationPlatePoint(layout) else plateStart
        val plate = OriginWaiterStationChoice("plate", platePoint, Material.BOWL, false, jobBefore.dish.id, true, null)
        if (put(player, scene, "dish", plate, item) == null) return false
        // Staged choices stay private until the worker actually picks up the tool or ingredient.
        controls?.clear(player.uniqueId)
        if (tool != null) audience(player, tool, shared = true, next = false)
        if (scene.ingredients.isNotEmpty()) scene.food.values.forEach { model ->
            if (model.highlighted) {
                model.blocks.values.forEach { it.isGlowing = false }
                model.highlighted = false
            }
        }
        if (action == "wash:DRY" && (scene.props.keys.count { it.startsWith("clean-plate") } >= 3 ||
                waiterStationPlateHeight(jobBefore.dish.id) == 0.0)) clearStack(scene)
        val stackHeight = scene.props.filterKeys { it.startsWith("clean-plate") }.values
            .sumOf { waiterStationPlateHeight(it.choice.dishId.orEmpty()) }
        scene.cooking = null
        scene.action = Action(jobBefore, action, layout, now, durationMillis, platePoint, choice.point,
            if (action.startsWith("ingredient:")) choice.point else null, stackHeight, label)
        animateAction(player, scene, checkNotNull(scene.action), now)
        return true
    }

    fun tick(now: Long) {
        for ((playerId, scene) in scenes.toMap()) {
            val player = Bukkit.getPlayer(playerId)?.takeIf(Player::isOnline) ?: continue
            try {
                scene.action?.let { animateAction(player, scene, it, now) }
                    ?: scene.cooking?.let { animateCooking(player, scene, it, now) }
            } catch (failure: Exception) {
                remove(playerId)
                throw failure
            }
        }
    }

    fun cancelAction(playerId: UUID) {
        scenes[playerId]?.let { scene -> scene.action = null; clearTransient(scene) }
    }

    private fun animateAction(player: Player, scene: Scene, action: Action, now: Long) {
        val progress = ((now - action.startedAt).toDouble() / action.durationMillis).coerceIn(0.0, 1.0)
        val frame = waiterStationActionFrame(action.action, action.layout, progress, action.plateStart,
            action.toolStart, action.ingredientStart, action.job.stage == OriginWaiterStage.RETURN_DISHES,
            action.stackHeight, action.job.assembled, waiterStationPlateHeight(action.job.dish.id))
        scene.props["dish"]?.let { pose(player, it, frame.plate, moving = true) }
        val moving = if (action.action.startsWith("ingredient:")) frame.ingredient else frame.tool
        moving?.let { point -> scene.props[action.action]?.let { pose(player, it, point, moving = true,
            itemScale = if (action.action.startsWith("ingredient:")) (0.48 - 0.22 * progress).toFloat() else 0.48f) } }
        if (scene.ingredients.isNotEmpty() && action.ingredientStart != null) {
            val top = waiterStationLocal(frame.plate, up = waiterStationPlateHeight(action.job.dish.id))
            food(player, scene, action.action, waiterFoodPose(action.action.substringAfter(':'), action.ingredientStart, top, progress, action.job.dish.id),
                moving = true)
        } else if (action.job.restaurant && action.action.startsWith("wash:")) {
            val wash = action.job.washing[action.job.washed]
            val previous = action.job.washing.getOrNull(action.job.washed - 1)
            val work = if (action.job.stage == OriginWaiterStage.RETURN_DISHES) ((progress - 0.28) / 0.72).coerceIn(0.0, 1.0) else progress
            val wet = if (work < 0.25 && previous != null && wash != OriginWaiterWash.DRY)
                waiterSoap(previous, 1.0) else waiterSoap(wash, work)
            food(player, scene, "water-film", WaiterFoodPose(
                waiterStationLocal(frame.plate, up = waiterStationPlateHeight(action.job.dish.id)), wet), moving = true)
        }
        label(player, scene, frame.plate, action.job.dish.name, action.label, progress)
        if (progress > 0.15 && progress < 0.9 && effectDue(scene, now)) {
            val point = frame.contact.inWorld(player.world)
            when (action.action) {
                "wash:SOAP" -> particles(player, point, Particle.CLOUD, 1, 0.06, 0.01, 0.06, 0.002)
                "wash:RINSE", "wash:SOAK" -> particles(player, point, Particle.SPLASH, 2, 0.09, 0.03, 0.09, 0.03)
                "wash:SCRAPE" -> particles(player, point, Particle.ITEM, 1, 0.04, 0.01, 0.04, 0.025, ItemStack(Material.BREAD))
                "wash:DRY" -> Unit
                else -> if (scene.ingredients.isEmpty()) particles(player, point, Particle.COMPOSTER, 1, 0.025, 0.02, 0.025, 0.0)
            }
        }
    }

    private fun animateCooking(player: Player, scene: Scene, state: Cooking, now: Long) {
        val progress = (1.0 - (state.job.readyAt - now).toDouble() / state.preparationMillis).coerceIn(0.0, 1.0)
        val frame = waiterStationCookingFrame(state.layout, progress, now - state.job.readyAt + state.preparationMillis)
        val ready = now >= state.job.readyAt
        val choice = OriginWaiterStationChoice("pickup", frame.plate, Material.BOWL, ready, state.job.dish.id,
            !frame.filled, if (ready) "pickup" else null)
        put(player, scene, "dish", choice, state.item)
        if (!ready) {
            val cook = state.layout.surface(state.layout.cook ?: state.layout.prep)
            if (scene.pot == null) {
                scene.pot = renderer().spawnBlock(waiterStationLocal(cook, right = -0.22).inWorld(player.world),
                    Material.CAULDRON.createBlockData()).also { pot ->
                    configure(pot)
                    pot.audienceGroup = scene.audience
                    pot.transformation = Transformation(Vector3f(-0.21f, 0f, -0.21f), Quaternionf(), Vector3f(0.42f, 0.32f, 0.42f), Quaternionf())
                }
            }
            val tool = OriginWaiterStationChoice("cooking-tool", checkNotNull(frame.tool), Material.WOODEN_SHOVEL, false, action = null)
            put(player, scene, tool.id, tool, state.item, moving = true)
            val pieces = if (state.job.restaurant) waiterFood[state.job.dish.id] else null
            if (pieces != null && !frame.filled) {
                food(player, scene, "chef", WaiterFoodPose(checkNotNull(frame.ingredient), pieces), moving = true)
            } else if (!frame.filled) {
                val material = when (state.job.dish.id) { "fish" -> Material.COOKED_COD; "steak" -> Material.COOKED_BEEF; else -> Material.EGG }
                val ingredient = OriginWaiterStationChoice("cooking-ingredient", checkNotNull(frame.ingredient), material, false, action = null)
                put(player, scene, ingredient.id, ingredient, state.item, moving = true)
            } else {
                scene.food.remove("chef")?.remove()
                scene.props.remove("cooking-ingredient")?.remove()
            }
            if (effectDue(scene, now)) particles(player, frame.contact.inWorld(player.world),
                Particle.CLOUD, 1, 0.035, 0.025, 0.035, 0.012)
        } else {
            scene.food.remove("chef")?.remove()
            scene.props.keys.filter { it.startsWith("cooking-") }.toList().forEach { scene.props.remove(it)?.remove() }
            scene.pot?.remove(); scene.pot = null
        }
        label(player, scene, frame.plate, state.job.dish.name, if (ready) state.readyLabel else state.label,
            if (ready) null else progress)
    }

    /** Rebuild from the committed ticket after a guest interruption, including a reversed garnish order. */
    private fun serveFood(player: Player, scene: Scene, job: OriginWaiterJob, layout: OriginWaiterStationsLayout,
        desired: MutableList<OriginWaiterStationChoice>) {
        val assembly = job.family == OriginWaiterFamily.ASSEMBLED && job.recipe.isNotEmpty() &&
            (job.stage == OriginWaiterStage.ASSEMBLE || job.stage == OriginWaiterStage.PICKUP) &&
            job.recipe.all { it in waiterFood } && job.recipe.distinct().size == job.recipe.size
        val keep = mutableSetOf<String>()
        scene.ingredients = if (assembly) desired.filter { it.id.startsWith("ingredient:") } else emptyList()
        if (assembly) {
            desired.removeAll(scene.ingredients.toSet())
            val pickup = desired.indexOfFirst { it.id == "pickup" }
            // Keep the plated portions on their actual support until the existing carry model takes over.
            if (pickup >= 0) desired[pickup] = desired[pickup].copy(emptyPlate = true)
            val top = waiterStationLocal(waiterStationPlatePoint(layout), up = waiterStationPlateHeight(job.dish.id))
            job.recipe.forEachIndexed { index, ingredient ->
                val key = "ingredient:$ingredient"
                val choice = scene.ingredients.firstOrNull { it.id == key }
                val source = waiterStationIngredientPoint(layout, index, job.recipe.size)
                keep += key
                food(player, scene, key, waiterFoodPose(ingredient, source, top, if (choice == null) 1.0 else 0.0, job.dish.id),
                    shared = choice == null, highlighted = choice?.next == true)
            }
        }
        val ready = desired.firstOrNull { it.action == "pickup" && it.dishId != null && it.dishId in waiterFood }
        if (ready != null) {
            keep += "setting"
            food(player, scene, "setting", WaiterFoodPose(waiterStationLocal(ready.point, right = -0.352), waiterPlaceSetting))
        }
        if (scene.cooking != null) keep += "chef"
        if (job.stage == OriginWaiterStage.WASH) job.washing.getOrNull(job.washed - 1)?.let { previous ->
            keep += "water-film"
            val top = waiterStationLocal(waiterStationSinkPoint(layout), up = waiterStationPlateHeight(job.dish.id))
            food(player, scene, "water-film", WaiterFoodPose(top, waiterSoap(previous, 1.0)))
        }
        scene.food.keys.filterNot(keep::contains).forEach { scene.food.remove(it)?.remove() }
    }

    private fun food(player: Player, scene: Scene, key: String, frame: WaiterFoodPose,
        shared: Boolean = true, highlighted: Boolean = false, moving: Boolean = false) {
        if (frame.pieces.isEmpty()) {
            scene.food.remove(key)?.remove()
            return
        }
        val model = scene.food.getOrPut(key) { FoodModel() }
        if (model.frame == frame && model.shared == shared && model.highlighted == highlighted) return
        val at = frame.anchor.inWorld(player.world).apply { yaw = 0f }
        model.blocks.keys.filter { id -> frame.pieces.none { it.id == id } }.forEach { model.blocks.remove(it)?.remove() }
        for (piece in frame.pieces) {
            val existing = model.blocks[piece.id]
            val block = existing ?: renderer().spawnBlock(at, piece.material.createBlockData()).also {
                model.blocks[piece.id] = it
                configure(it)
                it.audienceGroup = scene.audience
            }
            if (existing != null && model.frame?.pieces?.firstOrNull { it.id == piece.id }?.material != piece.material) {
                block.block = piece.material.createBlockData()
            }
            if (existing == null || shared != model.shared || highlighted != model.highlighted) {
                block.isVisibleByDefault = shared
                if (!shared) block.showTo(player)
                block.isGlowing = highlighted
                if (highlighted) block.glowColorOverride = Color.fromRGB(OriginJobFocus.NEXT)
            }
            block.teleportDuration = if (moving) 1 else 0
            block.interpolationDuration = if (moving) 1 else 0
            if (existing != null) block.teleport(at)
            block.transformation = piece.transform(frame.anchor)
        }
        model.frame = frame
        model.shared = shared
        model.highlighted = highlighted
    }

    private fun clearFood(scene: Scene) {
        scene.food.values.forEach { it.remove() }
        scene.food.clear()
        scene.ingredients = emptyList()
    }

    private fun finishAction(player: Player, scene: Scene) {
        val action = scene.action ?: return
        if (action.action == "wash:DRY") settlePlate(player, scene,
            action.layout.surface(action.layout.rack).let { it.copy(y = it.y + action.stackHeight) })
        if (action.action.startsWith("ingredient:")) scene.props.remove(action.action)?.let { ingredient ->
            val key = "assembled-ingredient-${action.job.assembled}"
            ingredient.choice = ingredient.choice.copy(id = key, next = false, action = null)
            audience(player, ingredient, shared = true, next = false)
            scene.props[key] = ingredient
        }
        scene.action = null
        clearLabel(scene)
    }

    private fun settlePlate(player: Player, scene: Scene, point: OriginDiningPoint) {
        val plate = scene.props.remove("dish") ?: return
        val key = "clean-plate-${scene.props.keys.count { it.startsWith("clean-plate") }}"
        plate.choice = plate.choice.copy(id = key, point = point, next = false, action = null)
        audience(player, plate, shared = true, next = false)
        plate.display.audienceGroup = scene.rackAudience
        scene.props[key] = plate
    }

    private fun put(player: Player, scene: Scene, key: String, choice: OriginWaiterStationChoice,
        item: (OriginWaiterStationChoice) -> ItemStack?, moving: Boolean = false): Prop? {
        var prop = scene.props[key]
        val changedModel = prop == null || prop.choice.dishId != choice.dishId || prop.choice.emptyPlate != choice.emptyPlate ||
            prop.choice.material != choice.material
        if (changedModel) {
            val stack = if (choice.dishId == null) ItemStack(choice.material) else item(choice) ?: return null
            if (prop == null) {
                val display = renderer().spawnItem(choice.point.inWorld(player.world).apply { yaw = 0f }, stack)
                configure(display)
                display.audienceGroup = if (key.startsWith("clean-plate")) scene.rackAudience else scene.audience
                prop = Prop(choice, display).also { scene.props[key] = it }
            } else {
                prop.display.itemStack = stack
                prop.highlight?.itemStack = stack
            }
        }
        val current = checkNotNull(prop)
        val shared = choice.dishId != null || choice.action == null
        val changedAudience = changedModel || current.shared != shared || current.choice.next != choice.next
        if (changedAudience) audience(player, current, shared, choice.next)
        if (changedAudience || current.choice.point != choice.point || moving) pose(player, current, choice.point, choice, moving)
        current.choice = choice
        return current
    }

    private fun audience(player: Player, prop: Prop, shared: Boolean, next: Boolean) {
        prop.shared = shared
        val display = prop.display
        display.isVisibleByDefault = shared
        display.isGlowing = !shared && next
        if (!shared && next) display.glowColorOverride = Color.fromRGB(OriginJobFocus.NEXT)
        if (shared && next) {
            // One model per client: the worker sees the highlighted twin instead of the public model.
            display.hideFrom(player)
            if (prop.highlight == null) renderer().spawnItem(display.location, display.itemStack).also {
                prop.highlight = it
                configure(it, player)
                it.isGlowing = true
                it.glowColorOverride = Color.fromRGB(OriginJobFocus.NEXT)
            }
        } else {
            prop.highlight?.remove()
            prop.highlight = null
            display.showTo(player)
        }
    }

    private fun pose(player: Player, prop: Prop, point: OriginDiningPoint,
        choice: OriginWaiterStationChoice = prop.choice, moving: Boolean = false, itemScale: Float = 0.48f) {
        val location = point.inWorld(player.world).apply { yaw = 0f }
        val rotation = Quaternionf().rotateY(-Math.toRadians(point.yaw.toDouble()).toFloat())
        val transform = if (choice.dishId != null) {
            val empty = OriginDiningLayout.lifeConfig.let { it.emptyPlates[choice.dishId] ?: it.emptyPlate }
            val scale = if (choice.emptyPlate) empty.scale else OriginDiningLayout.displayScale(choice.dishId)
            val lift = if (choice.emptyPlate) empty.lift else OriginDiningLayout.displayLift(choice.dishId)
            Transformation(Vector3f(0f, lift, 0f), rotation, Vector3f(scale), Quaternionf())
        } else {
            Transformation(Vector3f(), rotation.rotateX((-Math.PI / 2).toFloat()), Vector3f(itemScale), Quaternionf())
        }
        fun apply(display: PacketItemDisplay) {
            display.teleportDuration = if (moving) 1 else 0
            display.interpolationDuration = if (moving) 1 else 0
            display.teleport(location)
            display.itemDisplayTransform = if (choice.dishId != null) ItemDisplay.ItemDisplayTransform.GROUND else ItemDisplay.ItemDisplayTransform.NONE
            display.transformation = transform
        }
        apply(prop.display)
        prop.highlight?.let(::apply)
    }

    private fun label(player: Player, scene: Scene, point: OriginDiningPoint, dish: String, caption: String, progress: Double?) {
        if (caption.isBlank()) { clearLabel(scene); return }
        val text = "$dish\n$caption" + (progress?.let { " · ${(it * 100).toInt()}%" } ?: "")
        val display = scene.label ?: renderer().spawnText(point.inWorld(player.world), waiterText(text)).also {
            configure(it, player)
            it.brightness = ORIGIN_TEXT_LIGHT
            it.teleportDuration = 1
            it.billboard = Display.Billboard.CENTER
            it.isShadowed = true
            it.backgroundColor = Color.fromARGB(170, 24, 19, 14)
            it.lineWidth = 240
            it.transformation = Transformation(Vector3f(), Quaternionf(), Vector3f(0.32f), Quaternionf())
            scene.label = it
        }
        display.teleport(waiterStationLocal(point, up = 0.72).inWorld(player.world))
        if (scene.labelText != text) { display.text(waiterText(text)); scene.labelText = text }
    }

    private fun effectDue(scene: Scene, now: Long): Boolean {
        if (scene.lastEffectAt != Long.MIN_VALUE && now - scene.lastEffectAt < 150) return false
        scene.lastEffectAt = now
        return true
    }

    private fun particles(worker: Player, point: Location, particle: Particle, count: Int,
        x: Double, y: Double, z: Double, speed: Double, data: ItemStack? = null) {
        val range = STATION_VIEW_RANGE * 64.0
        val viewers = worker.world.getNearbyPlayers(point, range) {
            visibleTo(worker, it) && it.location.distanceSquared(point) <= range * range
        }
        for (viewer in viewers) viewer.spawnParticle(particle, point, count, x, y, z, speed, data)
    }

    private fun configure(display: PacketDisplay, privateViewer: Player? = null) {
        if (privateViewer != null) {
            display.isVisibleByDefault = false
            display.showTo(privateViewer)
        }
        display.viewRange = STATION_VIEW_RANGE
        display.displayWidth = 3f
        display.displayHeight = 2f
        display.shadowRadius = 0f
        display.interpolationDuration = 0
        display.teleportDuration = 0
    }

    private fun Scene.actionChoices() = (props.values.map { it.choice } + ingredients).filter { it.action != null }

    fun showControls(plugin: Plugin, player: Player, range: Double, click: (Player) -> Boolean) {
        val scene = scenes[player.uniqueId] ?: return
        val boxes = if (scene.action != null) emptyMap() else scene.actionChoices().associate { choice ->
            "${scene.stepIndex}:${choice.id}:${choice.action}" to waiterStationInputBox(choice.point, choice in scene.ingredients)
        }
        if (boxes.isEmpty()) {
            controls?.clear(player.uniqueId)
            return
        }
        val input = controls ?: OriginJobControls(plugin, renderer(), click).also { controls = it }
        input.showBoxes(player, scene.requestId, boxes, range)
    }

    /** Use the currently rendered choices, including the moving kitchen's final plate position.
     * If either free garnish is already under the crosshair, don't draw the eye to the other. */
    fun glintPoint(player: Player, range: Double): Location? {
        val scene = scenes[player.uniqueId] ?: return null
        if (scene.action != null) return null
        val choices = scene.actionChoices()
        val next = choices.firstOrNull { it.next } ?: return null
        val eye = player.eyeLocation
        val aimed = scene.closest(choices, eye, eye.direction, range)?.first
        if (aimed?.next == true || aimed?.action == next.action) return null
        val food = scene.food[next.id]?.frame
        val height = when {
            food != null -> food.pieces.maxOf { it.y + it.h * .5 }
            next.dishId != null -> waiterStationPlateHeight(next.dishId)
            else -> .015 // Half-thickness of the flat tool, as in waiterStationActionFrame.
        }
        return (food?.anchor ?: next.point).inWorld(player.world).add(.0, height, .0)
    }

    private fun Scene.closest(choices: List<OriginWaiterStationChoice>, eye: Location, direction: Vector, range: Double) =
        choices.mapNotNull { choice ->
            waiterStationRayDistance(eye.x, eye.y, eye.z, direction.x, direction.y, direction.z, choice.point, range,
                compact = choice in ingredients)?.let { choice to it }
        }.minByOrNull { it.second }

    fun aimed(player: Player, range: Double): OriginWaiterStationHit? {
        val scene = scenes[player.uniqueId] ?: return null
        if (scene.action != null) return null
        val eye = player.eyeLocation
        val direction = eye.direction
        val selected = scene.closest(scene.actionChoices(), eye, direction, range) ?: return null
        val block = player.world.rayTraceBlocks(eye, direction, selected.second, FluidCollisionMode.NEVER, true)
        if (block != null && block.hitPosition.distance(eye.toVector()) + 0.03 < selected.second) return null
        return OriginWaiterStationHit(scene.requestId, checkNotNull(selected.first.action), scene.stepIndex)
    }

    private fun clearLabel(scene: Scene) { scene.label?.remove(); scene.label = null; scene.labelText = null }
    private fun clearStack(scene: Scene) {
        scene.rack = null
        scene.props.keys.filter { it.startsWith("clean-plate") }.toList().forEach { scene.props.remove(it)?.remove() }
    }
    private fun clearTransient(scene: Scene) {
        scene.station = null
        clearFood(scene)
        scene.props.keys.filter { !it.startsWith("clean-plate") }.toList().forEach { scene.props.remove(it)?.remove() }
        scene.cooking = null
        scene.pot?.remove(); scene.pot = null
        clearLabel(scene)
    }
    fun remove(playerId: UUID) {
        controls?.clear(playerId)
        scenes.remove(playerId)?.let { scene -> clearTransient(scene); clearStack(scene); scene.audience.close(); scene.rackAudience.close() }
    }
    override fun close() {
        scenes.keys.toList().forEach(::remove)
        controls?.close()
        controls = null
        owner?.close()
        owner = null
    }
}
