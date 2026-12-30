package ru.arc.origin

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.title.Title
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.Locale

class OriginSnowPlacementGuideTest {
    private val eye = JobPoint(2.5, 70.0 + 1.62, 3.5)
    private fun ray(point: JobPoint) = Vector(point.x - eye.x, point.y - eye.y, point.z - eye.z)

    @Test
    fun `a sparse outline frames the actual next tier with an unobstructed middle and a foot on the snow`() {
        val base = JobPoint(2.5, 70.0, .5)
        for (stack in listOf(SnowStack(listOf(.7)), SnowStack(listOf(1.2, 1.6)), SnowStack(listOf(8.0, 8.0, .76)))) {
            val center = stack.centerAt(base, .35, stack.sizes.lastIndex)
            val parts = snowPlacementGuide(center, stack.head, true, eye)
            assertEquals(9, parts.map { it.key }.distinct().size)
            assertTrue(parts.all { it.block && it.glow != null && it.target == null && it.label == null && !it.worldLight })
            assertTrue(parts.all { it.material == Material.CYAN_CONCRETE })
            val axis = ray(center).normalize()
            for (segment in parts.dropLast(1)) {
                val projected = ray(segment.at).normalize().crossProduct(axis).length() * ray(center).length()
                assertTrue(projected in (.5 * stack.head)..(.55 * stack.head))
            }
            val foot = parts.last()
            val ground = ray(center.offset(dy = -.5 * stack.head)).normalize()
            assertTrue(ray(foot.at).crossProduct(ground).length() < foot.width)
        }
    }

    @Test
    fun `the real rolling shell and the previous tier leave the strokes visible even without glow`() {
        val base = JobPoint(1.95, 70.0, .85)
        val start = Vector(eye.x, eye.y, eye.z)
        fun visible(stack: SnowStack, model: List<JobPart>) {
            val center = stack.centerAt(base, .35, stack.sizes.lastIndex)
            for (part in snowPlacementGuide(center, stack.head, true, eye)) {
                val ray = ray(part.at)
                val reach = ray.length()
                assertNull(snowFigureDistance(model, start, ray.normalize(), reach, .0), part.key)
            }
        }
        visible(SnowStack(listOf(1.4)), OriginSnowFigure.ball(base, 1.4, .35, .4))
        val lower = SnowStack(listOf(1.45, 1.2))
        visible(SnowStack(lower.sizes + .76), OriginSnowFigure.body(base, lower, .35, emptySet()))
    }

    @Test
    fun `red cross stays under the cursor on walls ground and overhead snow`() {
        for (ray in listOf(JobPoint(.0, -1.6, .0), JobPoint(.0, 8.0, .0), JobPoint(3.0, -.5, -2.0))) {
            val target = eye.offset(ray.x, ray.y, ray.z)
            val cross = snowPlacementGuide(target, 8.0, false, eye)
            assertEquals(2, cross.size)
            assertEquals(cross.first().at, cross.last().at)
            val axes = cross.map {
                assertTrue(it.block && it.glow != null && it.material == Material.RED_CONCRETE && it.target == null)
                assertTrue(it.at.near(target - ray * .12, 1e-6))
                val axis = it.rotation().transform(Vector3f(0f, 0f, 1f))
                assertEquals(.0, axis.x * ray.x + axis.y * ray.y + axis.z * ray.z, 1e-5)
                axis
            }
            assertEquals(0f, axes[0].dot(axes[1]), 1e-5f)
        }
    }

    @Test
    fun `the private guide reuses displays across positions and preserves two when blocked`() {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val owner = paper.server.addPlayer()
                snowAttachedTitle(owner)
                val blocks = mutableListOf<PacketBlockDisplay>()
                val renderer = mockk<PaperPacketDisplays>()
                every { renderer.spawnBlock(any(), any()) } answers {
                    mockk<PacketBlockDisplay>(relaxed = true).also { blocks.add(it) }
                }
                OriginJobScene(renderer, owner.world, 1, owner.uniqueId).use { scene ->
                    val target = eye.offset(dz = -3.0)
                    scene.show(snowPlacementGuide(target, .7, true, eye))
                    scene.show(snowPlacementGuide(target.offset(dx = .25), 1.2, true, eye))
                    scene.show(snowPlacementGuide(target, 1.2, false, eye))
                    assertEquals(9, blocks.size)
                    blocks.take(2).forEach { verify(exactly = 0) { it.remove() } }
                    blocks.drop(2).forEach { verify(exactly = 1) { it.remove() } }
                }
                val id = owner.uniqueId
                blocks.forEach { verify(exactly = 1) { it.isVisibleByDefault = false; it.showTo(id); it.remove() } }
            }
        }
    }

    @Test
    fun `one short localized title uses the right click control`() {
        for ((language, button, verb) in listOf(Triple("ru", "ПКМ", "поставить"), Triple("en", "RMB", "place"))) {
            val player = mockk<Player>(relaxed = true)
            every { player.locale() } returns Locale.forLanguageTag(language)
            val title = slot<Title>()
            snowAttachedTitle(player)
            verify(exactly = 1) { player.showTitle(capture(title)) }
            val subtitle = title.captured.subtitle() as TranslatableComponent
            assertEquals(button, subtitle.fallback())
            assertTrue(PlainTextComponentSerializer.plainText().serialize(subtitle).endsWith(verb))
            val times = checkNotNull(title.captured.times())
            assertTrue((times.fadeIn() + times.stay() + times.fadeOut()).toMillis() in 1000..1500)
        }
    }
}
