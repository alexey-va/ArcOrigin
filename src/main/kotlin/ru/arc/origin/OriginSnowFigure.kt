package ru.arc.origin

import org.bukkit.Material
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal enum class SnowPiece { LEFT_EYE, RIGHT_EYE, NOSE, LEFT_ARM, RIGHT_ARM, HAT, SCARF }

/** Everything, including the private sockets, is measured in diameters of the bottom ball. */
internal object OriginSnowFigure {
    private val required = setOf(
        SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE, SnowPiece.NOSE, SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM,
    )
    private const val HEAD = 1.70
    private const val HEAD_SIZE = .64
    private const val POM = 2.275
    private const val POM_SIZE = .21

    fun complete(installed: Set<SnowPiece>) = installed.containsAll(required)
    fun height(diameter: Double) = diameter * (HEAD + HEAD_SIZE / 2)
    fun heightWithHat(diameter: Double) = diameter * (POM + POM_SIZE / 2)

    // Crossed stepped sections round off the corners without overlapping faces on the same plane.
    private val shell = listOf(
        JobPoint(.648, .648, .648),
        JobPoint(.879, .590, .396), JobPoint(.865, .407, .594),
        JobPoint(.394, .879, .586), JobPoint(.593, .865, .429),
        JobPoint(.582, .395, .879), JobPoint(.409, .583, .865),
        JobPoint(1.0, .324, .336), JobPoint(.336, 1.0, .324), JobPoint(.324, .336, 1.0),
    )

    private fun MutableList<JobPart>.sphere(key: String, at: JobPoint, size: Double, yaw: Double, spin: Double = .0) {
        for ((i, shape) in shell.withIndex()) {
            add(JobPart("$key-$i", at, Material.SNOW_BLOCK, shape.x * size, shape.y * size, shape.z * size,
                yaw, pitch = spin, worldLight = true))
        }
    }

    fun ball(base: JobPoint, diameter: Double, yaw: Double, spin: Double): List<JobPart> = buildList {
        val c = abs(cos(spin))
        val s = abs(sin(spin))
        // The lowest corner changes as the stepped shell rolls.
        val lift = shell.maxOf { c * it.y + s * it.z } * diameter / 2
        sphere("base", base.offset(dy = lift), diameter, yaw, spin)
        val fleck = first().localPoint(-.205 * diameter, .065 * diameter, .440 * diameter)
        add(JobPart("frost", fleck, Material.PACKED_ICE, .078 * diameter, .078 * diameter, .023 * diameter,
            yaw, pitch = spin, worldLight = true))
    }

    private fun JobPoint.place(base: JobPoint, diameter: Double, yaw: Double): JobPoint {
        val c = cos(yaw)
        val s = sin(yaw)
        return base.offset((x * c + z * s) * diameter, y * diameter, (z * c - x * s) * diameter)
    }

    private fun SnowPiece.anchor() = when (this) {
        SnowPiece.LEFT_EYE -> JobPoint(-.141, 1.765, .337)
        SnowPiece.RIGHT_EYE -> JobPoint(.141, 1.765, .337)
        SnowPiece.NOSE -> JobPoint(.0, 1.665, .396)
        SnowPiece.LEFT_ARM -> JobPoint(-.428, 1.222, .040)
        SnowPiece.RIGHT_ARM -> JobPoint(.428, 1.201, .040)
        SnowPiece.HAT -> JobPoint(.0, 2.037, .032)
        SnowPiece.SCARF -> JobPoint(.0, 1.432, .331)
    }

    fun socket(base: JobPoint, diameter: Double, yaw: Double, part: SnowPiece) =
        part.anchor().place(base, diameter, yaw)

    fun markers(base: JobPoint, diameter: Double, yaw: Double, missing: Set<SnowPiece>): List<JobPart> =
        missing.map { piece ->
            val size = when (piece) {
                SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE -> JobPoint(.094, .102, .077)
                SnowPiece.NOSE -> JobPoint(.106, .105, .136)
                SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM -> JobPoint(.152, .101, .116)
                SnowPiece.HAT -> JobPoint(.241, .123, .218)
                SnowPiece.SCARF -> JobPoint(.230, .113, .089)
            }
            JobPart("socket-$piece", socket(base, diameter, yaw, piece), Material.BLUE_ICE,
                size.x * diameter, size.y * diameter, size.z * diameter, yaw,
                glow = OriginJobFocus.NEXT, target = piece.ordinal)
        }

