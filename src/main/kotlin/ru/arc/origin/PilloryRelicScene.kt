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
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.DialogTextLayout

/** A packet-only prop. It has no player, chair, sentence or persistent state. */
internal class PilloryRelicScene(
    private val renderer: PaperPacketDisplays,
    private val at: Location,
    private val impact: PilloryImpact,
    monologue: List<List<String>>,
    private val fixture: PilloryDisplayFixture,
    private val winter: Boolean = false,
    upright: Boolean = false,
) : AutoCloseable {
    // Keep the large, fixed yoke out of the per-tick jaw animation. Both share one sightline.
    private val stocks = if (upright) OriginJobScene(renderer, requireNotNull(at.world), 0,
        displayRange = PLAZA_PART_RANGE, blockBounds = fixture.bounds) { fixture.audience } else null
    private val marks = ArrayDeque<PilloryThrow>()
    private val story = PilloryMonologue(monologue, ::showSource)
    private var nameplate: Component = Component.empty()
    private var attribution: Component = Component.empty()
    private var attributionSize = 1.14f
    private var title: PacketTextDisplay? = null
    private var age = -1
    private var recall: (() -> Unit)? = null
    val headAway get() = recall != null
    private val quiet get() = muted || headAway
    // The reclining figure only goes quiet. The one in stocks leaves the stage entirely.
    var muted = upright
        set(value) {
            if (field == value) return
            field = value
            if (value && headAway) returnHead() else updateVoice()
            val body = stocks ?: return
            if (!value) {
                try {
                    body.show(PilloryRelic.stocksBody(at))
                    render()
                    return
                } catch (failure: Exception) {
                    // A missing decoration must not prevent a real prisoner's release.
                    field = true
                    warn("ORIGIN_PILLORY phase=STOCKS_PROP_FAILED", failure)
                }
            }
            marks.clear()
            age = -1
            fixture.scene.close()
            body.close()
        }

    private fun updateVoice() {
        title?.isVisibleByDefault = !quiet
        if (quiet) {
            story.interrupt()
            impact.close()
        }
    }

    // The exhibit can become occupied in the middle of a pass. Reclaim the one prop immediately.
    fun borrowHead(onRecall: () -> Unit): Boolean {
        if (stocks != null || quiet || age in 0 until PilloryRelic.DURATION) return false
        recall = onRecall
        updateVoice()
        render()
        return true
    }

    fun returnHead() {
        val release = recall ?: return
        recall = null
        release()
        render()
        updateVoice()
    }

    private fun render() = fixture.scene.show(
        if (stocks == null) PilloryRelic.frame(at, age, marks, withSkull = !headAway, winter = winter)
        else PilloryRelic.stocksFace(at, age, marks, winter)
    )

    private fun showSource(quoting: Boolean, twoLines: Boolean) {
        val display = title ?: return
        display.text(if (quoting) attribution else nameplate)
        val size = if (quoting) attributionSize else 1.14f
        // TextDisplay grows upwards. A second row at maximum scale adds 10 * 1.16 / 40 blocks.
        val lift = if (twoLines) .89f else .60f
        display.transformation = Transformation(Vector3f(0f, lift, 0f), Quaternionf(), Vector3f(size), Quaternionf())
    }

    fun open(name: String) {
        render()
        val gold = TextColor.color(0xFFC868)
        val actor = Component.text(name, TextColor.color(0xFFEAC3), TextDecoration.BOLD)
        nameplate = Component.text("☠ ", gold).append(actor).append(Component.text(" ∞", gold))
        attribution = Component.empty().append(actor).append(Component.text(" · из письма бывшей", gold))
        val width = DialogTextLayout.naturalWidth(attribution) ?: 200
        attributionSize = minOf(1.14f, 160f / (width + 2))
        val display = renderer.spawnText(relicImpactAnchor(at), nameplate)
        title = display
        display.apply {
            audienceGroup = fixture.audience
            lineWidth = 512
            billboard = Display.Billboard.CENTER
            isShadowed = true
            backgroundColor = Color.fromARGB(148, 25, 16, 11)
            brightness = Display.Brightness(15, 15)
            // The higher nameplate must disappear before the figure, even at 50% entity distance.
            viewRange = PILLORY_VIEW_RANGE
            transformation = Transformation(Vector3f(0f, .60f, 0f), Quaternionf(), Vector3f(1.14f), Quaternionf())
        }
    }

    fun hit(item: PilloryThrow, at: Location) {
        if (stocks != null && muted) return
        story.interrupt()
        if (marks.size == 8) marks.removeFirst()
        marks.addLast(item)
        age = 0
        render()
        if (!quiet) impact.show(item, at)
    }

    fun tick() {
        if (!quiet) {
            impact.tick()
            story.tick { at.world?.getNearbyPlayers(at, 10.0)?.isNotEmpty() == true }?.let {
                impact.mutter(it, PilloryRelic.head(at))
            }
        }
        if (age < 0) return
        when (++age) {
            in 1..PilloryRelic.DURATION -> if (!headAway) render()
            20 * 30 -> {
                marks.clear()
                render()
                age = -1
            }
        }
    }

    override fun close() {
        val release = recall
        recall = null
        release?.invoke()
        impact.close()
        title?.remove()
        title = null
        stocks?.close()
        fixture.close()
    }
}

internal data class PilloryPage(val text: String, val quoted: Boolean) {
    val twoLines = '\n' in text
    val ticks = if (twoLines) 60 else PILLORY_REPLY_TICKS
}

// A quote can end on an odd line. Start the skeleton's aside on fresh paper.
internal fun pilloryPages(lines: List<String>): List<PilloryPage> {
    val split = if (lines.firstOrNull()?.startsWith('«') == true) lines.indexOfFirst { it.endsWith('»') } + 1 else 0
    fun pages(part: List<String>, quoted: Boolean) = part.chunked(2) { PilloryPage(it.joinToString("\n"), quoted) }
    return pages(lines.take(split), true) + pages(lines.drop(split), false)
}

/** The same ticker owns hit reactions, so there is no queued callback after close. */
internal class PilloryMonologue(
    episodes: List<List<String>>,
    private val showSource: (Boolean, Boolean) -> Unit = { _, _ -> },
) {
    private val passages = episodes.filter { it.isNotEmpty() }.map(::pilloryPages)
    private var quoting = false
    private var raised = false
    private var episode = 0
    private var page = 0
    private var wait = 20 * 10
    private var speaking = 0

    // Hold the heading still across the four-tick pause between similar pages.
    private fun caption(next: PilloryPage? = null) {
        val quoted = next?.quoted == true
        val tall = next?.twoLines == true
        if (quoted == quoting && tall == raised) return
        quoting = quoted
        raised = tall
        showSource(quoted, tall)
    }

    fun interrupt() {
        caption()
        wait = if (speaking > 0) 20 * 10 else maxOf(wait, 20 * 10)
        speaking = 0
    }

    inline fun tick(nearby: () -> Boolean): PilloryPage? {
        // Only commit a page after its bubble finishes. An interrupted page replays in full.
        if (speaking > 0 && --speaking == 0) {
            val passage = passages[episode]
            caption(passage.getOrNull(++page))
            if (page == passage.size) {
                page = 0
                episode = (episode + 1) % passages.size
            }
        }
        if (passages.isEmpty() || --wait > 0) return null
        if (!nearby()) {
            caption()
            episode = 0
            page = 0
            wait = 20 * 5
            return null
        }
        val passage = passages[episode]
        val next = passage[page]
        caption(next)
        speaking = next.ticks
        wait = if (page == passage.lastIndex) (35..55).random() * 20 else speaking + 4
        return next
    }
}
