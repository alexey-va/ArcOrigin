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
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays

// Both billboards share one anchor. Different depths let the reply cover the offence
// when the viewer stands close to the piles and looks up at an angle.
internal fun PilloryKind.impactAnchor(feet: Location): Location {
    fun front(distance: Double, height: Double) =
        feet.clone().add(feet.direction.multiply(distance)).add(.0, height, .0)
    return when (this) {
        PilloryKind.STOCKS -> feet.clone().add(.0, 1.95, .0)
        PilloryKind.CAGE -> front(1.12, 3.08)
        PilloryKind.HANGING -> front(.34, 4.93)
        PilloryKind.DUNK -> front(.56, 3.53)
        PilloryKind.SPIN -> front(.56, 2.98)
    }
}

internal val PilloryKind.noticeLift: Float get() = if (this == PilloryKind.STOCKS) .82f else .60f

internal fun relicImpactAnchor(feet: Location) =
    feet.clone().add(feet.direction.multiply(.15)).add(.0, 1.30, .0)

/** One replaceable, camera-facing reaction. It shares the flight ticker. */
internal class PilloryImpact(
    private val renderer: PaperPacketDisplays,
    feet: Location,
    kind: PilloryKind?,
    private val retortLine: (Boolean, String?) -> String,
    private val audience: PacketDisplayAudienceGroup? = null,
    upright: Boolean = false,
    private val hitLine: (PilloryThrow, String?) -> String,
) : AutoCloseable {
    private val anchor = if (upright) feet.clone().add(.0, 2.64, .0)
        else kind?.impactAnchor(feet) ?: relicImpactAnchor(feet)
    private val skeleton = kind == null
    private val besideHead = kind == PilloryKind.STOCKS
    private val reply = PilloryRetort(renderer, anchor, skeleton, reclining = skeleton && !upright, audience = audience)
    private var lastReply: String? = null
    private var pending: Location? = null
    private var reading = 0
    private var display: PacketTextDisplay? = null
    private val previous = mutableMapOf<PilloryThrow, String>()
    private var age = 0

    fun show(item: PilloryThrow, at: Location) {
        // A crowd can hit every five ticks. Give the first reply a chance to appear and be read.
        if (pending != null || reading > 0 || (!skeleton && display != null && age < 12)) return
        reply.close()
        if (skeleton && item == PilloryThrow.MANURE) pending = at.clone()
        val line = hitLine(item, previous[item])
        previous[item] = line
        show(line, if (item == PilloryThrow.TOMATO) 0xFF7865 else 0xFFCF70)
    }

    val canRetort get() = !skeleton && pending == null && reading == 0

    // Let a player choose whether to speak. A quick response waits for the impact word.
    fun retort(at: Location): Boolean {
        if (!canRetort) return false
        if (display != null) pending = at.clone() else say(at)
        return true
    }

    private fun say(at: Location) {
        val line = retortLine(skeleton, lastReply)
        lastReply = line
        reading = 20
        reply.say(line, at)
    }

    fun splash() {
        if (pending != null || reading > 0) return
        close()
        show("Плюх!", 0x79DEFF)
    }

    fun mutter(page: PilloryPage, at: Location) {
        if (display == null && reading == 0) reply.say(page.text, at, page.ticks)
    }

    private fun show(line: String, color: Int) {
        val text = Component.text(line, TextColor.color(color), TextDecoration.BOLD)
        val label = display?.also { it.text(text) } ?: renderer.spawnText(anchor, text).also {
            display = it
            it.audienceGroup = audience
            it.billboard = Display.Billboard.CENTER
            it.isShadowed = true
            it.viewRange = if (audience == null) PILLORY_VIEW_RANGE else PLAZA_PART_RANGE
            it.brightness = Display.Brightness(15, 15)
        }
        age = 0
        label.alpha(255)
        label.pose(0, -.88f, 0f, .8f)
    }

    fun tick() {
        if (reading > 0) reading--
        reply.tick()
        val label = display ?: return
        val lifetime = if (pending == null) 24 else 26
        when (++age) {
            1 -> label.pose(3, -1.07f, .055f, 1.16f)
            4 -> label.pose(16, -1.14f, .14f, 1.06f)
            in (lifetime - 4) until lifetime -> label.alpha(50 * (lifetime - age))
            lifetime -> {
                val at = pending ?: return close()
                pending = null
                label.remove()
                display = null
                say(at)
            }
        }
    }

    private fun PacketTextDisplay.alpha(value: Int) {
        textOpacity = value.toByte()
        backgroundColor = Color.fromARGB(132 * value / 255, 31, 15, 12)
    }

    private fun PacketTextDisplay.pose(ticks: Int, x: Float, y: Float, size: Float) {
        interpolationDelay = -1
        interpolationDuration = ticks
        val offset = Vector3f(if (besideHead) x else 0f, y, 0f)
        transformation = Transformation(offset, Quaternionf().rotationZ(.055f), Vector3f(size), Quaternionf())
    }

    override fun close() {
        pending = null
        reading = 0
        reply.close()
        display?.remove()
        display = null
    }
}
