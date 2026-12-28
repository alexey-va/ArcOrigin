package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import ru.arc.core.LifecycleTaskScope
import ru.arc.origin.menu.OriginMenus
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.core.whenCompleteSync
import ru.arc.origin.api.ArcOriginAuctions
import ru.arc.origin.util.customModelDataOrNull
import ru.arc.logging.ArcLogging.info
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.npc.PacketNpcInteraction
import ru.arc.paper.npc.PacketNpcProfile
import ru.arc.paper.npc.PacketPlayerNpc
import ru.arc.paper.npc.PaperPacketNpcs
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.floor
import kotlin.math.PI
import kotlin.math.atan2

internal object AuctionShowcasePlanner {
    fun select(
        listings: List<ArcOriginAuctions.Listing>,
        slotCount: Int,
        page: Int,
        inspecting: Map<Int, ArcOriginAuctions.Listing> = emptyMap(),
    ): List<ArcOriginAuctions.Listing?> {
        require(slotCount > 0) { "slotCount must be positive" }
        val distinct = listings.distinctBy { it.visualKey() }
        if (distinct.isEmpty()) return List(slotCount) { null }
        val start =
            if (distinct.size <= slotCount) {
                0
            } else {
                Math.floorMod(page.toLong() * slotCount, distinct.size.toLong()).toInt()
            }
        val selected = MutableList(slotCount) { slot ->
            if (slot < distinct.size) distinct[(start + slot) % distinct.size] else null
        }
        // Hold the exact live offer, not just a lookalike. Swap rather than duplicate it on wrapped pages.
        if (inspecting.isNotEmpty()) {
            val live = listings.associateBy { it.id }
            inspecting.forEach { (slot, original) ->
                if (live[original.id] != original || selected[slot] == original) return@forEach
                val key = original.visualKey()
                val other = selected.indexOfFirst { it?.visualKey() == key }
                if (other >= 0) selected[other] = selected[slot]
                selected[slot] = original
            }
        }
        return selected
    }

    private fun ArcOriginAuctions.Listing.visualKey() = item.type to item.customModelDataOrNull
}

