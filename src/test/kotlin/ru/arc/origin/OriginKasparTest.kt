package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Lectern
import org.joml.Vector3f
import ru.arc.config.Config
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs

class OriginKasparTest : StringSpec({
    val file = Files.createTempFile("origin-gallery", ".yml")
    val settings = try {
        OriginCharmsLayout::class.java.getResourceAsStream("/modules/origin-charms.yml")!!.use { Files.write(file, it.readBytes()) }
        OriginCharmsLayout(Config(file.parent, file.fileName.toString())).kaspar
    } finally {
        Files.deleteIfExists(file)
    }
    val scene = OriginKasparSequence(settings)
    fun OriginKasparFrame.part(key: String) = parts.single { it.key == key }
    fun JobPart.local(x: Double, y: Double, z: Double): JobPoint {
        val p = rotation().transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
        return at.offset(p.x.toDouble(), p.y.toDouble(), p.z.toDouble())
    }

    "a shelf slot opens under the left hand and the same book returns, with no orphaned props at the seam" {
        val start = scene.frame(0)
        val middle = scene.frame(150)
        val end = scene.frame(KASPAR_TICKS)
        start.parts shouldBe scene.idle
        end.parts shouldBe start.parts
        end.pose.feet.near(start.pose.feet, .001) shouldBe true
        start.part("master-spine").at.x.let { abs(it - 45.476) < .002 } shouldBe true
        middle.part("master-spine").at.y.let { it < 79.1 } shouldBe true
        middle.parts.filter { it.key.startsWith("row-") } shouldBe start.parts.filter { it.key.startsWith("row-") }
        var previous = start
        for (i in 1..KASPAR_TICKS) {
            val f = scene.frame(i)
            f.parts.map { it.key }.toSet().size shouldBe f.parts.size
            val spine = f.part("master-spine").at
            check(spine.near(previous.part("master-spine").at, .08)) { "book jumps at $i" }
            if (i in 46..97 || i in 328..378) check(f.pose.left!!.near(spine, .05)) { "grip lost at $i" }
            if (i in 133..197) check(f.pose.right!!.near(f.part("stylus").at, .052)) { "pen lost at $i" }
            for (p in f.parts.filter { it.key.startsWith("master-") && it.key !in listOf("master-pad", "master-stop") &&
                !it.key.startsWith("master-bracket") }) {
                // Check the swept corners against the actual shelf face, not just the centre of each leaf.
                for (dx in listOf(-.5, .5)) for (dy in listOf(-.5, .5)) for (dz in listOf(-.5, .5)) {
                    val corner = p.local(dx * p.width, dy * p.height, dz * p.depth)
                    check(corner.z >= settings.edge.z - .001) { "shelf clipped at $i by ${p.key} $corner" }
                }
            }
            previous = f
        }
    }

    "the copy writes after the amethyst touches paper, echoes one turn, then returns only the runaway leaf" {
        val empty = scene.frame(148)
        empty.parts.none { it.key.startsWith("copy-ink") } shouldBe true
        val written = scene.frame(190)
        written.parts.count { it.key.startsWith("copy-ink") } shouldBe 4
        val delayed = scene.frame(205)
        (delayed.part("master-leaf").yaw < -PI / 2) shouldBe true
        delayed.part("copy-leaf").yaw shouldBe .0
        val runaway = scene.frame(258)
        runaway.part("copy-under").yaw shouldBe -PI
        val back = scene.frame(298)
        back.part("copy-under").yaw shouldBe .0
        back.part("copy-leaf").yaw shouldBe -PI
        (runaway.pose.look.x > 46.0) shouldBe true
        (runaway.pose.lean < written.pose.lean) shouldBe true
    }

    "upstairs alone activates the scene and a real book, missing shelf or unloaded support leaves the world alone" {
        settings.inGallery(JobPoint(46.0, 71.0, -37.5)) shouldBe false
        settings.inGallery(JobPoint(46.0, 78.0, -35.5)) shouldBe true
        settings.inGallery(JobPoint(46.0, 78.0, -39.5)) shouldBe false
        val world = mockk<World>()
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns false
        settings.supported(world) shouldBe false
        verify(exactly = 0) { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) }
        val lectern = mockk<Lectern>()
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { lectern.facing } returns BlockFace.SOUTH
        every { lectern.hasBook() } returns false
        for (x in 45..46) {
            every { world.getBlockAt(x, 78, -39).blockData } returns lectern
            every { world.getBlockAt(x, 79, -39).type } returns Material.BOOKSHELF
            for (y in 78..79) every { world.getBlockAt(x, y, -38).isPassable } returns true
        }
        settings.supported(world) shouldBe true
        every { lectern.hasBook() } returns true
        settings.supported(world) shouldBe false
        every { lectern.hasBook() } returns false
        every { world.getBlockAt(46, 79, -39).type } returns Material.AIR
        settings.supported(world) shouldBe false
    }
})
