package ru.arc.origin

import org.bukkit.Color
import org.bukkit.Particle
import org.bukkit.entity.Player
import ru.arc.logging.ArcLogging.warn
import java.util.WeakHashMap
import kotlin.math.abs

// A long interpolated chord can sweep even a hat through the eye during a fast turn.
internal fun OriginWorkshopCarryPose.wornInterpolation(previous: OriginWorkshopCarryPose?): Int {
    val a = previous?.rotation ?: return 0
    val b = rotation
    return if (abs(a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w) < .95f) 0 else 1
}

internal fun Player.showPillorySplash(item: PilloryThrow) = when (item) {
    PilloryThrow.TOMATO -> showWearerSplash(0xED4935)
    PilloryThrow.MANURE -> showWearerSplash(0xA96A39)
}

internal fun Player.showFoamSplash() = showWearerSplash(0xFFF6DC)

// Paper thread only. Simultaneous hits share one short accent and never queue a replay on rejoin.
private val lastSplash = WeakHashMap<Player, Int>()
private var warned = false

private fun Player.showWearerSplash(rgb: Int) {
    if (!isOnline || isDead) return
    val now = ticksLived
    if (lastSplash[this]?.let { now - it in 0 until 8 } == true) return
    lastSplash[this] = now
    val eye = eyeLocation
    val front = eye.direction
    val right = eye.clone().apply { yaw += 90f; pitch = 0f }.direction
    val up = right.clone().crossProduct(front)
    val color = Color.fromRGB(rgb)
    fun point(x: Double, y: Double) = eye.clone().add(front.clone().multiply(.82))
        .add(right.clone().multiply(x)).add(up.clone().multiply(y))
    fun drop(x: Double, y: Double, dx: Double, dy: Double, ticks: Int) {
        spawnParticle(Particle.TRAIL, point(x, y), 1, .0, .0, .0, .0,
            Particle.Trail(point(x + dx, y + dy), color, ticks))
    }
    try {
        drop(-.38, .11, -.15, -.17, 6)
        drop(-.48, .16, -.19, .06, 4)
        drop(.40, -.03, .17, -.22, 7)
        drop(.45, .05, .23, -.09, 5)
    } catch (failure: RuntimeException) {
        if (!warned) {
            warned = true
            warn("ORIGIN_FAIR phase=WEARER_SPLASH_FAILED", failure)
        }
    }
}
