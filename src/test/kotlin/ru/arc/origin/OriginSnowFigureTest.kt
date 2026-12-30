package ru.arc.origin

import org.bukkit.Material
import org.bukkit.util.Vector
import org.joml.Matrix4f
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs

class OriginSnowFigureTest {
    private val base = JobPoint(-17.25, 68.5, 3.75)
    private val all = SnowPiece.entries.toSet()
    private val required = all - setOf(SnowPiece.HAT, SnowPiece.SCARF)
    private val figure = OriginSnowFigure
    private val examples = listOf(
        listOf(.76, 1.60), listOf(1.60, .76), listOf(1.15, .76, 1.60), listOf(1.60, 1.60, .76),
        listOf(.70, 1.60), listOf(.70, 1.90), listOf(.70, .70, .70), listOf(1.90, 1.90, 1.90),
        listOf(.70, 1.90, .70), listOf(1.90, .70, 1.90),
    ).map(::SnowStack)

    private fun JobPart.halfHeight(): Double {
        val up = rotation().conjugate().transform(Vector3f(0f, 1f, 0f))
        return (abs(up.x) * width + abs(up.y) * height + abs(up.z) * depth) / 2
    }

    @Test
    fun `the whole rolling shell stays grounded with stable parts through one full turn`() {
        val initial = figure.ball(base, .70, .0, .0)
        val keys = initial.map { it.key }
        assertEquals(keys.size, keys.distinct().size)
        for (i in 0..48) {
            val ball = figure.ball(base, .70 + .90 * i / 48, .79, i * PI / 24)
            assertEquals(keys, ball.map { it.key })
            assertEquals(base.y, ball.minOf { it.at.y - it.halfHeight() }, 1e-6)
            assertTrue(ball.all { it.worldLight && it.block && it.glow == null && it.target == null })
        }
        val turned = figure.ball(base, .70, .0, PI / 2)
        assertTrue(turned.single { it.material == Material.PACKED_ICE }.at.y < base.y + .10)
        val lone = SnowStack(listOf(1.0))
        assertEquals(figure.ball(base, 1.0, .0, .0).filter { it.material == Material.SNOW_BLOCK },
            figure.body(base, lone, .0, all))
        assertTrue(figure.markers(base, lone, .0, all).isEmpty())
        assertEquals(lone.height, lone.heightWithHat)
    }

    @Test
    fun `each rolled diameter survives stacking and existing snow stays put when a head is added`() {
        for (sizes in listOf(emptyList(), listOf(1.0, 1.0, 1.0, 1.0), listOf(.69), listOf(1.91), listOf(Double.NaN))) {
            assertThrows(IllegalArgumentException::class.java) { SnowStack(sizes) }
        }
        for (stack in examples) {
            val bare = figure.body(base, stack, .0, emptySet())
            val before = figure.body(base, SnowStack(stack.sizes.dropLast(1)), .0, emptySet())
            assertEquals(before, bare.take(before.size))
            val layers = bare.groupBy { it.at.y }.values.toList()
            assertEquals(stack.sizes.size, layers.size)
            for ((i, layer) in layers.withIndex()) {
                assertEquals(stack.sizes[i], layer.maxOf { it.width }, 1e-6)
                assertEquals(stack.sizes[i], layer.maxOf { it.height }, 1e-6)
                assertEquals(stack.sizes[i], layer.maxOf { it.depth }, 1e-6)
                assertEquals(base.y + stack.centers[i], layer.first().at.y, 1e-6)
            }
            assertEquals(base.y, bare.minOf { it.at.y - it.halfHeight() }, 1e-6)
            assertEquals(base.y + stack.height, bare.maxOf { it.at.y + it.halfHeight() }, 1e-6)
            assertEquals(stack.sizes.max(), stack.widest)
            assertEquals(stack.sizes.last(), stack.head)
            assertEquals(stack.sizes[stack.sizes.lastIndex - 1], stack.torso)
            assertTrue(stack.headY > stack.torsoY && stack.neckY in stack.torsoY..stack.headY)
        }
    }

    @Test
    fun `eyes and nose live on the last ball and the two arms and buttons on its neighbour`() {
        for (stack in examples) {
            val parts = figure.body(base, stack, .0, all)
            assertTrue(parts.all { it.block && it.worldLight && it.target == null && it.glow == null })
            assertEquals(parts.size, parts.map { it.key }.distinct().size)
            assertEquals(base.y + stack.heightWithHat, parts.maxOf { it.at.y + it.halfHeight() }, 1e-6)
            assertEquals(base.y + stack.torsoY, parts.single { it.key == "button-0" }.at.y, 1e-6)
            assertEquals(base.y + stack.neckY, parts.single { it.key == "scarf" }.at.y, 1e-6)
            assertTrue(parts.single { it.key == "carrot" }.at.y > base.y + stack.neckY)
            assertTrue(parts.filter { it.key.startsWith("arm-") }.all { it.at.y < base.y + stack.neckY })
            assertTrue(parts.any { it.key.startsWith("smile-") })
            assertTrue(figure.complete(required))
            for (absent in required) {
                val pieces = all - absent
                assertFalse(figure.complete(pieces))
                assertFalse(figure.body(base, stack, .0, pieces).any { it.key.startsWith("smile-") })
            }
        }
    }

