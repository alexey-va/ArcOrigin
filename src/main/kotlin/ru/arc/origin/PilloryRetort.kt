package ru.arc.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextReplacementConfig
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Display
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.DialogTextLayout

internal const val PILLORY_REPLY_TICKS = 46

// Minecraft bold repeats the bitmap one pixel to the right, filling the gaps in lowercase ж.
private val readableZhe = TextReplacementConfig.builder()
    .matchLiteral("ж")
    .replacement(Component.text("ж").decoration(TextDecoration.BOLD, false))
    .build()

internal class PilloryRetort(
    renderer: PaperPacketDisplays,
    anchor: Location,
    private val skeleton: Boolean,
    reclining: Boolean = skeleton,
    audience: PacketDisplayAudienceGroup? = null,
) : AutoCloseable {
    private val bubble = OriginSpeechBubble(renderer, anchor, audience, skeleton, reclining)
    private var voice = 0

    fun say(line: String, soundAt: Location, ticks: Int = PILLORY_REPLY_TICKS) {
        val fresh = !bubble.visible
        bubble.say(line, ticks)
        if (fresh) grumble(soundAt)
    }

    private fun grumble(at: Location) {
        val world = at.world ?: return
        if (skeleton) world.playSound(at, Sound.ENTITY_SKELETON_AMBIENT, .3f, 1.24f)
        when (voice++ % 3) {
            0 -> world.playSound(at, Sound.ENTITY_VILLAGER_NO, .39f, 1.24f)
            1 -> world.playSound(at, Sound.ENTITY_PILLAGER_AMBIENT, .32f, 1.38f)
            else -> world.playSound(at, Sound.ENTITY_VILLAGER_AMBIENT, .37f, .91f)
        }
    }

    fun move(at: Location) = bubble.move(at)
    fun tick() = bubble.tick()
    override fun close() = bubble.close()
}

/** Both billboards share the notice plane so the paper and its pixel tail stay joined at any angle. */
internal class OriginSpeechBubble(
    private val renderer: PaperPacketDisplays,
    private val anchor: Location,
    private val audience: PacketDisplayAudienceGroup?,
    coolPaper: Boolean = false,
    private val reclining: Boolean = false,
    private val magnification: Float = 1f,
    private val moveTicks: Int = 0,
    private var tailX: Float = -.10f,
    private val steady: Boolean = false,
) : AutoCloseable {
    private val pair = if (steady) renderer.createPoseGroup() else null
    private val paper = if (coolPaper) 0xE0F2F1 else 0xFFF0C5
    private val ink = TextColor.color(if (coolPaper) 0x172932 else 0x341E17)
    private var body: PacketTextDisplay? = null
    private var tail: PacketTextDisplay? = null
    val visible get() = body != null
    private var size = 1f
    private var age = 0
    private var lifetime = PILLORY_REPLY_TICKS
    private var fadeStep = 0

    fun say(line: String, ticks: Int) {
        lifetime = ticks
        val lines = line.lines()
        val bold = Component.text(lines.joinToString("\n") { " $it " }, ink, TextDecoration.BOLD)
        val text = if ('ж' in line) bold.replaceText(readableZhe) else bold
        // TextDisplay adds a pixel on either side. At 40 px/block, 148 px leaves room between stations.
        val width = DialogTextLayout.naturalWidth(text) ?: (lines.maxOf { it.length } + 2) * 12
        size = minOf(1.16f, 148f / (width + 2))
        // The reclining skeleton's skull is left of centre. Keep the tail on the paper even for a short reply.
        if (reclining) tailX = -minOf(.72f, (width + 2) * size / 40f * .20f)
        if (!visible) {
            body = label(text)
            tail = label(Component.text("▼", TextColor.color(paper))).apply { backgroundColor = Color.fromARGB(0) }
        } else {
            body?.text(text)
        }
        age = 0
        if (steady) {
            pose(0, .96f)
            tick(ticks)
        } else {
            pose(0, .64f)
            alpha(255)
        }
    }

    private fun label(text: Component) = renderer.spawnText(anchor, text).apply {
        audienceGroup = audience
        if (pair != null) {
            poseGroup = pair
            pauseWhenNotObserved = false
        }
        billboard = Display.Billboard.CENTER
        if (moveTicks > 0) teleportDuration = moveTicks
        lineWidth = 512
        viewRange = if (audience == null) PILLORY_VIEW_RANGE else PLAZA_PART_RANGE
        brightness = Display.Brightness(15, 15)
    }

    fun move(at: Location) {
        body?.teleport(at)
        tail?.teleport(at)
    }

    fun tick(remaining: Int = lifetime - age - 1) {
        if (body == null) return
        age = lifetime - remaining
        if (steady) {
            if (remaining <= 0) return close()
            // Only teleportation interpolates. Write signed text opacity and paper ARGB together
            // at fixed size, retaining brightness when a reply replaces a visible line.
            val step = minOf(5, remaining, maxOf(fadeStep, age + 1))
            if (step != fadeStep) {
                fadeStep = step
                alpha(255 - 223 * (5 - step) / 4)
            }
            return
        }
        when (age) {
            1 -> pose(3, 1f)
            4 -> pose(3, .96f)
            in (lifetime - 4) until lifetime -> {
                // Vanilla interpolates text opacity as a signed byte (-1 to 32), unlike the paper's ARGB.
                val step = age - (lifetime - 5)
                pose(0, .96f - .065f * step)
                alpha(255 - 223 * step / 4)
            }
            lifetime -> close()
        }
    }

    private fun alpha(value: Int) {
        body?.textOpacity = value.toByte()
        body?.backgroundColor = Color.fromARGB((value shl 24) or paper)
        tail?.textOpacity = value.toByte()
    }

    private fun pose(ticks: Int, animationScale: Float) {
        // Grow both billboards about the tail so the space below the speech stays clear.
        val scale = animationScale * magnification
        fun PacketTextDisplay.move(offset: Vector3f, stretch: Vector3f) {
            interpolationDelay = -1
            interpolationDuration = ticks
            transformation = Transformation(offset, Quaternionf(), stretch.mul(scale), Quaternionf())
        }
        body?.move(Vector3f(0f, .154f * scale, 0f), Vector3f(size))
        // At normal size the five-pixel triangle overlaps the paper by 0.016 blocks.
        tail?.move(Vector3f(tailX * scale, -.021f * scale, -.004f), Vector3f(1.72f, .85f, 1f))
    }

    override fun close() {
        body?.remove()
        tail?.remove()
        body = null
        tail = null
        fadeStep = 0
    }
}
