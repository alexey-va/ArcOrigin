package ru.arc.origin

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.Path

/** Exports the archived machine geometry and its motion at a two-tick cadence. */
object DecorativeWorkshopPreviewExport {
    @JvmStatic
    fun main(args: Array<String>) {
        val destination = Path.of(args.single())
        val timing = DecorativeWorkshopTiming()
        fun state(machine: DecorativeWorkshopMachine, age: Int): Map<String, Any> {
            val frame = decorativeWorkshopFrame(machine, age.toDouble(), timing)
            return mapOf(
                "id" to "${machine.name.lowercase()}-$age",
                "title" to "${machine.name} · ${frame.phase} · ${age / 20.0} s",
                "role" to "Workshop component · geometry / sampled motion",
                "tick" to age,
                "pieces" to frame.parts,
                "camera" to mapOf(
                    "id" to "player-eye", "position" to mapOf("x" to .15, "y" to 1.62, "z" to -3.4),
                    "target" to mapOf("x" to 0.0, "y" to 1.47, "z" to -.1), "fovDegrees" to 70.0,
                    "near" to .05, "far" to 12.0,
                ),
            )
        }
        val sampleAges = DecorativeWorkshopPhase.entries.flatMap { phase ->
            val start = timing.start(phase)
            val duration = timing.durations[phase.ordinal]
            listOf(start, start + duration / 2)
        } + (timing.start(DecorativeWorkshopPhase.PROCESS) + timing.process * .16).toInt()
        val export = mapOf(
            "source" to "DecorativeWorkshopGeometry.kt, sampled every 2 ticks",
            "states" to DecorativeWorkshopMachine.entries.flatMap { machine -> sampleAges.distinct().sorted().map { state(machine, it) } },
            "animations" to DecorativeWorkshopMachine.entries.associate { machine ->
                machine.name.lowercase() to (0 until timing.total step 2).map { state(machine, it) }
            },
        )
        Files.createDirectories(destination.toAbsolutePath().parent)
        Files.writeString(destination, GsonBuilder().create().toJson(export))
        println("Decorative workshop source preview: $destination; cycle=${timing.total} ticks")
    }
}