internal class AuctionShowcaseManager(
    private val displays: PaperPacketDisplays,
    private val store: AuctionPedestalStore = AuctionPedestalStore(ArcOriginPlugin.instance.legacyDataPath),
    private val useGallery: () -> Boolean = { OriginAttractions.auction },
    private val mannequins: () -> PaperPacketNpcs = { ArcOriginPlugin.instance.auctionNpcs() },
) {
    private class Pedestal(
        val spec: AuctionPedestalSpec,
        val base: PacketBlockDisplay,
        val item: PacketItemDisplay,
        val text: PacketTextDisplay,
        val interaction: Interaction,
        val trim: List<PacketBlockDisplay>,
        val audiences: List<PacketDisplayAudienceGroup>,
    ) {
        var listing: ArcOriginAuctions.Listing? = null
        val listingId get() = listing?.id
        var view: AuctionLotView? = null
    }

    private class Inspection(
        val player: Player,
        val pedestal: Pedestal,
        val listing: ArcOriginAuctions.Listing,
        val maxAge: Long,
    ) {
        var model: PacketItemDisplay? = null
        var mannequin: PacketPlayerNpc? = null
        var initialYaw = 0f
        var age = 0L

        fun remove() {
            model?.remove()
            mannequin?.remove()
        }
    }

    private val tasks = LifecycleTaskScope()
    // IO completions survive a config reload, but cannot re-enter after shutdown.
    private val persistenceTasks = LifecycleTaskScope()
    private var saved: AuctionPedestalSnapshot? = null
    private var loaded = false
    private var persistenceFailed = false
    private var saving = false
    private val pedestals = mutableListOf<Pedestal>()
    private val interactionSlots = mutableMapOf<UUID, Pedestal>()
    private val clickTimes = mutableMapOf<UUID, Long>()
    private val inspections = mutableMapOf<UUID, Inspection>()
    private var gallery = false
    private var fittingRoom: PaperPacketNpcs? = null

    private var config: OriginSpawnConfig? = null
    private var cyclePage = 0
    private var rotation = 0f

    init {
        store.load().whenCompleteSync(persistenceTasks, persistenceTasks.token()) { snapshot, failure ->
            if (failure != null) {
                persistenceFailed = true
                warn("Failed to load Origin auction pedestal positions; showcase remains unavailable", failure)
            } else {
                saved = snapshot
                loaded = true
                reconcile()
            }
        }
    }

    fun apply(next: OriginSpawnConfig) {
        config = next
        reconcile()
    }

    private fun specs(): List<AuctionPedestalSpec> = saved?.pedestals ?: config?.pedestals.orEmpty()

    private fun reconcile() {
        val token = tasks.restart()
        removeEntities()
        gallery = useGallery()
        cyclePage = 0
        rotation = 0f
        val next = config ?: return
        if (!loaded || persistenceFailed || !next.enabled || !next.showcaseEnabled) return
        val world = world(next.worldName) ?: return
        val authored = specs()
        val positions = AuctionPedestalRules.withWinterLayout(authored, next.winterPedestals)
        if (positions === authored && authored.any { it.id in next.winterPedestals }) {
            warn("Winter auction pedestals overlap another stand, keeping the permanent layout")
        }
        if (positions.isEmpty()) {
            info("Origin auction showcase ready: world={}, pedestals=0", next.worldName)
            return
        }
        val chunks = positions.map { floor(it.x).toInt() shr 4 to (floor(it.z).toInt() shr 4) }.distinct()
        CompletableFuture.allOf(*chunks.map { (x, z) -> world.getChunkAtAsync(x, z, false) }.toTypedArray())
            .whenCompleteSync(tasks, token) { _, failure ->
                if (failure != null) {
                    warn("Failed to load Origin auction showcase chunks", failure)
                    return@whenCompleteSync
                }
                cleanupTaggedEntities(world, positions + authored + next.pedestals)
                positions.forEach { spec -> pedestals += spawnPedestal(world, spec) }
                refresh(advance = false)
                tasks.runTimer(token, next.cycleTicks, next.cycleTicks) { refresh(advance = false) }
                tasks.runTimer(token, next.pageTicks, next.pageTicks) { refresh(advance = true) }
                tasks.runTimer(token, next.rotationTicks, next.rotationTicks) { rotate(next.rotationTicks) }
                info("Origin auction showcase ready: world={}, pedestals={}", next.worldName, pedestals.size)
            }
    }

    /** Accepts one edit on the server thread; disk IO completes before displays change. */
    fun add(player: Player): String? {
        editFailure(player)?.let { return it }
        val block = player.rayTraceBlocks(6.0, FluidCollisionMode.NEVER)?.hitBlock ?: return "target-required"
        val region = config?.chunkRegion ?: return "not-ready"
        if ((block.x shr 4) !in region.minX..region.maxX ||
            (block.z shr 4) !in region.minZ..region.maxZ
        ) return "outside-area"
        val box = block.boundingBox
        if (!block.type.isSolid || box.height <= 0.0) return "invalid-target"
        val top = box.maxY
        if (top + AuctionPedestalRules.STAND_HEIGHT >= block.world.maxHeight) return "invalid-target"
        // Leave enough clear vertical space for the item and label above the base.
        if ((kotlin.math.ceil(top).toInt()..floor(top + AuctionPedestalRules.STAND_HEIGHT).toInt()).any {
                !block.world.getBlockAt(block.x, it, block.z).isPassable
            }) return "invalid-target"
        val candidate = AuctionPedestalRules.create(
            block.x + 0.5, top, block.z + 0.5,
            ((player.location.yaw % 360f) + 360f) % 360f,
        )
        AuctionPedestalRules.placementFailure(candidate, specs())?.let { return it.name.lowercase(Locale.ROOT) }
        AuctionPedestalRules.placementFailure(candidate, pedestals.map { it.spec })?.let { return it.name.lowercase(Locale.ROOT) }
        persist(player, specs() + candidate, "saved")
        return null
    }

    private fun editFailure(player: Player): String? = when {
        !player.hasPermission(ADMIN_PERMISSION) -> "admin-only"
        !player.world.name.equals(config?.worldName, ignoreCase = true) -> "wrong-world"
        !loaded || persistenceFailed || config?.enabled != true || config?.showcaseEnabled != true -> "not-ready"
        saving -> "saving"
        else -> null
    }

    private fun persist(player: Player, positions: List<AuctionPedestalSpec>, success: String) {
        saving = true
        val snapshot = AuctionPedestalSnapshot(pedestals = positions.toList())
        store.save(snapshot).whenCompleteSync(persistenceTasks, persistenceTasks.token()) { _, failure ->
            saving = false
            if (failure != null) {
                persistenceFailed = true
                warn("Failed to persist Origin auction pedestal edit; further edits disabled", failure)
                if (player.isOnline) player.sendMessage(config?.message("save-failed", player.locale().toLanguageTag()) ?: Component.empty())
                return@whenCompleteSync
            }
            saved = snapshot
            reconcile()
            if (player.isOnline) player.sendMessage(config?.message(success, player.locale().toLanguageTag()) ?: Component.empty())
        }
    }

    fun handle(event: PlayerInteractEntityEvent): Boolean {
        if (event.hand != EquipmentSlot.HAND) return false
        if (OriginServices.caseFiles?.isCaseFile(event.player.inventory.itemInMainHand) == true) return false
        val pedestal = interactionSlots[event.rightClicked.uniqueId] ?: return false
        event.isCancelled = true
        interact(event.player, pedestal)
        return true
    }

    private fun interact(player: Player, pedestal: Pedestal) {
        val now = System.currentTimeMillis()
        val debounce = config?.clickDebounceMillis ?: 500L
        val previous = clickTimes.put(player.uniqueId, now)
        if (previous != null && now - previous < debounce) return

        if (gallery) {
            val previousView = inspections.remove(player.uniqueId)
            previousView?.remove()
            val preview = pedestal.view?.previewHint
            if (player.isSneaking && preview != null) {
                if (previousView?.pedestal !== pedestal) inspect(player, pedestal, preview)
                return
            }
        }

        if (player.hasPermission(ADMIN_PERMISSION)) {
            OriginMenus.beginDialogFlow(player)
            openAdmin(player, pedestal.spec.id)
        } else if (gallery && pedestal.listingId == null) {
            hint(player, "empty")
        } else {
            openListing(player, pedestal)
        }
    }

    private fun hint(player: Player, key: String, price: String? = null) {
        if (!player.isOnline) return
        val message = config?.message(key, player.locale().toLanguageTag()) ?: return
        player.sendActionBar(
            if (price == null) message
            else Component.text(price, NamedTextColor.GOLD)
                .append(Component.text("💰", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                .append(Component.space()).append(message),
        )
    }

    private fun inspect(player: Player, pedestal: Pedestal, preview: String) {
        val listing = pedestal.listing ?: return hint(player, "empty")
        val view = pedestal.view ?: return
        val floor = pedestal.base.location
        if (player.world != floor.world || player.location.distanceSquared(floor) > VIEW_RANGE * VIEW_RANGE) return
        // Concurrent viewers share one deadline, so joining an ongoing inspection never stalls a stand indefinitely.
        val remaining = inspections.values.firstOrNull { it.pedestal === pedestal }?.let { it.maxAge - it.age } ?: 240L
        val inspection = Inspection(player, pedestal, listing, remaining)
        try {
            val slot = view.slot
            if (slot != null) {
                val location = player.location
                val facing = Math.toDegrees(atan2(floor.x - location.x, location.z - floor.z)).toFloat()
                inspection.initialYaw = facing
                val skin = player.playerProfile.properties.firstOrNull { it.name == "textures" }
                val id = UUID.randomUUID()
                val profile = PacketNpcProfile(id, "try_" + id.toString().replace("-", "").take(12), skin?.value, skin?.signature)
                floor.yaw = facing
                val actor = fittingRoom().spawnPlayer(floor.add(0.0, AuctionStand.TOP.toDouble(), 0.0), profile)
                inspection.mannequin = actor
                actor.isVisibleByDefault = false
                actor.viewRange = VIEW_RANGE
                actor.setEquipment(slot, listing.item.asOne())
                actor.showTo(player)
            } else {
                val model = displays.spawnItem(floor, listing.item)
                inspection.model = model
                model.isVisibleByDefault = false
                configureDisplay(model)
                model.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
                model.transformation = view.pose(0f, inspecting = true)
                model.interpolationDuration = pedestal.item.interpolationDuration
                model.showTo(player)
            }
        } catch (failure: Exception) {
            inspection.remove()
            warn("Origin auction preview failed for listing {}", listing.id, failure)
            return hint(player, "preview-failed")
        }
        inspections[player.uniqueId] = inspection
        hint(player, preview, listing.price.takeIf { view.stand == AuctionStand.FURNITURE })
    }

    private fun fittingRoom(): PaperPacketNpcs = fittingRoom ?: mannequins().also { room ->
        fittingRoom = room
        room.onInteract = { player, actor, action ->
            val viewing = inspections[player.uniqueId]
            if (action == PacketNpcInteraction.INTERACT && viewing != null && viewing.mannequin === actor &&
                OriginServices.caseFiles?.isCaseFile(player.inventory.itemInMainHand) != true
            ) interact(player, viewing.pedestal)
        }
    }

    private fun openListing(player: Player, pedestal: Pedestal) {
        val listingId = pedestal.listingId ?: return
        val auctions = OriginServices.auctions
        if (auctions == null) {
            player.sendActionBar(config?.message("unavailable", player.locale().toLanguageTag()) ?: Component.empty())
            return
        }
        auctions.openShowcaseListing(player, listingId) { result ->
            when (result) {
                ArcOriginAuctions.OpenResult.CONFIRMATION_OPENED,
                ArcOriginAuctions.OpenResult.INSUFFICIENT_FUNDS,
                ArcOriginAuctions.OpenResult.BUSY,
                -> Unit
                ArcOriginAuctions.OpenResult.STALE -> {
                    if (player.isOnline) player.sendActionBar(config?.message("stale", player.locale().toLanguageTag()) ?: Component.empty())
                    refresh(advance = false)
                }
                ArcOriginAuctions.OpenResult.UNAVAILABLE ->
                    if (player.isOnline) player.sendActionBar(config?.message("unavailable", player.locale().toLanguageTag()) ?: Component.empty())
                ArcOriginAuctions.OpenResult.FAILED ->
                    if (player.isOnline) player.sendActionBar(config?.message("failed", player.locale().toLanguageTag()) ?: Component.empty())
            }
        }
    }

    private fun currentAdminPedestal(player: Player, id: String, token: LifecycleTaskScope.Token): Pedestal? {
        val failure = editFailure(player)
        if (failure != null) {
            player.sendMessage(config?.message(failure, player.locale().toLanguageTag()) ?: Component.empty())
            return null
        }
        val current = pedestals.firstOrNull { it.spec.id == id }
        if (!player.isOnline || !tasks.isCurrent(token) || current == null ||
            current.base.location.distanceSquared(player.location) > 36.0
        ) {
            player.sendMessage(config?.message("stale-pedestal", player.locale().toLanguageTag()) ?: Component.empty())
            return null
        }
        return current
    }

    internal fun openAdmin(player: Player, id: String) {
        if (config == null) return
        val token = tasks.token()
        val pedestal = currentAdminPedestal(player, id, token) ?: return
        val current = config ?: return
        val listingId = pedestal.listingId
        val buttons = mutableListOf<PaperDialogButton>()
        if (listingId != null) buttons += PaperDialogButton(
            id = PaperDialogActionId.of("open_lot"),
            label = current.adminDialogText("open-lot", player.locale().toLanguageTag()),
            closeDialogBeforeAction = true,
            onClick = { context ->
                val active = currentAdminPedestal(context.player, id, token)
                if (active != null) {
                    if (active.listingId == listingId) openListing(context.player, active)
                    else context.player.sendMessage(current.message("stale", context.player.locale().toLanguageTag()))
                }
            },
        )
        buttons += PaperDialogButton(
            id = PaperDialogActionId.of("delete"),
            label = current.adminDialogText("delete", player.locale().toLanguageTag()),
            onClick = { context ->
                if (currentAdminPedestal(context.player, id, token) != null) openDelete(context.player, id, token)
            },
        )
        OriginMenus.openDialog(player, PaperDialogScreen(
            id = "auction.pedestal",
            title = current.adminDialogText("title", player.locale().toLanguageTag()),
            body = listOf(PaperDialogBody(
                pedestal.listing?.let { current.listingText(it.itemName, it.sellerName, it.price) }
                    ?: current.adminDialogText("empty-body", player.locale().toLanguageTag()),
            )),
            buttons = buttons,
        ), reopen = { openAdmin(player, id) })
    }

    private fun openDelete(player: Player, id: String, token: LifecycleTaskScope.Token) {
        val current = config ?: return
        if (currentAdminPedestal(player, id, token) == null) return
        OriginMenus.openDialog(player, PaperDialogScreen(
            id = "auction.pedestal.delete",
            title = current.adminDialogText("confirm-title", player.locale().toLanguageTag()),
            body = listOf(PaperDialogBody(current.adminDialogText("confirm-body", player.locale().toLanguageTag()))),
            buttons = listOf(
                PaperDialogButton(
                    id = PaperDialogActionId.of("confirm_delete"),
                    label = current.adminDialogText("confirm-delete", player.locale().toLanguageTag()),
                    closeDialogBeforeAction = true,
                    onClick = { context ->
                        if (currentAdminPedestal(context.player, id, token) != null) {
                            persist(context.player, specs().filterNot { it.id == id }, "removed")
                        }
                    },
                ),
                PaperDialogButton(
                    id = PaperDialogActionId.of("cancel"),
                    label = current.adminDialogText("cancel", player.locale().toLanguageTag()),
                    onClick = { context ->
                        if (currentAdminPedestal(context.player, id, token) != null) openAdmin(context.player, id)
                    },
                ),
            ),
        ), reopen = { openDelete(player, id, token) })
    }

    fun forget(player: Player) {
        inspections.remove(player.uniqueId)?.remove()
        clickTimes.remove(player.uniqueId)
    }

    fun shutdown() {
        tasks.close()
        persistenceTasks.close()
        store.closeAsync().whenComplete { _, failure ->
            if (failure != null) warn("Failed to finish saving Origin auction pedestals at shutdown", failure)
        }
        removeEntities()
        config = null
    }

    private fun refresh(advance: Boolean) {
        if (pedestals.isEmpty()) return
        val listings = OriginServices.auctions?.showcaseListings().orEmpty()
        if (advance && listings.isNotEmpty()) {
            cyclePage = if (cyclePage == Int.MAX_VALUE) 0 else cyclePage + 1
        }
        val held = if (inspections.isEmpty()) emptyMap() else {
            val viewing = inspections.values.associate { it.pedestal to it.listing }
            pedestals.mapIndexedNotNull { slot, stand -> viewing[stand]?.let { slot to it } }.toMap()
        }
        val selected = AuctionShowcasePlanner.select(listings, pedestals.size, cyclePage, held)
        pedestals.zip(selected).forEach { (pedestal, listing) ->
            render(pedestal, listing)
        }
        inspections.values.removeIf { view ->
            if (view.pedestal.listing == view.listing) return@removeIf false
            view.remove()
            hint(view.player, if (listings.any { it.id == view.listing.id }) "changed" else "stale")
            true
        }
    }

    private fun render(
        pedestal: Pedestal,
        listing: ArcOriginAuctions.Listing?,
    ) {
        val current = config ?: return
        pedestal.interaction.isResponsive = true
        if (gallery) {
            // ItemsAdder can become ready after the auction feed, without any change in the lot itself.
            val view = listing?.let { AuctionLotView.resolve(it.item) } ?: AuctionLotView(AuctionStand.ITEM)
            if (pedestal.listing == listing && pedestal.view == view) return
            if (view.stand != pedestal.view?.stand) {
                (listOf(pedestal.base) + pedestal.trim).zip(view.stand.layers).forEach { (display, layer) ->
                    display.block = layer.material.createBlockData()
                    display.transformation = layer.pose()
                }
                pedestal.text.transformation = view.stand.card
            }
            pedestal.view = view
            pedestal.item.transformation = view.pose(rotation, inspecting = false)
        }
        pedestal.listing = listing
        pedestal.item.itemStack = listing?.item?.clone() ?: ItemStack(Material.AIR)
        pedestal.text.text(
            when {
                listing == null -> Component.empty()
                gallery -> current.priceCard(listing.itemName, listing.item.amount, listing.sellerName, listing.price)
                else -> current.listingText(listing.itemName, listing.sellerName, listing.price)
            },
        )
    }

    private fun rotate(periodTicks: Long) {
        // Keep the angle unwrapped so Display interpolation never crosses 2π -> 0.
        rotation += (2.0 * PI * periodTicks / 240.0).toFloat()
        inspections.values.removeIf { inspection ->
            val player = inspection.player
            val floor = inspection.pedestal.base.location
            inspection.age += periodTicks
            if (inspection.age >= inspection.maxAge || !player.isOnline || player.isDead ||
                player.world != floor.world || player.location.distanceSquared(floor) > VIEW_RANGE * VIEW_RANGE
            ) {
                inspection.remove()
                return@removeIf true
            }
            val turn = ((inspection.age - 20).coerceIn(0L, 160L) / 160f)
            inspection.mannequin?.let {
                it.bodyYaw = inspection.initialYaw + 360f * turn
                it.headYaw = it.bodyYaw
            }
            val view = inspection.pedestal.view
            if (view != null) inspection.model?.let {
                it.interpolationDelay = 0
                it.transformation = view.pose((turn * 2 * PI).toFloat(), inspecting = true)
            }
            false
        }
        pedestals.forEach { pedestal ->
            if (pedestal.listingId == null || !pedestal.item.isValid) return@forEach
            pedestal.item.interpolationDelay = 0
            pedestal.view?.let {
                pedestal.item.transformation = it.pose(rotation, inspecting = false)
                return@forEach
            }
            val pulse = kotlin.math.sin(rotation.toDouble()).toFloat()
            pedestal.item.transformation =
                Transformation(
                    Vector3f(0f, ITEM_BOB * pulse, 0f),
                    AxisAngle4f(rotation, 0f, 1f, 0f),
                    Vector3f(
                        ITEM_SCALE * (1f + ITEM_SCALE_PULSE * pulse),
                        ITEM_SCALE * (1f + ITEM_SCALE_PULSE * pulse),
                        ITEM_SCALE * (1f + ITEM_SCALE_PULSE * pulse),
                    ),
                    AxisAngle4f(),
                )
        }
    }

    private fun spawnPedestal(world: org.bukkit.World, spec: AuctionPedestalSpec): Pedestal {
        val created = mutableListOf<PacketDisplay>()
        var createdInteraction: Interaction? = null
        val audiences = mutableListOf<PacketDisplayAudienceGroup>()
        try {
            val floor = Location(world, spec.x, spec.y, spec.z, spec.yaw, 0f)
            val base = displays.spawnBlock(floor, Material.POLISHED_DEEPSLATE.createBlockData()).also(created::add)
            configureDisplay(base)
            base.block = Material.POLISHED_DEEPSLATE.createBlockData()
            base.transformation =
                Transformation(
                    Vector3f(-0.45f, 0f, -0.45f),
                    AxisAngle4f(),
                    Vector3f(0.9f, 0.24f, 0.9f),
                    AxisAngle4f(),
                )

            val trim = if (gallery) List(AuctionStand.ITEM.layers.size - 1) {
                displays.spawnBlock(floor, Material.DARK_OAK_PLANKS.createBlockData()).also(created::add).also(::configureDisplay)
            } else emptyList()
            val item = displays.spawnItem(floor.clone().add(0.0, if (gallery) 0.0 else 1.22, 0.0), ItemStack(Material.AIR)).also(created::add)
            configureDisplay(item)
            item.itemDisplayTransform = if (gallery) ItemDisplay.ItemDisplayTransform.NONE else ItemDisplay.ItemDisplayTransform.GROUND
            val center = floor.clone().add(.0, if (gallery) 1.15 else 2.0, .0)
            val radius = if (gallery) 1.75 else 2.5
            val sight = PaperVisualAudience(12.0, 24.0, SHOWCASE_VIEW_RANGE * 64.0)
            val stock = displays.createDetailGroup(sight, center, radius) {
                inspections[it.uniqueId]?.pedestal?.spec?.id != spec.id
            }.also(audiences::add)
            item.audienceGroup = stock
            // Share the line-of-sight cache. Only the rotating item can freeze at a distance.
            // Even the same material can acquire a different stand shape with a new lot.
            val stand = if (!gallery) stock else displays.createAudienceGroup { player ->
                val inspected = inspections[player.uniqueId]?.pedestal
                (inspected == null || inspected.spec.id != spec.id || inspected.view?.stand != AuctionStand.FURNITURE) &&
                    sight.detail(player, center, radius) != VisualDetail.HIDDEN
            }.also(audiences::add)
            base.audienceGroup = stand
            trim.forEach { it.audienceGroup = stand }
            item.interpolationDelay = 0
            item.interpolationDuration = maxOf((config?.rotationTicks ?: 2L).toInt(), 2)
            item.transformation =
                Transformation(Vector3f(), AxisAngle4f(), Vector3f(ITEM_SCALE, ITEM_SCALE, ITEM_SCALE), AxisAngle4f())

            val text = displays.spawnText(floor.clone().add(0.0, if (gallery) .22 else 3.62, 0.0), Component.empty()).also(created::add)
            configureDisplay(text)
            if (world.name == GUILD_WORLD) text.brightness = ORIGIN_TEXT_LIGHT
            text.audienceGroup = stand
            text.billboard = if (gallery) Display.Billboard.VERTICAL else Display.Billboard.CENTER
            text.alignment = TextDisplay.TextAlignment.CENTER
            text.lineWidth = if (gallery) 184 else 220
            text.backgroundColor = if (gallery) Color.fromARGB(218, 18, 26, 25) else Color.fromARGB(96, 0, 0, 0)
            text.isShadowed = true
            text.isSeeThrough = false

            val interaction = world.spawn(floor.clone().add(0.0, 0.08, 0.0), Interaction::class.java)
                .also { createdInteraction = it }
            interaction.interactionWidth = 2.8f
            interaction.interactionHeight = 4.15f
            interaction.isResponsive = false
            interaction.isPersistent = false
            interaction.isInvulnerable = true

            interaction.addScoreboardTag(ENTITY_TAG)
            return Pedestal(spec, base, item, text, interaction, trim, audiences).also {
                interactionSlots[interaction.uniqueId] = it
            }
        } catch (failure: Exception) {
            audiences.forEach(PacketDisplayAudienceGroup::close)
            created.asReversed().forEach { display ->
                runCatching { display.remove() }.exceptionOrNull()?.let(failure::addSuppressed)
            }
            runCatching { createdInteraction?.remove() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private fun configureDisplay(display: PacketDisplay) {
        display.billboard = Display.Billboard.FIXED
        display.brightness = Display.Brightness(12, 15)
        display.shadowRadius = 0f
        display.shadowStrength = 0f
        display.viewRange = SHOWCASE_VIEW_RANGE + 4f / 64f
        display.displayWidth = 4f
        display.displayHeight = 4.5f
    }

    private fun cleanupTaggedEntities(world: org.bukkit.World, positions: List<AuctionPedestalSpec>) {
        positions
            .map { (floor(it.x).toInt() shr 4) to (floor(it.z).toInt() shr 4) }
            .distinct()
            .forEach { (x, z) ->
                if (!world.isChunkLoaded(x, z)) return@forEach
                world.getChunkAt(x, z).entities
                    .filter { ENTITY_TAG in it.scoreboardTags }
                    .forEach(Entity::remove)
            }
    }

    private fun removeEntities() {
        fittingRoom?.onInteract = null
        fittingRoom = null
        inspections.values.forEach(Inspection::remove)
        inspections.clear()
        pedestals.forEach { pedestal ->
            pedestal.audiences.forEach(PacketDisplayAudienceGroup::close)
            pedestal.trim.forEach(PacketDisplay::remove)
            listOf(pedestal.base, pedestal.item, pedestal.text).forEach(PacketDisplay::remove)
            if (pedestal.interaction.isValid) pedestal.interaction.remove()
        }
        pedestals.clear()
        interactionSlots.clear()
        clickTimes.clear()
    }

    private fun world(name: String): org.bukkit.World? =
        Bukkit.getWorld(name)
            ?: Bukkit.getWorlds().firstOrNull { it.name.lowercase(Locale.ROOT) == name.lowercase(Locale.ROOT) }

    internal companion object {
        const val ADMIN_PERMISSION = "arc.origin.auction.admin"
        const val ENTITY_TAG = "arc_origin_auction_showcase"
        // The native hitbox extends 1.4 blocks towards the viewer in addition to normal Creative reach.
        private const val VIEW_RANGE = 7.0
        private const val SHOWCASE_VIEW_RANGE = 1.5f
        const val ITEM_SCALE = 3.75f
        const val ITEM_SCALE_PULSE = 0.035f
        const val ITEM_BOB = 0.045f
    }
}
