package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.entity.Display
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays

/** One replaceable, camera-facing reaction beside the head. It shares the flight ticker. */
internal class PilloryImpact(
    private val renderer: PaperPacketDisplays,
    feet: Location,
    kind: PilloryKind,
    private val hitLine: (PilloryThrow, String?) -> String,
) : AutoCloseable {
    private val anchor = feet.clone().add(feet.direction.multiply(1.04))
        .add(0.0, if (kind == PilloryKind.HANGING) 2.90 else 1.85, 0.0)
    private var display: PacketTextDisplay? = null
    private val previous = mutableMapOf<PilloryThrow, String>()
    private var age = 0

    fun show(item: PilloryThrow) {
        val line = hitLine(item, previous[item])
        val color = if (item == PilloryThrow.TOMATO) 0xFF7865 else 0xFFCF70
        val text = Component.text(line, TextColor.color(color), TextDecoration.BOLD)
        val label = display?.also { it.text(text) } ?: renderer.spawnText(anchor, text).also {
            display = it
            it.billboard = Display.Billboard.CENTER
            it.isShadowed = true
            it.viewRange = PILLORY_VIEW_RANGE
            it.brightness = Display.Brightness(15, 15)
        }
        previous[item] = line
        age = 0
        label.alpha(255)
        label.pose(0, -.88f, 0f, .8f)
    }

    fun tick() {
        val label = display ?: return
        when (++age) {
            1 -> label.pose(3, -1.07f, .055f, 1.16f)
            4 -> label.pose(16, -1.14f, .14f, 1.06f)
            in 20..23 -> label.alpha(50 * (24 - age))
            24 -> close()
        }
    }

    private fun PacketTextDisplay.alpha(value: Int) {
        textOpacity = value.toByte()
        backgroundColor = Color.fromARGB(132 * value / 255, 31, 15, 12)
    }

    private fun PacketTextDisplay.pose(ticks: Int, x: Float, y: Float, size: Float) {
        interpolationDelay = -1
        interpolationDuration = ticks
        transformation = Transformation(Vector3f(x, y, 0f), Quaternionf().rotationZ(.055f), Vector3f(size), Quaternionf())
    }

    override fun close() {
        display?.remove()
        display = null
    }
}
