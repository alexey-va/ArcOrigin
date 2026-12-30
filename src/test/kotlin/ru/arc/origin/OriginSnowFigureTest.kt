package ru.arc.origin

import org.bukkit.Material
import org.bukkit.util.Vector
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs

class OriginSnowFigureTest {
    private val base = JobPoint(-17.25, 68.5, 3.75)
    private val all = SnowPiece.entries.toSet()
    private val required = all - setOf(SnowPiece.HAT, SnowPiece.SCARF)
    private val figure = OriginSnowFigure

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
        val frost = turned.single { it.material == Material.PACKED_ICE }
        assertTrue(frost.at.y < base.y + .10)
        val stacked = figure.body(base, 1.0, .0, emptySet())
        assertEquals(figure.ball(base, 1.0, .0, .0).filter { it.material == Material.SNOW_BLOCK },
            stacked.filter { it.key in keys })
    }

    @Test
    fun `both eyes both arms and a nose bring the face to life with either accessory optional`() {
        for (pieces in listOf(required, required + SnowPiece.HAT, required + SnowPiece.SCARF, all)) {
            assertTrue(figure.complete(pieces))
            val parts = figure.body(base, 1.0, .0, pieces)
            assertTrue(parts.any { it.key.startsWith("smile-") })
            assertTrue(parts.all { it.block && it.worldLight && it.target == null && it.glow == null })
            assertEquals(parts.size, parts.map { it.key }.distinct().size)
            val height = if (SnowPiece.HAT in pieces) figure.heightWithHat(1.0) else figure.height(1.0)
            assertEquals(base.y + height, parts.maxOf { it.at.y + it.halfHeight() }, 1e-6)
        }
        for (absent in required) {
            val pieces = all - absent
            assertFalse(figure.complete(pieces))
            assertFalse(figure.body(base, 1.0, .0, pieces).any { it.key.startsWith("smile-") })
        }
    }

    @Test
    fun `a quarter turn and maximum growth carry every block and socket around the same base`() {
        val size = 1.90
        val origin = JobPoint(.0, .0, .0)
        val plain = figure.body(origin, 1.0, .0, all)
        val grown = figure.body(base, size, PI / 2, all)
        assertEquals(plain.map { it.key }, grown.map { it.key })
        for ((p, q) in plain.zip(grown)) {
            assertTrue(q.at.near(base.offset(size * p.at.z, size * p.at.y, -size * p.at.x), 1e-6))
            assertEquals(p.width * size, q.width, 1e-6)
            assertEquals(p.height * size, q.height, 1e-6)
            assertEquals(p.depth * size, q.depth, 1e-6)
            assertEquals(p.yaw + PI / 2, q.yaw, 1e-6)
            assertEquals(p.pitch, q.pitch)
        }
        assertEquals(base.y, grown.minOf { it.at.y - it.halfHeight() }, 1e-6)
        assertEquals(base.y + figure.heightWithHat(size), grown.maxOf { it.at.y + it.halfHeight() }, 1e-6)
        assertTrue(figure.markers(base, size, .0, emptySet()).isEmpty())
        val markers = figure.markers(base, size, PI / 2, all)
        assertEquals(all.map { it.ordinal }, markers.map { it.target })
        for (piece in all) {
            val marker = markers.single { it.target == piece.ordinal }
            assertEquals(OriginJobFocus.NEXT, marker.glow)
            assertEquals(figure.socket(base, size, PI / 2, piece), marker.at)
            val before = figure.body(base, size, PI / 2, emptySet())
            val added = figure.body(base, size, PI / 2, setOf(piece)) - before.toSet()
            assertTrue(added.any { part ->
                val d = marker.at - part.at
                val v = part.rotation().conjugate().transform(Vector3f(d.x.toFloat(), d.y.toFloat(), d.z.toFloat()))
                abs(v.x) <= part.width / 2 && abs(v.y) <= part.height / 2 && abs(v.z) <= part.depth / 2
            }, piece.name)
        }
    }

    @Test
    fun `snowballs catch an installed branch and the protruding carrot before the head`() {
        val full = figure.body(base, 1.4, PI / 2, all)
        val bare = figure.body(base, 1.4, PI / 2, emptySet())
        val ray = Vector(-1.0, .0, .0)
        fun shot(x: Double, y: Double) = Vector(base.x + 2.8, base.y + y * 1.4, base.z - x * 1.4)
        val twig = shot(-.9, 1.43)
        val branch = checkNotNull(snowFigureDistance(full, twig, ray, 3.0))
        assertNull(snowFigureDistance(full, twig, ray, branch - .001))
        assertNull(snowFigureDistance(bare, twig, ray, 3.0))
        assertNull(snowFigureDistance(full, shot(-.9, .8), ray, 3.0))
        val face = shot(.0, 1.684)
        val nose = checkNotNull(snowFigureDistance(full, face, ray, 3.0))
        val head = checkNotNull(snowFigureDistance(bare, face, ray, 3.0))
        assertTrue(head - nose > .25)
    }
}
