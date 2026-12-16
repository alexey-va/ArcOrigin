package ru.arc.origin.api;

import org.bukkit.entity.Player;

/** ARC hosts network chat delivery. Origin calls this once, after successful placement. */
public interface ArcOriginPilloryAudience {
    void announce(Player player);
}