    fun body(base: JobPoint, diameter: Double, yaw: Double, installed: Set<SnowPiece>): List<JobPart> = buildList {
        fun at(x: Double, y: Double, z: Double) = JobPoint(x, y, z).place(base, diameter, yaw)
        fun box(key: String, material: Material, center: JobPoint, w: Double, h: Double, d: Double,
                turn: Double = .0, pitch: Double = .0) {
            add(JobPart(key, center, material, w * diameter, h * diameter, d * diameter, yaw + turn,
                pitch = pitch, worldLight = true))
        }
        sphere("base", at(.0, .50, .0), diameter, yaw)
        sphere("chest", at(.0, 1.15, .0), diameter * .80, yaw)
        sphere("head", at(.0, HEAD, .032), diameter * HEAD_SIZE, yaw)

        fun twig(key: String, from: JobPoint, to: JobPoint, width: Double) {
            val delta = to - from
            val horizontal = hypot(delta.x, delta.z)
            val mid = to - delta * .5
            box(key, Material.STRIPPED_SPRUCE_WOOD, at(mid.x, mid.y, mid.z), width, width,
                hypot(horizontal, delta.y) + .014, atan2(delta.x, delta.z), atan2(-delta.y, horizontal))
        }
        for (side in intArrayOf(-1, 1)) {
            val eye = if (side < 0) SnowPiece.LEFT_EYE else SnowPiece.RIGHT_EYE
            if (eye in installed) {
                box("eye-$side", Material.POLISHED_BLACKSTONE, socket(base, diameter, yaw, eye), .094, .104, .075)
                box("glint-$side", Material.WHITE_CONCRETE, at(.141 * side - .018, 1.785, .375), .026, .027, .011)
            }
            val arm = if (side < 0) SnowPiece.LEFT_ARM else SnowPiece.RIGHT_ARM
            if (arm in installed) {
                val shoulder = JobPoint(.319 * side, 1.166, .028)
                val wrist = JobPoint(.779 * side, if (side < 0) 1.408 else 1.314, .080)
                twig("arm-$side", shoulder, wrist, .067)
                twig("fork-$side", wrist, wrist.offset(.203 * side, .044, .049), .047)
                twig("sprig-$side", wrist, wrist.offset(.073 * side, .194, -.056), .042)
            }
        }
        if (SnowPiece.NOSE in installed) {
            box("carrot", Material.ORANGE_CONCRETE, socket(base, diameter, yaw, SnowPiece.NOSE), .118, .114, .142, pitch = -.12)
            box("carrot-mid", Material.ORANGE_WOOL, at(.0, 1.678, .503), .081, .079, .102, pitch = -.12)
            box("carrot-tip", Material.ORANGE_CONCRETE, at(.0, 1.688, .576), .044, .043, .070, pitch = -.12)
        }
        if (complete(installed)) {
            for (i in -2..2) {
                box("smile-$i", Material.POLISHED_BLACKSTONE, at(.062 * i, 1.544 + .011 * i * i, .320), .042, .039, .042)
            }
            for (i in -1..1) {
                box("button-$i", Material.POLISHED_BLACKSTONE, at(.0, 1.15 + .178 * i, if (i == 0) .408 else .356),
                    .071, .073, .045)
            }
        }
        val red = Material.RED_WOOL
        val white = Material.WHITE_WOOL
        if (SnowPiece.HAT in installed) {
            box("brim", white, at(.0, 1.907, .032), .632, .102, .425)
            box("cuff", white, at(.0, 1.907, .032), .456, .108, .610)
            box("beanie", red, at(.0, 2.009, .032), .576, .138, .402)
            box("crown", red, at(.0, 2.009, .032), .431, .142, .554)
            box("fold", red, at(.048, 2.112, .017), .432, .091, .418)
            box("knot", red, at(.112, 2.176, .008), .264, .070, .257)
            box("pom", white, at(.155, POM, .0), .181, POM_SIZE, .183)
            box("puff", white, at(.155, POM, .0), .223, .135, .215)
        }
        if (SnowPiece.SCARF in installed) {
            box("scarf", red, at(.0, 1.434, .013), .716, .126, .463)
            box("collar", red, at(.0, 1.434, .013), .482, .132, .701)
            box("wrap", red, at(-.194, 1.406, .347), .189, .152, .111)
            box("tail", red, at(-.183, 1.210, .398), .147, .391, .070, pitch = -.266)
            box("stripe", white, at(-.183, 1.078, .434), .151, .048, .075, pitch = -.266)
            box("fringe", red, at(-.183, .995, .457), .158, .078, .073, pitch = -.266)
        }
    }
}
