package ru.arc.origin

import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.NPCLeftClickEvent
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.PluginModule
import ru.arc.origin.menu.OriginMenus
import java.util.UUID
import kotlin.math.ceil

/** Keep all Citizens signatures in the optional listener, including on reload. */
internal object OriginJobDesks : PluginModule {
    override val name = "OriginJobDesks"
    override val priority = 88
    private var listener: AutoCloseable? = null

    override fun init() {
        val plugin = ArcOriginPlugin.instance
        if (!plugin.server.pluginManager.isPluginEnabled("Citizens")) return
        val spawn = ConfigManager.ofModule(plugin.legacyDataPath, "origin-spawn.yml")
        val features = ConfigManager.ofModule(plugin.legacyDataPath, "origin-attractions.yml")
        if (!spawn.bool("enabled", false) || spawn.string("world") != GUILD_WORLD ||
            features.string("world") != GUILD_WORLD || !features.bool("job-desks", false)) return
        val pottery = if (features.bool("pottery.enabled", false)) {
            val x = features.doubleOrNull("pottery.x")
            val y = features.doubleOrNull("pottery.y")
            val z = features.doubleOrNull("pottery.z")
            if (x != null && y != null && z != null && x.isFinite() && y.isFinite() && z.isFinite()) JobPoint(x, y, z) else null
        } else null
        val minutes = OriginDiningModule.waiterMinutes()
        val catalog = ConfigManager.ofModule(plugin.legacyDataPath, "items-catalog.yml")
        val furnitureVendor = catalog.integer("furniture-recipes.vendor-npc", 0)
            .takeIf { it > 0 && catalog.bool("enabled", false) }
        val desks = OriginJobDeskListener(plugin.sideJobRewardPolicy, pottery, minutes, furnitureVendor)
        listener = desks
        plugin.server.pluginManager.registerEvents(desks, plugin)
    }

    override fun reload() { shutdown(); init() }
    override fun shutdown() { listener?.close(); listener = null }
}

internal enum class OriginMaster(val npcId: Int, id: String, val job: OriginDeskJob?) {
    GRIGORY(390, "e4daaf8c-a028-4e7e-9ba6-d762160b93a9", null),
    CHRIS(393, "998c61a9-5fa5-4073-8adb-70f5456ea2bf", OriginDeskJob.GUILD),
    IRIS(402, "4cc8cb2a-9df2-4e14-bc3b-8f4894c96f0d", OriginDeskJob.CHARMS),
    MATEO(439, "e9792fe9-a43c-41fd-bdb9-d18d579ce211", OriginDeskJob.WAITER),
    EVAN(430, "49e73048-8956-464a-bc13-b143372abc24", OriginDeskJob.WORKSHOP),
    MILENA(458, "26890210-6872-4d1d-a41c-22178b4ea6f8", OriginDeskJob.WORKSHOP),
    LARS(459, "7d193e14-faf5-4ba4-8c5b-08e3096bb1f3", OriginDeskJob.WORKSHOP),
    THOMAS(460, "b003dcd8-3975-461b-a6ce-17c1e9fa67a8", OriginDeskJob.WORKSHOP);

    val uuid: UUID = UUID.fromString(id)
    val sharedDesk get() = this == GRIGORY || this == MATEO

    fun hostsFurnitureShop(vendorNpcId: Int?): Boolean = job == OriginDeskJob.WORKSHOP && npcId == vendorNpcId
}

private const val DESK_CLICK = "arc-origin-contract-desk-click"

