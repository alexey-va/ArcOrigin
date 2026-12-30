package ru.arc.origin

import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.title.Title
import org.bukkit.Material
import org.bukkit.entity.Player
import java.time.Duration
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val MINT = 0x43FFD1

internal fun snowAttachedTitle(player: Player) {
    val key = originControl("rmb", if (player.locale().language == "en") "RMB" else "ПКМ", '\uE53C')
    player.showTitle(Title.title(
        snowHint("Ком с тобой", "Rolling with you", player).color(TextColor.color(MINT)),
        key.append(snowHint(" — поставить", " — place", player)),
        Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1000), Duration.ofMillis(200)),
    ))
}

private operator fun JobPoint.plus(v: JobPoint) = offset(v.x, v.y, v.z)

/** Face the owner even when looking straight down or up at a high tier. */
internal fun snowPlacementGuide(center: JobPoint, diameter: Double, allowed: Boolean, eye: JobPoint): List<JobPart> {
    val view = eye - center
    val horizontal = hypot(view.x, view.z)
    val distance = hypot(horizontal, view.y).coerceAtLeast(.01)
    val right = if (horizontal == .0) JobPoint(1.0, .0, .0) else JobPoint(view.z / horizontal, .0, -view.x / horizontal)
    val up = JobPoint(right.z * view.y, horizontal, -right.x * view.y) * (1 / distance)
    fun stroke(i: Int, at: JobPoint, axis: JobPoint, length: Double, width: Double) = JobPart(
        "placement-$i", at, if (allowed) Material.CYAN_CONCRETE else Material.RED_CONCRETE,
        width, width, length, atan2(axis.x, axis.z), glow = if (allowed) MINT else 0xFF4545,
        pitch = atan2(-axis.y, hypot(axis.x, axis.z)),
    )
    if (!allowed) {
        // Move along the sight line so the cross clears the surface without drifting from the cursor.
        val at = center + view * .12
        val size = (.075 * distance).coerceIn(.08, .9)
        return listOf(stroke(0, at, right + up, size, size * .17), stroke(1, at, right - up, size, size * .17))
    }

    // Draw in front of the stepped shell. Shrink the whole guide along the same sight lines
    // so the apparent radius and the contact point still match the final position.
    val radius = diameter * .5
    val slope = (radius / distance).coerceAtMost(.75)
    val scale = (1 - 1.2 * slope).coerceIn(.40, .65)
    val rim = eye - view * scale
    val extent = 1.06 * radius * scale / sqrt(1 - slope * slope)
    val length = minOf(.42 * extent, .14 * distance * scale)
    val width = minOf(.10, .012 * distance, maxOf(.025, .024 * diameter, .003 * distance)) * scale
    return buildList(9) {
        repeat(8) { i ->
            val angle = (i + .5) * PI / 4
            val c = cos(angle)
            val s = sin(angle)
            val at = rim + (right * c + up * s) * extent
            add(stroke(i, at, up * c - right * s, length, width))
        }
        // The point of contact remains in view when the outline of a very large ball leaves the screen.
        val size = minOf(width * 2.5, .14 * scale)
        add(JobPart("placement-foot", rim.offset(dy = size * .6 - radius * scale), Material.CYAN_CONCRETE,
            size, size, size, glow = MINT))
    }
}
