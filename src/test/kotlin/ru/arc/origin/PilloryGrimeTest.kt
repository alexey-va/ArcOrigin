package ru.arc.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.joml.Intersectionf
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs
import kotlin.math.tan

class PilloryGrimeTest : StringSpec({
    val still = PilloryPose(0f, 0f, 0f, crouching = false, seated = false)
    val texel = .9375 / 16

    "F5 keeps both colours and the face, looking down masks only obstructing pieces for the wearer" {
        MockBukkitTestRuntime.open().use { paper ->
            val at = Location(paper.addSimpleWorld("square"), 15.5, 67.0, 25.5)
            val wearer = UUID.randomUUID()
            val player = mockk<Player>(relaxed = true) {
                every { uniqueId } returns wearer
                every { location } answers { at.clone() }
                every { yaw } answers { at.yaw }
                every { pitch } answers { at.pitch }
                every { height } returns 1.8
                every { eyeHeight } returns 1.62
                every { pose } returns Pose.STANDING
                every { inventory.helmet } returns ItemStack.empty()
                every { inventory.chestplate } returns ItemStack.empty()
            }
            val renderer = mockk<PaperPacketDisplays>()
            val pieces = mutableListOf<PacketBlockDisplay>()
            every { renderer.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also(pieces::add)
            }
            OriginPilloryStains(renderer, null, at, player).use { stains ->
                val mud = PilloryThrow.MANURE
                fun add(item: PilloryThrow): List<PacketBlockDisplay> {
                    val start = pieces.size
                    stains.add(item)
                    return pieces.drop(start)
                }
                val red = add(PilloryThrow.TOMATO)
                val brown = List(mud.stainLimit()) { add(mud) }
                val shirt = brown[0][1]
                val cheek = brown[1][1]
                for (p in pieces) {
                    verify { p.isVisibleByDefault = true; p.attachTo(player) }
                }
                for (p in red + brown[0] + listOf(cheek, brown[4].first(), brown[7].first(), brown[11][1])) {
                    verify(exactly = 0) { p.hideFrom(any<UUID>()) }
                }
                verify(exactly = 1) { brown[11].first().hideFrom(wearer) }
                at.pitch = 68f
                repeat(3) { stains.tick() }
                for (p in listOf(shirt, cheek)) verify(exactly = 1) { p.hideFrom(wearer) }
                verify(exactly = 0) { brown[4].first().hideFrom(any<UUID>()) }
                at.yaw = 90f
                stains.tick()
                verify(exactly = 1) { shirt.showTo(wearer) }
                verify(exactly = 0) { cheek.showTo(wearer) }
                at.pitch = 0f
                stains.tick()
                verify(exactly = 1) { cheek.showTo(wearer) }
                verify(exactly = 1) { red.first().attachTo(player) }
                verify(exactly = 1) { shirt.attachTo(player) }
                verify(exactly = 0) { player.spawnParticle(Particle.TRAIL, any<Location>(), 1, .0, .0, .0, .0, any<Particle.Trail>()) }
            }
            for (p in pieces) verify(exactly = 1) { p.remove() }
        }
    }

    "even a full coat covers at most a tenth of the ordinary view, including the downward turn" {
        // Sample 16:9 eye rays against the actual rotated cuboids, not their camera-space bounding boxes.
        val width = 160
        val height = 90
        val step = (2 * tan(Math.toRadians(35.0)) / height).toFloat()
        for (pitch in listOf(0f, 45f, 68f, 90f)) {
            val pose = still.copy(pitch = pitch)
            val camera = pose.on(PillorySurface.HEAD).rotation
            val intoView = Quaternionf(camera).conjugate()
            val rays = Array(width * height) { i ->
                camera.transform(Vector3f((i % width - width / 2 + .5f) * step, (i / width - height / 2 + .5f) * step, 1f))
            }
            val blocked = BooleanArray(rays.size)
            val ray = Vector3f()
            for (item in PilloryThrow.entries) for (index in 0 until item.stainLimit()) {
                val mark = originPilloryStain(null, item, index)
                val limb = pose.on(mark.surface, item)
                val sight = PillorySight(1.62, intoView, limb)
                val eye = limb.rotation.transformInverse(Vector3f(-limb.center.x.toFloat(),
                    (1.62 - limb.center.y).toFloat(), -limb.center.z.toFloat()))
                for (piece in mark.worn) {
                    if (sight.coversAim(piece, hidden = false)) continue
                    val center = Vector3f(piece.center.x.toFloat(), piece.center.y.toFloat(), piece.center.z.toFloat())
                    val half = Vector3f(piece.size.x, piece.size.y, piece.size.z).mul(.5f)
                    val min = Vector3f(center).sub(half)
                    val max = Vector3f(center).add(half)
                    for (i in rays.indices) if (!blocked[i]) {
                        limb.rotation.transformInverse(rays[i], ray)
                        blocked[i] = Intersectionf.testRayAab(eye, ray, min, max)
                    }
                }
            }
            (blocked.count { it } <= blocked.size / 10) shouldBe true
            blocked[(height / 2) * width + width / 2] shouldBe false
        }
    }

    "coloured droplets move outwards, never cross the aim and do not stack on rapid hits" {
        MockBukkitTestRuntime.open().use { paper ->
            val eye = Location(paper.addSimpleWorld("docks"), 2.0, 71.62, 3.0, -117f, -90f)
            var tick = 0
            val starts = mutableListOf<Location>()
            val paths = mutableListOf<Particle.Trail>()
            val player = mockk<Player>(relaxed = true) {
                every { isOnline } returns true
                every { eyeLocation } answers { eye.clone() }
                every { ticksLived } answers { tick }
                every { spawnParticle(Particle.TRAIL, capture(starts), 1, .0, .0, .0, .0, capture(paths)) } returns Unit
            }
            for (pitch in listOf(-90f, 0f, 90f)) {
                eye.pitch = pitch
                val before = paths.size
                player.showPillorySplash(PilloryThrow.TOMATO)
                tick += 7
                player.showPillorySplash(PilloryThrow.MANURE)
                paths.size shouldBe before + 4
                tick++
                player.showPillorySplash(PilloryThrow.MANURE)
                paths.size shouldBe before + 8
                paths.drop(before).map { it.color.asRGB() }.distinct() shouldBe listOf(0xED4935, 0xA96A39)
                val right = eye.clone().apply { yaw += 90f; this.pitch = 0f }.direction
                for (i in before until paths.size) {
                    val start = starts[i].toVector().subtract(eye.toVector())
                    val end = paths[i].target.toVector().subtract(eye.toVector())
                    (abs(start.dot(eye.direction) - .82) < 1e-6) shouldBe true
                    (abs(start.dot(right)) > .35 && end.dot(right) / start.dot(right) > 1) shouldBe true
                    (paths[i].duration in 4..7) shouldBe true
                }
                tick += 8
            }
        }
    }

    "manure alone covers the outfit down to both boots and leaves the eyes clear" {
        PilloryThrow.MANURE.stainLimit() shouldBe 12
        PilloryThrow.TOMATO.stainLimit() shouldBe 6
        for (kind in PilloryKind.entries) {
            val mud = (0 until PilloryThrow.MANURE.stainLimit()).map { originPilloryStain(kind, PilloryThrow.MANURE, it) }
            val red = (0 until PilloryThrow.TOMATO.stainLimit()).map { originPilloryStain(kind, PilloryThrow.TOMATO, it) }
            ((mud + red).sumOf { it.worn.size + it.fixed.size } <= 64) shouldBe true
            for (leg in listOf(PillorySurface.LEFT_LEG, PillorySurface.RIGHT_LEG)) {
                val sole = mud.filter { it.surface == leg }.flatMap { it.worn }.maxOf { it.size.y / 2 - it.center.y }
                if (kind.mounted) (sole > 13 * texel) shouldBe true
                else (sole < 12 * texel) shouldBe true
            }
            for (armoured in listOf(false, true)) {
                val pose = still.copy(helmet = armoured, chestplate = armoured)
                // Sample the vanilla skin grid in each limb's local space, counting overlaps only once.
                fun covered(surface: PillorySurface, columns: IntRange, rows: IntRange, depth: Double): Int {
                    val pieces = mud.filter { it.surface == surface }.flatMap { it.worn }
                    val z = depth * texel - pose.on(surface, PilloryThrow.MANURE).center.z
                    return columns.sumOf { col -> rows.count { row ->
                        pieces.any { p ->
                            abs((col + .5) * texel - p.center.x) <= p.size.x / 2 &&
                                abs((row + .5) * texel - p.center.y) <= p.size.y / 2 &&
                                abs(z - p.center.z) <= p.size.z / 2
                        }
                    } }
                }
                val coat = if (armoured) 3.0 else 2.0
                val head = if (armoured) 5.0 else 4.0
                (covered(PillorySurface.SHIRT, -4..3, -12..-1, coat) >= 64) shouldBe true
                (covered(PillorySurface.BACK, -4..3, -12..-1, -coat) >= 64) shouldBe true
                (covered(PillorySurface.FACE, -4..3, 0..7, head) >= 32) shouldBe true
                covered(PillorySurface.FACE, -3..2, 3..3, head) shouldBe 0
                (covered(PillorySurface.HAIR, -4..3, 0..7, -head) >= 32) shouldBe true
                val stocks = kind == PilloryKind.STOCKS
                val sleeve = if (stocks) PillorySurface.FOREARM else PillorySurface.SLEEVE
                for (arm in listOf(-8..-5, 4..7))
                    (covered(sleeve, arm, -10..1, if (stocks) 2.0 else coat) >= 32) shouldBe true
                if (stocks) for (p in mud.filter { it.surface == sleeve }.flatMap { it.worn }) {
                    // The cuff face is at z = .1705. The forearm must remain behind it.
                    (pose.on(sleeve).center.z + p.center.z + p.size.z / 2 < .1705) shouldBe true
                }
                for (leg in listOf(PillorySurface.LEFT_LEG, PillorySurface.RIGHT_LEG)) {
                    (covered(leg, -2..1, -8..-1, if (armoured) 2.5 else 2.0) >= 20) shouldBe true
                    (covered(leg, -2..1, -12..-9, coat) >= 8) shouldBe true
                }
            }
        }
    }

    "seated legs spread forward from separate hips and crouching shifts both hips back" {
        for (leg in listOf(PillorySurface.LEFT_LEG, PillorySurface.RIGHT_LEG)) {
            val hip = still.on(leg).center
            val seated = still.copy(seated = true).on(leg)
            seated.center shouldBe hip
            val foot = seated.rotation.transform(Vector3f(0f, -12 * texel.toFloat(), 0f))
            (foot.z > .64f && foot.x * hip.x > .02 && foot.y in -.13f..-.07f) shouldBe true
            val crouched = still.copy(crouching = true).on(leg)
            (abs(crouched.center.z + 4 * texel) < 1e-6) shouldBe true
            (abs(crouched.center.y - hip.y + .125) < 1e-6) shouldBe true
            val turned = still.copy(bodyYaw = 90f, seated = true).on(leg)
            (abs(turned.center.z - hip.x) < 1e-6) shouldBe true
            (turned.rotation.transform(Vector3f(0f, -1f, 0f)).x < -.9f) shouldBe true
            still.copy(headYaw = 80f, pitch = -35f).on(leg) shouldBe still.on(leg)
        }
    }
})