internal class OriginJobDeskListener(
    private val policy: OriginSideJobRewardPolicy,
    private val pottery: JobPoint?,
    private val minutes: Long,
    private val furnitureVendor: Int?,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
) : Listener, AutoCloseable {
    private var open = true
    private val pending = mutableMapOf<Int, NPCRightClickEvent>()
    private val trails = mutableMapOf<UUID, UUID>()

    internal fun near(player: Player, master: OriginMaster, npc: NPC): Boolean {
        if (!open || !player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR ||
            player.world.name != GUILD_WORLD || npc.id != master.npcId || npc.uniqueId != master.uuid || !npc.isSpawned) return false
        val entity = npc.entity ?: return false
        if (player.world.uid != entity.world.uid) return false
        val moving = OriginScribeActor.feetOf(master.npcId, entity)
        return player.location.jobPoint().near(moving ?: entity.location.jobPoint(), 4.5)
    }

    // The catalog's NPC vendor opens its shop at HIGHEST. Give the worker's menu the click first.
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onWorkshopClick(event: NPCRightClickEvent) {
        val master = OriginMaster.entries.firstOrNull { it.npcId == event.npc.id && it.job == OriginDeskJob.WORKSHOP } ?: return
        onMasterClick(event, master)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onClick(event: NPCRightClickEvent) {
        val master = OriginMaster.entries.firstOrNull { it.npcId == event.npc.id && it.job != OriginDeskJob.WORKSHOP } ?: return
        onMasterClick(event, master)
    }

    private fun available(master: OriginMaster, player: Player) = when (master.job) {
        OriginDeskJob.GUILD -> OriginGuildModule.available()
        OriginDeskJob.CHARMS -> OriginCharmsModule.available()
        OriginDeskJob.WAITER -> !player.isSneaking && OriginDiningModule.hasWaiterDesk(master.npcId)
        OriginDeskJob.WORKSHOP -> OriginWorkshopGame.hasDesk()
        null -> true
    }

    // Shared desks need the original right-click event to authorize a later hand-in.
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onLeftClick(event: NPCLeftClickEvent) {
        val master = OriginMaster.entries.firstOrNull { !it.sharedDesk && it.npcId == event.npc.id } ?: return
        val player = event.clicker
        if (OriginPortalsModule.snowInput(player.uniqueId) || !near(player, master, event.npc) || !available(master, player)) return
        event.isCancelled = true
        trails.remove(player.uniqueId)
        show(player, master)
    }

    private fun onMasterClick(event: NPCRightClickEvent, master: OriginMaster) {
        val player = event.clicker
        if (OriginPortalsModule.snowInput(player.uniqueId) || !near(player, master, event.npc) || !available(master, player)) return
        trails.remove(player.uniqueId)
        if (master.sharedDesk) {
            // ArcContracts alone grants access on an uncancelled real click. It checks this exact
            // event at MONITOR and leaves the desk closed until the player selects the hand-in.
            event.npc.data().set(DESK_CLICK, event)
            pending[master.npcId] = event
            tasks.runLater(1) {
                clearMarker(event)
                if (!event.isCancelled && near(player, master, event.npc)) show(player, master)
            }
        } else {
            event.isCancelled = true
            show(player, master)
        }
        event.setDelayedCancellation(true)
    }

    private fun clearMarker(event: NPCRightClickEvent) {
        val npc = event.npc
        if (pending.remove(npc.id, event) && npc.data().get<Any>(DESK_CLICK) === event) npc.data().remove(DESK_CLICK)
    }

    private fun canOpenFurnitureShop(master: OriginMaster): Boolean {
        if (!master.hostsFurnitureShop(furnitureVendor)) return false
        val plugins = Bukkit.getPluginManager()
        return plugins.isPluginEnabled("ItemsAdder") &&
            (plugins.isPluginEnabled("EconomyShopGUI-Premium") || plugins.isPluginEnabled("EconomyShopGUI"))
    }

    private fun show(player: Player, master: OriginMaster) {
        if (master == OriginMaster.CHRIS) OriginGuildModule.pausePaperwork()
        fun present(action: () -> Unit) {
            val npc = if (open) CitizensAPI.getNPCRegistry().getById(master.npcId) else null
            if (npc != null && near(player, master, npc)) action()
            else if (player.isOnline) player.sendActionBar(waiterText("Подойди к мастеру ещё раз"))
        }
        fun openFurnitureShop() {
            present {
                if (!canOpenFurnitureShop(master) || !player.performCommand("shop Furniture")) {
                    player.sendMessage(waiterText("Магазин мебели сейчас недоступен."))
                }
            }
        }
        val id = player.uniqueId
        val job = master.job
        val working = when (job) {
            OriginDeskJob.CHARMS -> OriginCharmsModule.isWorking(id)
            OriginDeskJob.GUILD -> OriginGuildModule.isWorking(id)
            OriginDeskJob.WAITER -> OriginDiningModule.isWaiterWorking(id)
            else -> false
        }
        val screen = if (job == null) originGuildScreen(OriginGuildModule.available(), pottery != null) { service ->
            present {
                when (service) {
                    "deposit" -> player.performCommand("arc contracts open guild_orders")
                    "professions" -> player.performCommand("arcjobs")
                    "boosts" -> player.performCommand("arcjobs boost list")
                    "shop" -> player.performCommand("arcjobs shop")
                    "packages" -> guide(player, Location(player.world, 48.5, 72.1, 21.9), "Крис · ЛКМ или ПКМ")
                    "pottery" -> pottery?.let { guide(player, Location(player.world, it.x, it.y, it.z), "Круг · ЛКМ или ПКМ") }
                }
            }
        } else originDeskScreen(job, working, policy, activate = {
            present {
                when (job) {
                    OriginDeskJob.CHARMS -> if (working) OriginCharmsModule.stop(player) else OriginCharmsModule.start(player)
                    OriginDeskJob.GUILD -> if (working) OriginGuildModule.stop(player) else OriginGuildModule.start(player)
                    OriginDeskJob.WAITER -> OriginDiningModule.atWaiterDesk(player, master.npcId, working)
                    OriginDeskJob.WORKSHOP -> OriginWorkshopGame.fromMaster(player) { guide(player, it, "Верстак · ЛКМ или ПКМ") }
                }
            }
        }, secondary = {
            present {
                if (master == OriginMaster.MATEO) player.performCommand("arc contracts open food_orders")
                if (master == OriginMaster.IRIS) player.performCommand("arc help enchants")
            }
        }, minutes = minutes, furnitureShop = if (canOpenFurnitureShop(master)) ::openFurnitureShop else null)
        OriginMenus.beginDialogFlow(player)
        OriginMenus.openDialog(player, screen)
    }

    /** The sparks are personal. An aisle waypoint avoids leading the player through the partition. */
    private fun guide(player: Player, to: Location, label: String) {
        val id = player.uniqueId
        val generation = UUID.randomUUID()
        trails[id] = generation
        fun pulse(left: Int) {
            if (trails[id] != generation) return
            if (!open || !player.isOnline || player.isDead || player.world.uid != to.world.uid ||
                originBusyElsewhere(id) || player.location.distanceSquared(to) > 40 * 40 || left <= 0) {
                trails.remove(id)
                return
            }
            val from = player.location
            val distance = from.distance(to)
            val aim = if (to.x > 0 && to.z < 26 && from.z > 26 && from.x < 54.0)
                Location(player.world, 55.0, 72.1, 27.5)
            else if (to.x > 0 && to.z < 26 && from.z > 25) Location(player.world, 55.0, 72.1, 24.5)
            else to
            val delta = aim.toVector().subtract(from.toVector()).setY(0.0)
            if (delta.lengthSquared() > .1) {
                val count = minOf(10, (delta.length() / .48).toInt())
                delta.normalize().multiply(.48)
                val point = from.clone().add(0.0, .28, 0.0)
                repeat(count) { player.spawnParticle(Particle.END_ROD, point.add(delta), 1, .01, .01, .01, .0) }
            }
            player.spawnParticle(Particle.END_ROD, to.clone().add(0.0, 1.55, 0.0), 3, .15, .12, .15, .01)
            val hint = if (distance <= 2.8) label else "$label · ${ceil(distance).toInt()} м"
            player.sendActionBar(waiterText(hint, TextColor.color(0xFFE0A6)))
            if (distance <= 2.8) trails.remove(id) else tasks.runLater(8) { pulse(left - 1) }
        }
        pulse(45)
    }

    override fun close() {
        open = false
        HandlerList.unregisterAll(this)
        tasks.close()
        pending.values.toList().forEach(::clearMarker)
        trails.clear()
    }
}
