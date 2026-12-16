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

/** A packet-only prop. It has no player, chair, sentence or persistent state. */
internal class PilloryRelicScene(
    private val renderer: PaperPacketDisplays,
    private val at: Location,
    private val impact: PilloryImpact,
) : AutoCloseable {
    private val scene = OriginJobScene(renderer, requireNotNull(at.world), frameTicks = 1, displayRange = PILLORY_VIEW_RANGE)
    private val marks = ArrayDeque<PilloryThrow>()
    private var title: PacketTextDisplay? = null
    private var age = -1

    fun open(name: String) {
        scene.show(PilloryRelic.frame(at, 0, marks))
        val gold = TextColor.color(0xFFC868)
        val label = Component.text("☠ ", gold)
            .append(Component.text(name, TextColor.color(0xFFEAC3), TextDecoration.BOLD))
            .append(Component.text(" ∞", gold))
        val display = renderer.spawnText(relicImpactAnchor(at), label)
        title = display
        display.apply {
            billboard = Display.Billboard.CENTER
            isShadowed = true
            backgroundColor = Color.fromARGB(148, 25, 16, 11)
            brightness = Display.Brightness(15, 15)
            viewRange = PILLORY_VIEW_RANGE
            transformation = Transformation(Vector3f(0f, .60f, 0f), Quaternionf(), Vector3f(1.14f), Quaternionf())
        }
    }

    fun hit(item: PilloryThrow, at: Location) {
        if (marks.size == 8) marks.removeFirst()
        marks.addLast(item)
        age = 0
        scene.show(PilloryRelic.frame(this.at, age, marks))
        impact.show(item, at)
    }

    fun tick() {
        if (age < 0) return
        impact.tick()
        when (++age) {
            in 1..PilloryRelic.DURATION -> scene.show(PilloryRelic.frame(at, age, marks))
            20 * 30 -> {
                marks.clear()
                scene.show(PilloryRelic.frame(at, 0, marks))
                age = -1
            }
        }
    }

    override fun close() {
        impact.close()
        title?.remove()
        title = null
        scene.close()
    }
}
