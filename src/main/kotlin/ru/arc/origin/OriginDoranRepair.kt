package ru.arc.origin

import com.denizenscript.denizen.objects.NPCTag
import com.denizenscript.denizen.objects.PlayerTag
import com.denizenscript.denizen.utilities.implementation.BukkitScriptEntryData
import com.denizenscript.denizencore.scripts.ScriptRegistry
import com.denizenscript.denizencore.scripts.containers.core.TaskScriptContainer
import net.citizensnpcs.api.npc.NPC
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.warn

/** Only the validated main-hand click on Doran's display needs the legacy menu bridge. */
internal fun openDoranRepair(player: Player, npc: NPC) {
    if (!Bukkit.getPluginManager().isPluginEnabled("Denizen")) return
    try {
        val task = ScriptRegistry.getScriptContainerAs("rc_origin_forge_repair_open", TaskScriptContainer::class.java)
        if (task == null) {
            warn("ORIGIN_SCENE phase=REPAIR_TASK_MISSING")
            return
        }
        val visitor = PlayerTag(player)
        task.run(BukkitScriptEntryData(visitor, NPCTag(npc)), null) { queue ->
            queue.addDefinition("player", visitor)
        }
    } catch (failure: Exception) {
        warn("ORIGIN_SCENE phase=REPAIR_OPEN_FAILED", failure)
    }
}
