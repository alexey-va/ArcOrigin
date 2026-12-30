package ru.arc.origin

import org.bukkit.Material
import org.joml.Quaterniond
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Two different cuts, both solved from the nose of the same creature. No target entity or combat event. */
internal class OriginGarrettDefense(
    private val stage: PortalStage, private val home: JobPoint, private val height: Double,
) {
    companion object {
        const val PARRY = 44
        const val FINISH = 74
        const val DURATION = 112
    }

    private val opening = stage.point(.17, height, 1.53)
    private val approach = (opening - home).let { JobPoint(it.x, .0, it.z) * (1.0 / hypot(it.x, it.z)) }
    private val right = JobPoint(-approach.z, .0, approach.x)
    private val guard = home.offset(approach.x * 1.39, .0, approach.z * 1.39)
    private val first = guard.offset(right.x * .14, 1.52, right.z * .14) - approach * .095
    private val second = guard.offset(right.x * .08, 1.22, right.z * .08) - approach * .115
    private val cuts = OriginBranSequence(home, guard.offset(dy = 1.42), linkedMapOf(PARRY to first, FINISH to second), DURATION)

    fun frame(tick: Int): ArtisanFrame {
        val (pose, weapon) = cuts.frame(tick)
        val draw = portalEase(tick, 6, 26) - portalEase(tick, 86, 102)
        val bite = portalEase(tick, 32, PARRY) - portalEase(tick, PARRY, 54)
        val lunge = portalEase(tick, 62, FINISH) - portalEase(tick, FINISH, 84)
        val recoil = portalEase(tick, PARRY, 51) - portalEase(tick, 51, 62) +
            portalEase(tick, FINISH, 82) - portalEase(tick, 82, 98)
        val aim = portalEase(tick, 18, 38) - portalEase(tick, 80, 100)
        val turn = stage.heading - 1.47 * aim + .24 * recoil
        val pitch = .17 * draw - .17 * (bite + lunge) - .55 * recoil
        val pivot = Quaterniond().rotationY(turn).rotateX(pitch)
        val muzzle = .82
        val source = stage.point(.34, height, .025)
        val rest = stage.point(.04 + .36 * recoil, height + .33 * recoil - .12 * sin(tick * PI / 15), .97)
        val target = first - (first - second) * portalEase(tick, 50, 60)
        val strike = target.offset(-muzzle * sin(turn), .0, -muzzle * cos(turn))
        val head = source - (source - rest) * draw - (rest - strike) * (bite + lunge)
        val parts = buildList {
            // Let the resident settle into the stance before drawing the blade from his palm.
            val blade = portalEase(tick, 4, 12) - portalEase(tick, 100, 110)
            if (blade > .0) {
                val sword = weapon.single()
                val grip = checkNotNull(pose.right)
                add(sword.copy(at = grip - (grip - sword.at) * blade, width = sword.width * blade,
                    height = sword.height * blade, itemDepth = blade, worldLight = true))
            }
            if (draw <= .0) return@buildList
            val face = PortalPartFrame(head, pivot, draw)
            val mouth = portalEase(tick, 18, 34) - portalEase(tick, 40, PARRY) +
                portalEase(tick, 50, 64) - portalEase(tick, 70, FINISH)
            add(face.box("skull", Material.RED_NETHER_BRICKS, .0, .0, .0, .85, .62, .70))
            add(face.box("snout", Material.RED_TERRACOTTA, .0, -.057, .502, .618, .218, .514))
            add(face.box("nose", Material.POLISHED_BLACKSTONE, .0, -.012, muzzle - .051, .558, .186, .102))
            val hinge = face.point(.0, -.198, .247)
            val jaw = PortalPartFrame(hinge, Quaterniond(pivot).rotateX(.10 + .66 * mouth), draw)
            add(jaw.box("jaw", Material.NETHER_WART_BLOCK, .0, -.037, .244, .59, .119, .55))
            add(jaw.box("tongue", Material.PINK_TERRACOTTA, .0, .027, .255, .33, .035, .41))
            for (s in intArrayOf(-1, 1)) {
                add(face.box("eye$s", Material.YELLOW_CONCRETE, s * .314, .091, .285, .237, .115, .169))
                add(face.box("brow$s", Material.NETHER_WART_BLOCK, s * .292, .19, .306, .328, .096, .172))
                add(face.box("fang$s", Material.BONE_BLOCK, s * .232, -.233, .657, .088, .158, .089))
                // The horns sweep back from the temples. The pale tips stay visible at profile.
                val root = face.point(s * .32, .224, -.098)
                val horn = PortalPartFrame(root, Quaterniond(pivot).rotateZ(-s * .52).rotateX(-.76), draw)
                add(horn.box("horn$s", Material.SMOOTH_SANDSTONE, .0, .193, .0, .185, .468, .167))
                add(horn.box("tip$s", Material.GOLD_BLOCK, .0, .497, .0, .10, .183, .092))
            }
            // The neck stays tethered to the opening while the skull whips around to bite.
            val start = face.point(.0, -.078, -.24)
            for (i in 0..3) {
                val u = (i + .5) / 4
                val point = (start - (start - source) * u).offset(dy = sin(PI * u) * draw * (.24 - .52 * recoil))
                val girth = (.62 - .26 * u) * draw
                add(JobPart("neck$i", point, if (i % 2 == 0) Material.CRIMSON_HYPHAE else Material.RED_NETHER_BRICKS,
                    girth, girth, girth, turn, worldLight = true))
            }
            val elapsed = if (tick >= FINISH) tick - FINISH else tick - PARRY
            if (elapsed in 0..8) {
                val t = elapsed / 10.0
                val impact = PortalPartFrame(target, Quaterniond().rotationY(stage.heading), 1.0)
                for (n in 0..4) {
                    val angle = 2 * PI * n / 5 + .21
                    val distance = .08 + .48 * t
                    val spark = impact.point(cos(angle) * distance, sin(angle) * distance - .24 * t * t, .08 + .15 * t)
                    val ray = PortalPartFrame(spark, Quaterniond().rotationY(stage.heading).rotateZ(angle), 1 - t)
                    add(ray.box("spark$n", if (n % 2 == 0) Material.GOLD_BLOCK else Material.SMOOTH_QUARTZ,
                        .0, .0, .0, .234, .069, .075))
                }
            }
        }
        return ArtisanFrame(pose.copy(look = head), parts)
    }
}
