package ru.arc.origin

import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginTheatreArtTest {
    private fun stage(t: Double?, garden: Boolean = false, wave: Boolean = false) =
        theatreModel(t, wave, garden, meal = true, hinge = true, horse = true, curtain = true)

    private fun List<TheatrePart>.part(key: String) = single { it.key == key }

    @Test
    fun `every workshop leaves a separate visible contribution before the curtain rises`() {
        fun idle(meal: Boolean = false, hinge: Boolean = false, horse: Boolean = false, curtain: Boolean = false) =
            theatreModel(null, false, false, meal, hinge, horse, curtain).associateBy { it.key }
        val empty = idle()
        val food = idle(meal = true)
        val forge = idle(hinge = true)
        val yard = idle(horse = true)
        val cloth = idle(curtain = true)
        assertTrue(listOf("fish", "plate", "lemon", "herbs").all { it in food && it !in empty })
        assertTrue(listOf("hinge.pin.-1", "hinge.pin.1").all { it in forge && it !in empty })
        assertTrue(listOf("bell.-1", "bell.1").all { it in yard && it !in empty })
        assertTrue("embroidery.1.1" in cloth && "embroidery.1.1" !in empty)
        assertEquals(Material.CYAN_WOOL, stage(null, wave = true).part("cloth.1.1").material)
        assertEquals(Material.RED_WOOL, cloth.getValue("cloth.1.1").material)
    }

    @Test
    fun `both shows fit the wagon and return to the same closed pose without changing part identities`() {
        for (garden in listOf(false, true)) {
            val closed = stage(null, garden, garden)
            assertEquals(closed, stage(0.0, garden, garden))
            assertEquals(closed, stage(24.0, garden, garden))
            assertFalse(closed.any { it.key == "fox.head" })
            val first = mutableMapOf<String, TheatrePart>()
            for (tick in 0..480) {
                val parts = stage(tick / 20.0, garden, garden)
                assertTrue(parts.size <= 145 && parts.distinctBy { it.key }.size == parts.size)
                assertSame(closed.part("deck"), parts.part("deck"))
                val bib = parts.find { it.key == "bib" }
                if (bib != null) {
                    for (boot in parts.filter { it.key.startsWith("foot.") }) {
                        assertTrue(bib.y - bib.height / 2 > boot.y + boot.height / 2 + 0.01)
                    }
                }
                for (p in parts) {
                    val previous = first.getOrPut(p.key) { p }
                    assertTrue(p.material == previous.material && p.item == previous.item)
                    assertTrue(p.width > 0 && p.height > 0 && p.depth > 0 && p.roll.isFinite())
                    if (p.item || p.material == Material.LANTERN) continue
                    val rx = (abs(cos(p.roll)) * p.width + abs(sin(p.roll)) * p.height) / 2
                    val ry = (abs(sin(p.roll)) * p.width + abs(cos(p.roll)) * p.height) / 2
                    assertTrue(abs(p.x) + rx <= 2.65 && abs(p.z) + p.depth / 2 <= 1.45)
                    assertTrue(p.y - ry >= -1e-6 && p.y + ry <= 3.600001)
                }
            }
        }
    }

    @Test
    fun `the puppet steps through the opening, reaches for supper and bows after raising the chosen prop`() {
        val peek = stage(1.7)
        val feast = stage(6.5)
        val sky = stage(15.0)
        val garden = stage(15.0, garden = true)
        val bow = stage(20.0)
        assertTrue(peek.part("cloth.1.4").x < feast.part("cloth.1.4").x)
        assertTrue(peek.part("fox.head").z < feast.part("fox.head").z)
        assertTrue(feast.part("plate").x > peek.part("plate").x)
        assertTrue(sky.part("relic.lamp").y > stage(8.2).part("relic.lamp").y + 0.5)
        assertTrue(garden.part("relic.heart").y > garden.part("paw.1").y)
        assertTrue(bow.part("fox.head").y < sky.part("fox.head").y - 0.2)
        assertTrue(bow.part("fox.eye.1").height < sky.part("fox.eye.1").height)
        assertFalse(stage(11.0).any { it.key.startsWith("sky.") })
        assertTrue(sky.any { it.key.startsWith("sky.") } && sky.none { it.key.startsWith("garden.") })
        assertTrue(garden.any { it.key.startsWith("garden.") } && garden.none { it.key.startsWith("sky.") })
        val deck = garden.part("boards")
        for (flower in garden.filter { it.key.startsWith("garden.") }) {
            assertEquals(deck.y + deck.height / 2, flower.y - flower.height / 2, 1e-6)
        }
    }

    @Test
    fun `each ballot stands on the velvet and reuses the prop the fox will hold`() {
        for (garden in listOf(false, true)) {
            val exhibit = theatreProp(garden)
            assertSame(exhibit, theatreProp(garden))
            val top = exhibit.part("velvet")
            val foot = exhibit.part(if (garden) "relic.stem" else "relic.lamp")
            assertEquals(top.y + top.height / 2, foot.y - foot.height / 2, 1e-6)
            val chosen = stage(14.0, garden)
            for (part in exhibit.filter { it.key.startsWith("relic.") }) {
                assertEquals(part.material, chosen.part(part.key).material)
            }
        }
    }
}
