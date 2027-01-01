package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

class OriginPaperChargeHintTest {
    private val plain = PlainTextComponentSerializer.plainText()

    @Test
    fun `one right click icon explains range with a localized fallback`() {
        for ((language, fallback, word) in listOf(Triple("ru", "ПКМ", "дальше"), Triple("en", "RMB", "farther"))) {
            val player = mockk<Player>()
            every { player.locale() } returns Locale.forLanguageTag(language)
            val hint = paperHoldHint(player) as TranslatableComponent
            assertEquals("arc.ui.control.rmb", hint.key())
            assertEquals(fallback, hint.fallback())
            assertEquals("\uE53C", (hint.arguments().single().value() as TextComponent).content())
            assertTrue(plain.serialize(hint).contains(word))
        }
    }

    @Test
    fun `power fills from the left with no shift and stays full after the last step`() {
        for ((language, label) in listOf("ru" to "Сила", "en" to "Power")) {
            val player = mockk<Player>()
            every { player.locale() } returns Locale.forLanguageTag(language)
            val frames = (0..12).map { paperChargeHint(player, it) }
            val colors = frames.map { frame ->
                assertEquals("$label " + "▌".repeat(12), plain.serialize(frame))
                frame.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TextComponent>()
                    .flatMap { span -> List(span.content().count { it == '▌' }) { checkNotNull(span.color()).value() } }
            }
            val empty = colors.first().distinct().single()
            colors.forEachIndexed { step, cells ->
                assertEquals(List(12) { it < step }, cells.map { it != empty })
            }
            assertEquals(frames.first(), paperChargeHint(player, -1))
            assertEquals(frames.last(), paperChargeHint(player, 13))
        }
    }
}
