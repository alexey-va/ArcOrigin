package ru.arc.origin

import org.bukkit.Material
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal enum class SnowPiece { LEFT_EYE, RIGHT_EYE, NOSE, LEFT_ARM, RIGHT_ARM, HAT, SCARF }

/** Actual rolled diameters, bottom first. Only the smaller ball determines how far two neighbours nest. */
internal data class SnowStack(val sizes: List<Double>) {
    init {
        require(sizes.size in 1..3 && sizes.all { it in .70..1.90 })
    }

    val centers: List<Double> = buildList {
        var top = .0
        for ((i, size) in sizes.withIndex()) {
            if (i > 0) top -= .20 * minOf(size, sizes[i - 1])
            add(top + size / 2)
            top += size
        }
    }
    val widest = sizes.max()
    val head = sizes.last()
    val headY = centers.last()
    private val torsoIndex = (sizes.lastIndex - 1).coerceAtLeast(0)
    val torso = sizes[torsoIndex]
    val torsoY = centers[torsoIndex]
    val height = headY + head / 2
    val heightWithHat = if (sizes.size == 1) height else height + .5625 * head
    val armReach = if (sizes.size == 1) head / 2 else 1.28 * torso

    val neckY = (torsoY + torso / 2 + headY - head / 2) / 2
    val collarRadius = maxOf(.365 * minOf(head, torso), .321 * torso, .281 * head)
    private val faceScale = head / .64
    private val armScale = torso / .80

    fun scale(piece: SnowPiece) = when (piece) {
        SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM -> armScale
        SnowPiece.SCARF -> minOf(head, torso) / .72
        else -> faceScale
    }

    fun face(x: Double, y: Double, z: Double) = JobPoint(x * faceScale, headY + y * faceScale, z * faceScale)
    fun chest(x: Double, y: Double, z: Double) = JobPoint(x * armScale, torsoY + y * armScale, z * armScale)
}

internal object OriginSnowFigure {
    private val required = setOf(
        SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE, SnowPiece.NOSE, SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM,
    )

    fun complete(installed: Set<SnowPiece>) = installed.containsAll(required)

    // Crossed stepped sections round off the corners without overlapping faces on the same plane.
    private val shell = listOf(
        JobPoint(.648, .648, .648),
        JobPoint(.879, .590, .396), JobPoint(.865, .407, .594),
        JobPoint(.394, .879, .586), JobPoint(.593, .865, .429),
        JobPoint(.582, .395, .879), JobPoint(.409, .583, .865),
        JobPoint(1.0, .324, .336), JobPoint(.336, 1.0, .324), JobPoint(.324, .336, 1.0),
    )

    // Reserve room for a full turn. A corner of a stepped section can reach above the unturned ball.
    private val fullTurn = shell.maxOf { hypot(it.y, it.z) }
    fun rollingHeight(diameter: Double) = diameter * fullTurn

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

    private fun JobPoint.place(base: JobPoint, yaw: Double): JobPoint {
        val c = cos(yaw)
        val s = sin(yaw)
        return base.offset(x * c + z * s, y, z * c - x * s)
    }

    private fun SnowStack.shoulder(side: Int) = chest(.319 * side, .016, .028)
    private fun SnowStack.wrist(side: Int) = chest(.779 * side, if (side < 0) .258 else .164, .080)

    private fun SnowStack.armSocket(side: Int): JobPoint {
        val root = shoulder(side)
        val branch = wrist(side) - root
        // Aim further along the branch when an oversized head and its scarf hide the shoulder.
        val x = maxOf(.457 * scale(SnowPiece.LEFT_ARM), 1.22 * collarRadius)
        return root - branch * ((abs(root.x) - x) / abs(branch.x))
    }

    private fun SnowStack.anchor(piece: SnowPiece) = when (piece) {
        SnowPiece.LEFT_EYE -> face(-.141, .065, .305)
        SnowPiece.RIGHT_EYE -> face(.141, .065, .305)
        SnowPiece.NOSE -> face(.0, -.035, .364)
        SnowPiece.LEFT_ARM -> armSocket(-1)
        SnowPiece.RIGHT_ARM -> armSocket(1)
        // A tall stack is seen from below. Keep the hat target clear of the carrot.
        SnowPiece.HAT -> face(.116, .337, .249)
        SnowPiece.SCARF -> JobPoint(.0, neckY, collarRadius - .015 * scale(piece))
    }

    fun socket(base: JobPoint, stack: SnowStack, yaw: Double, part: SnowPiece) =
        stack.anchor(part).place(base, yaw)

    fun markers(base: JobPoint, stack: SnowStack, yaw: Double, missing: Set<SnowPiece>): List<JobPart> {
        if (stack.sizes.size == 1) return emptyList()
        return missing.map { marker(base, stack, yaw, it) }
    }

    fun marker(base: JobPoint, stack: SnowStack, yaw: Double, piece: SnowPiece): JobPart {
        val size = when (piece) {
            SnowPiece.LEFT_EYE, SnowPiece.RIGHT_EYE -> JobPoint(.094, .102, .077)
            SnowPiece.NOSE -> JobPoint(.106, .105, .136)
            SnowPiece.LEFT_ARM, SnowPiece.RIGHT_ARM -> JobPoint(.152, .101, .116)
            SnowPiece.HAT -> JobPoint(.187, .119, .117)
            SnowPiece.SCARF -> JobPoint(.230, .113, .089)
        } * stack.scale(piece)
        return JobPart("socket-$piece", socket(base, stack, yaw, piece), Material.BLUE_ICE,
            size.x, size.y, size.z, yaw, glow = OriginJobFocus.NEXT, target = piece.ordinal)
    }

