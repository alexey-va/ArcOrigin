package ru.arc.origin

import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import org.bukkit.Bukkit

// Citizens is optional. Its classes may be absent, or its registry not installed yet.
internal fun diningCitizensReady(): Boolean =
    Bukkit.getPluginManager().isPluginEnabled("Citizens") && CitizensAPI.hasImplementation()

internal fun diningRegistry(): NPCRegistry? = if (diningCitizensReady()) CitizensAPI.getNPCRegistry() else null

internal fun diningActor(id: Int): NPC? = diningRegistry()?.getById(id)?.takeIf {
    it.isSpawned && it.entity.world.name == OriginDiningLayout.WORLD
}
