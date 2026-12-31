package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Player
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal object OriginSnowEffect {
    private val center = JobPoint(.0, .0, .0)
    private val model = listOf(
        JobPart("snow-core", center, Material.SNOW_BLOCK, .226, .226, .226),
        JobPart("snow-sides", center, Material.SNOW_BLOCK, .302, .146, .150),
        JobPart("snow-front", center, Material.SNOW_BLOCK, .150, .146, .302),
        JobPart("snow-cap", center.offset(dy = .128), Material.SNOW_BLOCK, .150, .046, .150),
        JobPart("snow-crust", center.offset(dy = -.128), Material.PACKED_ICE, .156, .046, .156),
    )

    fun ball(scale: Double = 1.0): List<JobPart> = if (scale == 1.0) model else model.map {
        it.copy(at = it.at * scale, width = it.width * scale, height = it.height * scale, depth = it.depth * scale)
    }

    fun flight(at: JobPoint, direction: JobPoint, age: Int, ball: List<JobPart> = model): List<JobPart> = buildList {
        val spin = .31 * age
        val c = cos(spin)
        val s = sin(spin)
        for (part in ball) {
            val (x, y, z) = part.at
            add(part.copy(at = at.offset(x, c * y - s * z, s * y + c * z), pitch = spin))
        }
        // Start inside the ball so the wake never reaches back through the hand at release.
        val stretch = (age * .5).coerceIn(.0, 1.0)
        val yaw = atan2(direction.x, direction.z)
        val pitch = atan2(-direction.y, hypot(direction.x, direction.z))
        add(JobPart("wake-ice", at - direction * (.03 + .226 * stretch), Material.PACKED_ICE,
            .090, .082, .040 + .144 * stretch, yaw, pitch = pitch))
        val flake = (at - direction * (.07 + .374 * stretch)).offset(dy = stretch * (.022 * s - .023))
        add(JobPart("wake-snow", flake, Material.SNOW_BLOCK,
            .052, .046, .030 + .046 * stretch, yaw, pitch = pitch))
    }

    fun burst(at: JobPoint, direction: JobPoint, age: Int, character: Boolean): List<JobPart> {
        val duration = if (character) 8 else 6
        if (age !in 0 until duration) return emptyList()
        val t = age.toDouble() / duration
        val count = if (character) 6 else 4
        val yaw = atan2(direction.x, direction.z)
        val c = cos(yaw)
        val s = sin(yaw)
        val horizontal = hypot(direction.x, direction.z)
        return List(count) { i ->
            // Fan out across the incoming ray, rebound towards the thrower and fall under gravity.
            val angle = 2 * PI * i / count + .28
            val spread = age * (.102 + .015 * (i % 3)) * (1 - .33 * t) * if (character) 1.0 else .76
            val side = cos(angle) * spread
            val rise = sin(angle) * spread
            val rebound = at - direction * (age * (.060 + .010 * (i % 3)))
            val point = rebound.offset(
                c * side - s * direction.y * rise,
                horizontal * rise + age * (.080 - .019 * age),
                -s * side - c * direction.y * rise,
            )
            val ice = i % 3 == 1
            val size = (.098 - .013 * (i % 3)) * (1 - t * t)
            JobPart("chip-$i", point, if (ice) Material.PACKED_ICE else Material.SNOW_BLOCK,
                size, size * if (ice) 1.45 else .93, size * .78,
                yaw = angle + .39 * age, pitch = angle + (if (ice) -.34 else .27) * age)
        }
    }

    fun trail(at: Location, direction: JobPoint, age: Int) {
        val wake = at.clone().subtract(direction.x * .12, direction.y * .12, direction.z * .12)
        val flake = if (age % 5 == 4) Particle.FIREWORK else Particle.SNOWFLAKE
        wake.nearby(20.0) { it.spawnParticle(flake, wake, 1, .035, .035, .035, .009) }
    }

    fun impact(at: Location, direction: JobPoint, character: Boolean) {
        val puff = at.clone().subtract(direction.x * .07, direction.y * .07, direction.z * .07)
        puff.nearby(20.0) { player ->
            player.spawnParticle(Particle.ITEM_SNOWBALL, puff, if (character) 10 else 6, .08, .07, .08, .09)
            player.spawnParticle(Particle.SNOWFLAKE, puff, if (character) 6 else 3, .15, .12, .15, .045)
            player.playSound(at, Sound.BLOCK_SNOW_BREAK, .65f, 1.18f)
            if (character) {
                player.spawnParticle(Particle.FIREWORK, puff, 3, .14, .10, .14, .055)
                player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .34f, 1.52f)
            }
        }
    }

    /** A single sweep of powder along the new foundation, with one sound for the whole wall. */
    fun wall(world: World, feet: List<JobPoint>) {
        val center = feet[feet.size / 2].inWorld(world)
        center.nearby(15.0) { player ->
            for (foot in feet) {
                player.spawnParticle(Particle.ITEM_SNOWBALL, foot.offset(dy = .24).inWorld(world),
                    5, .28, .18, .32, .065)
            }
        }
    }

    fun gather(at: Location) {
        at.nearby(10.0) { player ->
            player.spawnParticle(Particle.ITEM_SNOWBALL, at, 5, .13, .045, .13, .04)
            player.spawnParticle(Particle.SNOWFLAKE, at, 2, .08, .07, .08, .018)
            player.playSound(at, Sound.BLOCK_POWDER_SNOW_PLACE, .54f, 1.24f)
        }
    }

    private inline fun Location.nearby(radius: Double, show: (Player) -> Unit) {
        for (player in world?.getNearbyPlayers(this, radius) ?: return) {
            if (!player.hasMetadata("NPC") && player.location.distanceSquared(this) <= radius * radius) show(player)
        }
    }
}