    fun body(base: JobPoint, stack: SnowStack, yaw: Double, installed: Set<SnowPiece>): List<JobPart> = buildList {
        // Keep the first two handles when another ball joins. Stagger faces even for equal diameters.
        for ((i, size) in stack.sizes.withIndex()) {
            val key = if (i == 0) "base" else "layer-$i"
            sphere(key, base.offset(dy = stack.centers[i]), size, if (i == 1) yaw + .043 else yaw)
        }
        if (stack.sizes.size == 1) return@buildList

        fun box(key: String, material: Material, center: JobPoint, w: Double, h: Double, d: Double,
                turn: Double = .0, pitch: Double = .0) {
            add(JobPart(key, center.place(base, yaw), material, w, h, d, yaw + turn, pitch = pitch, worldLight = true))
        }
        val headScale = stack.scale(SnowPiece.NOSE)
        val armScale = stack.scale(SnowPiece.LEFT_ARM)
        fun face(key: String, material: Material, center: JobPoint, w: Double, h: Double, d: Double, pitch: Double = .0) =
            box(key, material, center, w * headScale, h * headScale, d * headScale, pitch = pitch)

        fun twig(key: String, from: JobPoint, to: JobPoint, width: Double) {
            val d = to - from
            val run = hypot(d.x, d.z)
            box(key, Material.STRIPPED_SPRUCE_WOOD, to - d * .5, width * armScale, width * armScale,
                hypot(run, d.y) + .014 * armScale, atan2(d.x, d.z), atan2(-d.y, run))
        }
        for (side in intArrayOf(-1, 1)) {
            val eye = if (side < 0) SnowPiece.LEFT_EYE else SnowPiece.RIGHT_EYE
            if (eye in installed) {
                face("eye-$side", Material.POLISHED_BLACKSTONE, stack.anchor(eye), .094, .104, .075)
                face("glint-$side", Material.WHITE_CONCRETE, stack.face(.141 * side - .018, .085, .343), .026, .027, .011)
            }
            val arm = if (side < 0) SnowPiece.LEFT_ARM else SnowPiece.RIGHT_ARM
            if (arm in installed) {
                val wrist = stack.wrist(side)
                twig("arm-$side", stack.shoulder(side), wrist, .067)
                twig("fork-$side", wrist, wrist.offset(.203 * side * armScale, .044 * armScale, .049 * armScale), .047)
                twig("sprig-$side", wrist, wrist.offset(.073 * side * armScale, .194 * armScale, -.056 * armScale), .042)
            }
        }
        if (SnowPiece.NOSE in installed) {
            face("carrot", Material.ORANGE_CONCRETE, stack.anchor(SnowPiece.NOSE), .118, .114, .142, -.12)
            face("carrot-mid", Material.ORANGE_WOOL, stack.face(.0, -.022, .471), .081, .079, .102, -.12)
            face("carrot-tip", Material.ORANGE_CONCRETE, stack.face(.0, -.012, .544), .044, .043, .070, -.12)
        }
        if (complete(installed)) {
            for (i in -2..2) {
                face("smile-$i", Material.POLISHED_BLACKSTONE, stack.face(.062 * i, -.156 + .011 * i * i, .288),
                    .042, .039, .042)
            }
            for (i in -1..1) {
                box("button-$i", Material.POLISHED_BLACKSTONE, stack.chest(.0, .178 * i, if (i == 0) .408 else .356),
                    .071 * armScale, .073 * armScale, .045 * armScale)
            }
        }
        val red = Material.RED_WOOL
        val white = Material.WHITE_WOOL
        if (SnowPiece.HAT in installed) {
            face("brim", white, stack.face(.0, .207, .0), .632, .102, .425)
            face("cuff", white, stack.face(.0, .207, .0), .456, .108, .610)
            face("beanie", red, stack.face(.0, .309, .0), .576, .138, .402)
            face("crown", red, stack.face(.0, .309, .0), .431, .142, .554)
            face("fold", red, stack.face(.048, .412, -.015), .432, .091, .418)
            face("knot", red, stack.face(.112, .476, -.024), .264, .070, .257)
            face("pom", white, stack.face(.155, .575, -.032), .181, .210, .183)
            face("puff", white, stack.face(.155, .575, -.032), .223, .135, .215)
        }
        if (SnowPiece.SCARF in installed) {
            val r = stack.collarRadius
            val s = stack.scale(SnowPiece.SCARF)
            val knot = JobPoint(-minOf(.55 * r, .23 * stack.torso), stack.neckY, r + .011 * s)
            val neck = JobPoint(.0, stack.neckY, .0)
            // A slight turn keeps the band off coplanar snow faces for arbitrary diameter ratios.
            box("scarf", red, neck, 2 * r, .103 * s, 1.34 * r, turn = -.038, pitch = .025)
            box("collar", red, neck, 1.37 * r, .109 * s, 2 * r, turn = -.038, pitch = .025)
            box("wrap", red, knot, .184 * s, .135 * s, .111 * s)
            // The tail bends over the shoulder, then hangs free even under an oversized head.
            val drop = stack.neckY - stack.torsoY - .15 * stack.torso
            val out = maxOf(.0, stack.torso * .51 - knot.z)
            val hem = knot.offset(dy = -drop, dz = out)
            box("drape", red, knot.offset(dy = -drop / 2, dz = out / 2), .143 * s,
                hypot(drop, out) + .032 * s, .063 * s, pitch = -atan2(out, drop))
            box("tail", red, hem.offset(dy = -.12 * s), .147 * s, .256 * s, .070 * s)
            box("stripe", white, hem.offset(dy = -.174 * s), .152 * s, .047 * s, .076 * s)
            box("fringe", red, hem.offset(dy = -.259 * s), .158 * s, .078 * s, .074 * s)
        }
    }
}
