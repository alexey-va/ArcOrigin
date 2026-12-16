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
    monologue: List<List<String>>,
) : AutoCloseable {
    private val scene = OriginJobScene(renderer, requireNotNull(at.world), frameTicks = 1, displayRange = PILLORY_VIEW_RANGE)
    private val marks = ArrayDeque<PilloryThrow>()
    private val story = PilloryMonologue(monologue)
    private var title: PacketTextDisplay? = null
    private var age = -1
    var muted = false
        set(value) {
            if (field == value) return
            field = value
            title?.isVisibleByDefault = !value
            if (value) {
                story.interrupt()
                impact.close()
            }
        }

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
        story.interrupt()
        if (marks.size == 8) marks.removeFirst()
        marks.addLast(item)
        age = 0
        scene.show(PilloryRelic.frame(this.at, age, marks))
        if (!muted) impact.show(item, at)
    }

    fun tick() {
        if (!muted) {
            impact.tick()
            story.tick { at.world?.getNearbyPlayers(at, 10.0)?.isNotEmpty() == true }?.let {
                impact.mutter(it, PilloryRelic.head(at))
            }
        }
        if (age < 0) return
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

/** Play one passage at a time. The same ticker owns hit reactions, so there is no queued callback after close. */
internal class PilloryMonologue(private val episodes: List<List<String>>) {
    private var episode = 0
    private var page = 0
    private var wait = 20 * 10
    private var speaking = 0

    fun interrupt() {
        if (speaking > 0) {
            speaking = 0
            wait = 20 * 10
        } else {
            wait = maxOf(wait, 20 * 10)
        }
    }

    inline fun tick(nearby: () -> Boolean): String? {
        // Advance only after the bubble finishes, so an interrupted last line can also be replayed.
        if (speaking > 0 && --speaking == 0 && ++page == episodes[episode].size) {
            page = 0
            episode = (episode + 1) % episodes.size
        }
        if (episodes.isEmpty() || --wait > 0) return null
        if (!nearby()) {
            episode = 0
            page = 0
            wait = 20 * 5
            return null
        }
        val passage = episodes[episode]
        speaking = PILLORY_REPLY_TICKS
        wait = if (page == passage.lastIndex) (35..55).random() * 20 else 50
        return passage[page]
    }
}
