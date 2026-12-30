package ru.arc.origin

import org.bukkit.Material
import org.joml.Quaterniond
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A packet of three cards turns face up. The centre pip springs out, beats twice and seats itself again. */
internal class OriginCasinoCards(private val stage: PortalStage, private val height: Double, private val front: Double) {
    companion object { const val DURATION = 124 }

    fun frame(tick: Int): List<JobPart> = buildList {
        val draw = portalEase(tick, 0, 14) - portalEase(tick, 110, DURATION)
        if (draw <= .0) return@buildList
        val fan = portalEase(tick, 10, 30) - portalEase(tick, 94, 114)
        val lift = portalEase(tick, 44, 58) - portalEase(tick, 72, 84)
        val beat = sin(PI * (tick - 58) / 7.0)
        val pulse = if (tick in 58..72) beat * beat else .0
        for (i in -1..1) {
            val side = abs(i)
            val delay = (i + 1) * 3
            val turn = portalEase(tick, 26 + delay, 38 + delay) - portalEase(tick, 84, 96)
            val spread = i * fan
            val center = stage.point(1.04 * spread, height + fan * (.25 - .15 * side) + .19 * (1 - draw),
                draw * (front + .165 * (1 - side) + .155 * minOf(i, 0)))
            val rot = Quaterniond().rotationY(stage.heading - .18 * spread).rotateX(.14)
                .rotateZ(-.32 * spread).rotateY(PI * (1 - turn))
            val card = PortalPartFrame(center, rot, draw)
            // Offset the three cards in depth so that the faces never cross while shuffling.
            add(card.box("$i-rim", Material.GOLD_BLOCK, .0, .0, .0, .79, 1.105, .042))
            add(card.box("$i-face", Material.SMOOTH_QUARTZ, .0, .0, .023, .736, 1.051, .012))
            add(card.box("$i-back", Material.RED_WOOL, .0, .0, -.024, .715, 1.03, .014))
            val stamp = PortalPartFrame(center, Quaterniond(rot).rotateZ(PI / 4), draw)
            add(stamp.box("$i-foil", Material.GOLD_BLOCK, .0, .0, -.034, .214, .214, .012))
            val ink = if (i == -1) Material.BLACK_CONCRETE else Material.RED_CONCRETE
            for (end in intArrayOf(-1, 1)) {
                add(card.box("$i-corner$end", ink, .275 * end, -.422 * end, .034, .078, .106, .012))
            }
            when (i) {
                -1 -> {
                    add(card.box("club-top", ink, .0, .126, .037, .172, .166, .022))
                    add(card.box("club-stem", ink, .0, -.09, .038, .103, .278, .024))
                    for (n in intArrayOf(-1, 1)) {
                        add(card.box("club-$n", ink, .133 * n, -.009, .040, .182, .168, .023))
                    }
                }
                1 -> {
                    add(stamp.box("1-diamond", ink, .0, .0, .039, .30, .30, .028))
                }
                else -> {
                    val at = card.point(.0, .37 * lift + .045 * pulse, .039 + .64 * lift)
                    val spin = if (tick in 49..61) 2 * PI * portalEase(tick, 48, 62) else .0
                    val heart = PortalPartFrame(at, Quaterniond(rot).rotateY(spin),
                        draw * (1 + .65 * lift + .34 * pulse))
                    val depth = .028 + .078 * lift
                    for (n in intArrayOf(-1, 1)) {
                        add(heart.box("heart-lobe$n", ink, .119 * n, .118, .0, .156, .089, depth))
                    }
                    add(heart.box("heart-wide", ink, .0, .0, .0, .473, .15, depth))
                    add(heart.box("heart-mid", ink, .0, -.112, .0, .316, .076, depth))
                    add(heart.box("heart-tip", ink, .0, -.187, .0, .158, .076, depth))
                }
            }
        }
    }
}
