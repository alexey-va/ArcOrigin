package ru.arc.origin

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.entity.Player
import org.joml.Vector3f
import ru.arc.config.ConfigManager
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class OriginSantaSceneTest : FreeSpec({
    val actor = OriginPlazaProp("arc_frost:ded_moroz", -25.1, 67.53125, 8.74, 60f, 1.0625f, 1.0625f, false)
    val presents = OriginPlazaProp("arc_frost:presents", -24.60, 67.40, 10.86, 90f, .8f, .8f, false, dailyGift = true)

    "throws reach the nose, cap, boots and sack at display scale and yaw, with air between the boots" {
        for ((yaw, scale) in listOf(60f to actor.scale, 0f to .8f, -90f to 1.5f)) {
            val prop = actor.copy(yaw = yaw, scale = scale, scaleX = scale, scaleY = scale)
            val angle = Math.toRadians(yaw.toDouble())
            fun placed(x: Double, y: Double, z: Double) = JobPoint(
                prop.x + scale * (x * cos(angle) - z * sin(angle)), prop.y + scale * y,
                prop.z + scale * (x * sin(angle) + z * cos(angle)),
            )
            fun hit(x: Double, y: Double, z: Double = -6.0, reach: Double = 10.0): Double? {
                val from = placed(x, y, z)
                return OriginSantaPose.REST.hitDistance(prop, from, placed(x, y, .0) - from, reach)
            }
            val nose = checkNotNull(hit(.0, .97))
            (abs(nose - (6 - 4.91 / 16) * scale) < .00001) shouldBe true
            hit(.0, .97, reach = nose - .001) shouldBe null
            (abs(checkNotNull(hit(-.40, .37, 5.0)) - (5 - 7.6 / 16) * scale) < .00001) shouldBe true
            (hit(.425, 1.1) != null) shouldBe true
            (hit(.13, -.35) != null) shouldBe true
            (hit(-.13, -.35) != null) shouldBe true
            hit(.0, -.35) shouldBe null
            hit(.0, 1.501) shouldBe null
            hit(-.42, 1.1) shouldBe null
        }
    }

    "a throw follows the waving mitten and misses its old position, the parcels and invalid rays" {
        val prop = actor.copy(yaw = 0f)
        val rest = OriginSantaPose.REST
        val wave = OriginSantaPose.wave(16, rest)
        val aim = JobPoint(.0, .0, 1.0)
        fun hit(pose: OriginSantaPose, x: Double, y: Double) = pose.hitDistance(prop,
            JobPoint(prop.x + x * prop.scale, prop.y + y * prop.scale, prop.z - 5), aim, 10.0)
        (hit(rest, .3725, .14) != null) shouldBe true
        hit(wave, .3725, .14) shouldBe null
        hit(rest, .67, .95) shouldBe null
        (hit(wave, .67, .95) != null) shouldBe true
        val eye = JobPoint(-22.0, 68.62, 10.5)
        val gift = JobPoint(-2.8, -1.2, .0)
        (OriginSantaParcels(presents).distance(eye, gift, 4.25) != null) shouldBe true
        rest.hitDistance(actor, eye, gift, 10.0) shouldBe null
        val from = JobPoint(prop.x, prop.y + 1, prop.z - 5)
        rest.hitDistance(prop, from, aim * -1.0, 10.0) shouldBe null
        rest.hitDistance(prop, from, aim * .0, 10.0) shouldBe null
        rest.hitDistance(prop, from, aim * Double.NaN, 10.0) shouldBe null
        rest.hitDistance(prop, from, aim, Double.POSITIVE_INFINITY) shouldBe null
    }

    "inactive and closed scenes have no throw target or late reaction" {
        val scene = OriginSantaScene(mockk(), OriginSantaSettings(actor, presents, 6.5, 360, 4.25), mockk())
        val eye = JobPoint(-21.93, 68.62, 7.83)
        val aim = JobPoint(actor.x, actor.y + 1, actor.z) - eye
        (OriginSantaPose.REST.hitDistance(actor, eye, aim, 10.0) != null) shouldBe true
        scene.hitDistance(eye, aim, 10.0) shouldBe null
        scene.close()
        scene.onHit(PilloryThrow.TOMATO, mockk())
        scene.tick(2)
        scene.hitDistance(eye, aim, 10.0) shouldBe null
        scene.size shouldBe 0
    }

    "recoil overlays the moving wave and bow once and a second hit replaces the first" {
        val motion = OriginSantaMotion()
        val rest = OriginSantaPose.REST
        motion.wave(10, rest, 360)
        motion.hit(24, PilloryThrow.TOMATO)
        val peak = motion.pose(26)
        peak.armLift shouldBe 126f
        (peak.bodyPitch > 9f && peak.headPitch > 14f) shouldBe true
        peak.headYaw shouldBe 0f
        motion.offer(26)
        motion.pose(26) shouldBe peak
        motion.pose(40).headYaw shouldBe -43f
        motion.hit(59, PilloryThrow.TOMATO)
        motion.hit(61, PilloryThrow.MANURE)
        val bow = OriginSantaPose.offer(37, rest)
        motion.pose(63) shouldBe bow.recoil(2, PilloryThrow.MANURE)
        (motion.pose(63).headYaw > 15f) shouldBe true
        (motion.pose(67).headYaw < -15f) shouldBe true
        motion.pose(61L + OriginSantaPose.RECOIL_TICKS) shouldBe OriginSantaPose.offer(49, rest)
        motion.pose(85) shouldBe rest
    }

    "all joints keep contact with the torso on the path from wave to bow" {
        val look = checkNotNull(OriginSantaPose.look(actor, JobPoint(-21.93, 68.62, 7.83)))
        (look.headYaw in -13f..-9f) shouldBe true
        OriginSantaPose.look(actor, JobPoint(-29.0, 68.4, 10.0)) shouldBe null
        val frames = (0..44).map { OriginSantaPose.wave(it, look) } +
            (0..59).map { OriginSantaPose.offer(it, OriginSantaPose.REST) } +
            (0L..OriginSantaPose.RECOIL_TICKS).map { OriginSantaPose.REST.recoil(it, PilloryThrow.MANURE) }
        fun world(pose: OriginSantaPose, part: SantaPart, point: Vector3f): Vector3f {
            val matrix = pose.transform(part, actor)
            return matrix.leftRotation.transform(Vector3f(point).mul(matrix.scale)).add(matrix.translation)
        }
        for (pose in frames) {
            for (part in SantaPart.entries) {
                val joint = if (part == SantaPart.BASE) SantaPart.COAT.pivot else part.pivot
                val delta = world(pose, part, joint).distance(world(pose, SantaPart.COAT, joint))
                (delta < .00001f) shouldBe true
            }
            world(pose, SantaPart.BASE, SantaPart.BASE.pivot) shouldBe Vector3f(0f, -.53125f, 0f)
        }
        frames.first() shouldBe OriginSantaPose.REST
        frames[16].armLift shouldBe 126f
        frames[21].armOut shouldBe 21f
        frames[26].armOut shouldBe 34f
        frames[44] shouldBe OriginSantaPose.REST
        frames[45 + 11].headYaw shouldBe -43f
        frames[45 + 39].bodyPitch shouldBe -11f
        frames.last() shouldBe OriginSantaPose.REST
    }

    "a gift interrupts the wave once, without restarting on another simultaneous collector" {
        val action = OriginSantaMotion()
        val look = OriginSantaPose(bodyYaw = 4f, headYaw = 14f)
        action.wave(10, look, 360)
        val before = action.pose(31)
        before.armLift shouldBe 126f
        action.offer(31)
        action.pose(31) shouldBe before
        action.offer(38)
        action.pose(43).headYaw shouldBe -43f
        action.pose(70).bodyPitch shouldBe -11f
        action.wave(99, look, 360)
        action.pose(115) shouldBe OriginSantaPose.REST
        action.wave(370, look, 360)
        action.pose(386).armLift shouldBe 126f
    }

    "the gift action lies on the three parcels at their rotated size and no farther than the configured reach" {
        val parcels = OriginSantaParcels(presents)
        val label = parcels.label(null)
        (abs(label.x + 24.8085) < .0001) shouldBe true
        (abs(label.z - 10.49) < .0001) shouldBe true
        (label.y in 67.99..68.01) shouldBe true
        parcels.boxes.size shouldBe 3
        for (box in parcels.boxes) {
            val point = JobPoint((box.minX + box.maxX) / 2, box.maxY + 1, (box.minZ + box.maxZ) / 2)
            val direction = JobPoint(.0, -1.0, .0)
            (abs(checkNotNull(parcels.distance(point, direction, 4.25)) - 1) < .001) shouldBe true
            parcels.distance(point, direction, .95) shouldBe null
        }
        parcels.distance(JobPoint(-22.0, 68.62, 10.5), JobPoint(-2.8, -1.2, .0), 4.25)?.let { it < 3.0 } shouldBe true
        parcels.distance(JobPoint(-22.0, 68.62, 8.74), JobPoint(-2.8, -1.2, .0), 4.25) shouldBe null
        parcels.distance(JobPoint(-17.0, 68.62, 10.5), JobPoint(-7.8, -1.2, .0), 4.25) shouldBe null
        parcels.distance(JobPoint(-22.0, 68.62, 10.5), JobPoint(Double.NaN, -.2, .0), 4.25) shouldBe null
    }

    "the public wave and bow never reveal a hidden visitor" {
        val viewer = mockk<Player> {
            every { isSleeping } returns false
            every { isInvisible } returns false
            every { getMetadata("vanished") } returns emptyList()
        }
        canGreetPublicly(viewer) shouldBe true
        every { viewer.isInvisible } returns true
        canGreetPublicly(viewer) shouldBe false
        every { viewer.isInvisible } returns false
        every { viewer.getMetadata("vanished") } returns listOf(mockk { every { asBoolean() } returns true })
        canGreetPublicly(viewer) shouldBe false
    }

    "personal holo distinguishes collectors and the next reset" {
        val plain = PlainTextComponentSerializer.plainText()
        val ready = santaGiftLabel(false)
        val done = santaGiftLabel(true)
        plain.serialize(ready) shouldBe "Подарок Санты\nПКМ · Забрать"
        plain.serialize(done) shouldBe "Подарок получен\nЗавтра в 00:00 МСК"
        plain.serialize(santaGiftLabel(false, compact = true)) shouldBe "ПКМ · Забрать подарок"
        plain.serialize(santaGiftLabel(true, compact = true)) shouldBe "Подарок получен"
        val icon = ready.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TranslatableComponent>().single()
        icon.key() shouldBe "arc.ui.control.rmb"
        icon.fallback() shouldBe "ПКМ"
        val glyph = icon.arguments().single().value() as TextComponent
        glyph.content() shouldBe "\uE53C"
        glyph.font() shouldBe Style.DEFAULT_FONT
        glyph.color() shouldBe NamedTextColor.WHITE
        glyph.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.FALSE
        glyph.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
        done.iterable(ComponentIteratorType.DEPTH_FIRST).none { it is TranslatableComponent } shouldBe true
    }

    "ten piles give seven nearby prompts and one persisted claim at each of six firs" {
        val folder = Files.createTempDirectory("tree-gift-settings")
        try {
            val file = Files.createDirectories(folder.resolve("modules")).resolve("origin-spawn.yml")
            val config = """
                plaza-decor:
                  new-year:
                    enabled: true
                    santa: {enabled: true}
                    props:
                      - {item: 'arc_frost:presents', x: -3.01, y: 70.3, z: 9.39, yaw: -34, scale: 0.6, gift-tree: plaza}
                      - {item: 'arc_frost:presents', x: -4.08, y: 70.3, z: 8.41, yaw: -10, scale: 0.6, gift-tree: plaza}
                      - {item: 'arc_frost:presents', x: -3.01, y: 70.3, z: -8.39, yaw: -146, scale: 0.6, gift-tree: plaza}
                      - {item: 'arc_frost:presents', x: -4.08, y: 70.3, z: -7.41, yaw: -170, scale: 0.6, gift-tree: plaza}
                      - {item: 'arc_frost:ded_moroz', x: -25.1, y: 67.53125, z: 8.74, yaw: 60, scale: 1.0625}
                      - {item: 'arc_frost:presents', x: -24.6, y: 67.4, z: -8.86, yaw: -90, scale: 0.8, gift-tree: stage-north}
                      - {item: 'arc_frost:presents', x: -24.6, y: 67.4, z: 10.86, yaw: 90, scale: 0.8, daily-gift: true}
                      - {item: 'arc_frost:presents', x: -39.5, y: 71.35, z: -4.15, yaw: -90, scale: 0.7, gift-tree: auction-north}
                      - {item: 'arc_frost:presents', x: -39.5, y: 71.35, z: 5.15, yaw: -90, scale: 0.7, gift-tree: auction-south}
                      - {item: 'arc_frost:presents', x: -11.0075, y: 70.39, z: 36, yaw: -28, scale: 0.78, gift-tree: brewery}
                      - {item: 'arc_frost:presents', x: -12.85, y: 70.4, z: 38.2855, yaw: 16, scale: 0.8, gift-tree: brewery}
            """.trimIndent()
            Files.writeString(file, config)
            repeat(3) { pass ->
                ConfigManager.clear()
                val settings = checkNotNull(OriginPortalsConfig.load(folder, mergeDefaults = false).santa)
                val stops = OriginSantaStop.from(settings)
                stops.size shouldBe 7
                stops.map { it.tree }.toSet() shouldBe OriginGiftTree.entries.toSet()
                stops.filter { it.labelThroughLeaves }.groupingBy { it.tree }.eachCount() shouldBe
                    mapOf(OriginGiftTree.PLAZA to 2, OriginGiftTree.BREWERY to 1)
                stops.sumOf { it.parcels.size } shouldBe 10
                stops.flatMap { it.controls.keys }.distinct().size shouldBe 30
                stops.closestGift(Location(null, .5, 71.62, .5)) shouldBe null
                for (stop in stops) {
                    for (parcel in stop.parcels) {
                        val label = parcel.label(null)
                        stops.closestGift(label) shouldBe stop
                        val eye = JobPoint(label.x, label.y + 1.6, label.z)
                        val direction = JobPoint(.0, -1.0, .0)
                        stop.hit(eye, direction, settings.reach)?.first shouldBe parcel
                        stop.hit(eye, direction, 1.0) shouldBe null
                    }
                }
                val plaza = stops.filter { it.tree == OriginGiftTree.PLAZA }
                plaza.map { it.parcels.size } shouldBe listOf(2, 2)
                stops.single { it.tree == OriginGiftTree.BREWERY }.parcels.size shouldBe 2
                if (pass < 2) ConfigManager.ofModule(folder, "origin-spawn.yml").saveStrict()
            }
        } finally {
            ConfigManager.clear()
            folder.toFile().deleteRecursively()
        }
    }

    "the stage survives a server save, rejects ambiguous gifts and leaves ordinary props alone" {
        val folder = Files.createTempDirectory("santa-save")
        try {
            val file = Files.createDirectories(folder.resolve("modules")).resolve("origin-spawn.yml")
            val data = """
                plaza-decor:
                  new-year:
                    enabled: true
                    atmosphere: {enabled: true, time: 13000, snowfall: true}
                    santa: {enabled: true, greet-range: 6.5, wave-cooldown-ticks: 360, reach: 4.25}
                    # Keep comments on the key, outside the sequence of flow mappings.
                    props:
                      - {item: 'arc_frost:ded_moroz', x: -25.1, y: 67.53125, z: 8.74, yaw: 60, scale: 1.0625}
                      - {item: 'arc_frost:fir_tree', x: -26.7, y: 69, z: 11.5, yaw: 11, scale: 3, scale-y: 4}
                      - {item: 'arc_frost:presents', x: -24.60, y: 67.4, z: 10.86, yaw: 90, scale: 0.8, daily-gift: true}
                      - {item: 'arc_frost:presents', x: -24.60, y: 67.4, z: -8.86, yaw: -90, scale: 0.8}
                    snow-banks:
                      - {item: 'arc_frost:snow/bank', x: -25.555, y: 67, z: 12.545, yaw: 180, scale: 1.18, scale-y: 1}
            """.trimIndent()
            fun load(text: String): OriginPortalsConfig {
                ConfigManager.clear()
                Files.writeString(file, text)
                return OriginPortalsConfig.load(folder, mergeDefaults = false)
            }
            val first = load(data)
            first.santa shouldBe OriginSantaSettings(actor, presents, 6.5, 360, 4.25)
            // Retired snow-banks in an older config must never recreate display entities.
            first.plazaProps.none { it.item.startsWith("arc_frost:snow/") } shouldBe true
            val tree = first.plazaProps.single { it.item == "arc_frost:fir_tree" }
            tree.scaleY shouldBe 4f
            tree.scaleX shouldBe 3f
            first.plazaProps.size shouldBe 4
            ConfigManager.ofModule(folder, "origin-spawn.yml").saveStrict()
            val again = load(Files.readString(file))
            again.santa shouldBe first.santa
            again.plazaProps shouldBe first.plazaProps
            load(data.replace("daily-gift: true", "daily-gift: false")).santa shouldBe null
            load(data.replace("yaw: -90", "yaw: -90, daily-gift: true")).santa shouldBe null
            load(data.replace("reach: 4.25", "reach: 5")).santa shouldBe null
            load(data.replace("10.86", "25")).santa shouldBe null
            val off = load(data.replaceFirst("enabled: true", "enabled: false"))
            off.santa shouldBe null
            off.plazaProps shouldBe emptyList()
            off.winterAtmosphere shouldBe null
        } finally {
            ConfigManager.clear()
            folder.toFile().deleteRecursively()
        }
    }
})
