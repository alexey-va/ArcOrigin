package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The passenger and the wooden arm turn about the same vertical spindle. */
internal object PillorySpin {
    const val DURATION = 40
    private const val HEIGHT = 1.15
    private const val REACH = .88

    private fun pivot(feet: Location, tick: Int): Location = feet.clone().apply {
        if (tick in 1 until DURATION) {
            val t = tick.toDouble() / DURATION
            yaw += (360 * t * t * (3 - 2 * t)).toFloat()
        }
    }

    fun seat(feet: Location, tick: Int): Location = pivot(feet, tick).apply {
        val angle = Math.toRadians(yaw.toDouble())
        add(-REACH * sin(angle), HEIGHT, REACH * cos(angle))
    }

    fun frame(feet: Location, tick: Int): List<JobPart> {
        val base = PilloryModel(feet).apply {
            box("plinth", Material.STONE_BRICKS, .0, .08, .0, 1.18, .16, 1.18)
            box("socket", timber, .0, .455, .0, .39, .59, .39)
            box("shoe", band, .0, .226, .0, .548, .132, .548)
            for (i in 0..3) {
                val turn = i * PI / 2
                box("brace$i", board, .342 * sin(turn), .42, .342 * cos(turn),
                    .154, .647, .132, turn, -.55)
            }
            box("bearing", band, .0, .716, .0, .564, .132, .564)
            box("washer", Material.GOLD_BLOCK, .0, .802, .0, .481, .04, .481)
            box("post", timber, .0, 1.746, .0, .252, 1.402, .252)
            box("ring", band, .0, 1.112, .0, .46, .134, .46)
            box("neck", band, .0, 2.346, .0, .327, .116, .327)
            box("cap", Material.RED_WOOL, .0, 2.465, .0, .469, .122, .469)
            box("crown", Material.GOLD_BLOCK, .0, 2.57, .0, .346, .088, .346)
            box("finial", Material.GOLD_BLOCK, .0, 2.692, .0, .177, .156, .177, PI / 4)
        }

        val rotor = PilloryModel(pivot(feet, tick)).apply {
            box("hub", band, .0, .9335, .0, .419, .223, .419)
            box("arm", timber, .0, .92, .0, .228, .18, 2.274)
            box("seat", board, .0, HEIGHT - .07, REACH, 1.12, .14, .64)
            box("back", timber, .0, 1.356, .533, .956, .524, .128)
            box("apron", band, .0, 1.063, 1.197, 1.137, .146, .056)
            box("brass", Material.GOLD_BLOCK, .0, 1.063, 1.239, .214, .119, .042)
            for (side in listOf(-1, 1)) {
                box("grip$side", band, side * .521, 1.241, .833, .078, .182, .527)
                box("rivet$side", steel, side * .488, 1.063, 1.238, .062, .062, .037)
            }

            // The notched pennant hangs off the far side of the crossbar, clear of the arm.
            box("standard", timber, .0, 1.253, -1.098, .136, .562, .155)
            box("crossbar", board, .0, 1.58, -1.185, 1.43, .12, .204)
            for (side in listOf(-1, 1)) {
                box("ferrule$side", Material.GOLD_BLOCK, side * .725, 1.58, -1.185, .091, .164, .229)
            }
            for (i in -2..2) {
                val length = .72 + .18 * abs(i)
                val cloth = if (abs(i) == 1) Material.YELLOW_WOOL else Material.RED_WOOL
                box("stripe$i", cloth, i * .264, 1.52 - length / 2, -1.235, .264, length, .073)
            }
        }
        return base.parts.apply { addAll(rotor.parts) }
    }
}