    @Test
    fun `a quarter turn and proportional growth carry every block around the same base`() {
        val small = SnowStack(listOf(.9, .76, 1.0))
        val scale = 1.90
        val large = SnowStack(small.sizes.map { it * scale })
        val plain = figure.body(JobPoint(.0, .0, .0), small, .0, all)
        val grown = figure.body(base, large, PI / 2, all)
        assertEquals(plain.map { it.key }, grown.map { it.key })
        for ((p, q) in plain.zip(grown)) {
            assertTrue(q.at.near(base.offset(scale * p.at.z, scale * p.at.y, -scale * p.at.x), 1e-6), p.key)
            assertEquals(p.width * scale, q.width, 1e-6)
            assertEquals(p.height * scale, q.height, 1e-6)
            assertEquals(p.depth * scale, q.depth, 1e-6)
            assertEquals(p.yaw + PI / 2, q.yaw, 1e-6)
            assertEquals(p.pitch, q.pitch, 1e-6)
        }
    }

    private fun JobPart.transform() = Matrix4f().translation(at.x.toFloat(), at.y.toFloat(), at.z.toFloat())
        .rotate(rotation()).scale(width.toFloat(), height.toFloat(), depth.toFloat()).translate(-.5f, -.5f, -.5f)

    @Test
    fun `from player height each blue socket is visible on the snow and covered by its own piece`() {
        val eye = base.offset(2.85, 1.62, .0)
        for (stack in examples) {
            val bare = figure.body(base, stack, PI / 2, emptySet())
            assertTrue(figure.markers(base, stack, .0, emptySet()).isEmpty())
            val markers = figure.markers(base, stack, PI / 2, all)
            assertEquals(all.map { it.ordinal }, markers.map { it.target })
            for (piece in all) {
                val marker = markers.single { it.target == piece.ordinal }
                assertEquals(Material.BLUE_ICE, marker.material)
                assertEquals(OriginJobFocus.NEXT, marker.glow)
                assertEquals(figure.socket(base, stack, PI / 2, piece), marker.at)
                val ray = marker.at - eye
                val reach = checkNotNull(originWorkshopRayTransformedCube(eye, ray, marker.transform(), 4.5))
                val others = figure.body(base, stack, PI / 2, all - piece)
                val blocker = others.firstOrNull { originWorkshopRayTransformedCube(eye, ray, it.transform(), reach) != null }
                assertNull(blocker?.key, "$stack $piece")
                val added = figure.body(base, stack, PI / 2, setOf(piece)) - bare.toSet()
                assertTrue(added.any { part ->
                    val d = marker.at - part.at
                    val v = part.rotation().conjugate().transform(Vector3f(d.x.toFloat(), d.y.toFloat(), d.z.toFloat()))
                    abs(v.x) <= part.width / 2 && abs(v.y) <= part.height / 2 && abs(v.z) <= part.depth / 2
                }, "$stack $piece")
            }
        }
    }

    @Test
    fun `snowballs catch an installed branch and the protruding carrot before the head`() {
        val stack = SnowStack(listOf(1.1, .80, 1.60))
        val full = figure.body(base, stack, PI / 2, all)
        val bare = figure.body(base, stack, PI / 2, emptySet())
        val ray = Vector(-1.0, .0, .0)
        fun shot(x: Double, y: Double) = Vector(base.x + 2.8, base.y + y, base.z - x)
        val twig = shot(-.9, stack.torsoY + .28)
        val branch = checkNotNull(snowFigureDistance(full, twig, ray, 3.0))
        assertNull(snowFigureDistance(full, twig, ray, branch - .001))
        assertNull(snowFigureDistance(bare, twig, ray, 3.0))
        assertNull(snowFigureDistance(full, shot(-.9, stack.torsoY - .1), ray, 3.0))
        val face = shot(.0, stack.headY - .035)
        val nose = checkNotNull(snowFigureDistance(full, face, ray, 3.0))
        val head = checkNotNull(snowFigureDistance(bare, face, ray, 3.0))
        assertTrue(head - nose > .25)
    }
}
