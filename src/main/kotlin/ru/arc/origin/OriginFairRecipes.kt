package ru.arc.origin

import org.bukkit.Keyed
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Recipe
import org.bukkit.plugin.Plugin

/** Register the native 2x2 recipes once per active Spawn generation, including recipe book and shift-click. */
internal class OriginFairRecipes(private val world: World) : Listener, AutoCloseable {
    private val installed = linkedSetOf<NamespacedKey>()
    private var server: Server? = null

    fun bind(plugin: Plugin) {
        check(server == null)
        val owner = plugin.server
        server = owner
        try {
            for (recipe in fairRecipes()) {
                check(owner.addRecipe(recipe, false)) { "Recipe already registered: " + recipe.key }
                installed.add(recipe.key)
            }
            owner.updateRecipes()
            owner.pluginManager.registerEvents(this, plugin)
            world.players.forEach(::discover)
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private fun discover(player: Player) {
        if (player.world === world && !player.hasMetadata("NPC")) player.discoverRecipes(installed)
    }

    @EventHandler fun onJoin(event: PlayerJoinEvent) = discover(event.player)
    @EventHandler fun onWorld(event: PlayerChangedWorldEvent) = discover(event.player)

    private fun blocked(recipe: Recipe?, grid: CraftingInventory, player: Player?): Boolean {
        if ((recipe as? Keyed)?.key in installed && player?.world !== world) return true
        // Prevent using marked paper to make another plane, book, map or fireworks.
        return grid.matrix.any(::isFairToy)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun prepare(event: PrepareItemCraftEvent) {
        if (blocked(event.recipe, event.inventory, event.view.player as? Player)) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun craft(event: CraftItemEvent) {
        if (blocked(event.recipe, event.inventory, event.whoClicked as? Player)) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun automated(event: CrafterCraftEvent) {
        if (event.recipe.key in installed) event.isCancelled = true
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        val owner = server ?: return
        server = null
        if (installed.isEmpty()) return
        installed.forEach { owner.removeRecipe(it, false) }
        installed.clear()
        if (!owner.isStopping) owner.updateRecipes()
    }
}
