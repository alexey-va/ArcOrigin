package ru.arc.origin

import org.bukkit.World
import org.joml.Vector3f
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.abs

internal data class BankBubbleLayout(
    val headGap: Double = .075, val cashierNameTop: Double = 2.26, val scale: Double = .85,
)

internal class BankSpeechLine(
    val owner: UUID, val text: String, val ticks: Int, val start: Int, val layout: BankBubbleLayout,
)

/** The tail follows the actual head, including the lean and the shift onto a bench. */
internal fun bankSpeechAnchor(
    id: Int, figure: List<JobPart>, held: List<JobPart>, feet: JobPoint, layout: BankBubbleLayout,
): JobPoint {
    val head = figure.first { it.key == "head" }
    var crown = head.crownTop()
    for (part in figure) {
        if (part.at.y >= head.at.y && part.key.startsWith("costume-")) crown = maxOf(crown, part.crownTop())
    }
    // Nina's permanent name is drawn by ARC at the Citizens position and grows upwards.
    if (id == Artisan.NINA.id) crown = maxOf(crown, feet.y + layout.cashierNameTop)
    var tail = crown + layout.headGap
    for (part in held) {
        if (part.key != "bank-pick" && part.key != "bank-sword") continue
        // The FIXED sprite can cross the paper at the top of a swing. Its full pixel plane
        // needs to clear the paper, but the small centred tail stays above the speaker.
        val up = part.rotation().conjugate().transform(Vector3f(0f, 1f, 0f))
        val tip = part.at.y + (abs(up.x) * part.width + abs(up.y) * part.height) / 2
        tail = maxOf(tail, tip - .075 * layout.scale)
    }
    return head.at.copy(y = tail)
}

/** The cast owns both displays and their audience. Only a new line changes the component. */
internal class OriginBankSpeech(
    private val id: Int, private val renderer: PaperPacketDisplays, private val world: World,
    private val audience: () -> PacketDisplayAudienceGroup,
) : AutoCloseable {
    private var figure = emptyList<JobPart>()
    private var held = emptyList<JobPart>()
    private lateinit var feet: JobPoint
    private var dirty = false
    private var current: BankSpeechLine? = null
    private var bubble: OriginSpeechBubble? = null
    private var anchor: JobPoint? = null
    val displayCount get() = if (bubble?.visible == true) 2 else 0

    fun follow(figure: List<JobPart>, held: List<JobPart>, feet: JobPoint) {
        this.figure = figure
        this.held = held
        this.feet = feet
        dirty = true
    }

    fun tick(line: BankSpeechLine?, now: Int) {
        val previous = current
        val fresh = previous !== line
        current = line
        if (!fresh && bubble == null) return
        try {
            if (line == null || figure.isEmpty()) return retire()
            val remaining = line.ticks - (now - line.start)
            if (remaining <= 0) return retire()
            if (fresh || dirty) {
                dirty = false
                val at = bankSpeechAnchor(id, figure, held, feet, line.layout)
                if (previous != null && previous.layout.scale != line.layout.scale) retire()
                if (bubble == null) {
                    bubble = OriginSpeechBubble(renderer, at.inWorld(world), audience(),
                        magnification = line.layout.scale.toFloat(), moveTicks = OriginArtisan.FRAME, tailX = 0f)
                    anchor = at
                } else if (anchor?.near(at, .02) != true) {
                    bubble?.move(at.inWorld(world))
                    anchor = at
                }
            }
            val paper = bubble ?: return
            if (fresh) paper.say(line.text, remaining) else repeat(OriginArtisan.FRAME) { paper.tick() }
        } catch (failure: Exception) {
            // A broken visual must not stop the cashier's click target or retry on every pose.
            try { retire() } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            warn("ORIGIN_SCENE phase=BANK_SPEECH_FAILED npc={}", id, failure)
        }
    }

    private fun retire() {
        val previous = bubble
        bubble = null
        anchor = null
        previous?.close()
    }

    override fun close() {
        current = null
        figure = emptyList()
        held = emptyList()
        retire()
    }
}
