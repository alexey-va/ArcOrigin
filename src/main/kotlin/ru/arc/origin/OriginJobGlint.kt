package ru.arc.origin

import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Player

/** One native, short-lived glint approaches the working part. No scheduled callbacks or world effects. */
internal class OriginJobGlint {
    private var last: Int? = null
    private var changed = true

    // A different target can draw attention sooner, without letting rapid re-targets stack trails.
    fun clear() { changed = true }

    fun guide(player: Player, at: Location) {
        val now = player.ticksLived
        val interval = if (changed) 10 else 32
        if (last?.let { now - it in 0 until interval } == true) return
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR || player.world != at.world) return
        val eye = player.eyeLocation
        val toward = eye.toVector().subtract(at.toVector())
        if (toward.lengthSquared() !in .25..64.0) return
        // Stop just short of the contact, leaving the crosshair and the centre of the model clear.
        val end = at.clone().add(toward.normalize().multiply(.10)).add(.0, .085, .0)
        val start = end.clone().add(.0, .26, .0)
        player.spawnParticle(Particle.TRAIL, start, 1, .0, .0, .0, .0, Particle.Trail(end, GOLD, 7))
        last = now
        changed = false
    }

    private companion object {
        val GOLD = Color.fromRGB(0xFFE59B)
    }
}
