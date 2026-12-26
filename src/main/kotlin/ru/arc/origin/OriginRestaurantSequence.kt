package ru.arc.origin

import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.inventory.ItemStack
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/** Mateo draws both vessels from the service side. The dining lease takes the filled mug at the far end. */
internal class OriginRestaurantSequence(
    val stand: JobPoint,
    val bench: JobPoint,
    val config: OriginDiningLifeConfig = OriginDiningLifeConfig(mug = DiningProp("minecraft:potion", .65f, .20475f)),
    val cup: (() -> ItemStack)? = null,
    val bottle: (() -> ItemStack)? = null,
) : ArtisanSequence {
    override val duration = 136

    // At home the station is a block ahead and a block to the right. Keep the ledge square to its
    // block even if the villager's feet shift slightly. The native half-turn faces the handle along +Z.
    private val yaw = round(atan2(stand.z - bench.z, bench.x - stand.x) / (PI / 2) - .5) * (PI / 2)
    private fun JobPoint.local(x: Double, y: Double, z: Double) =
        offset(x * cos(yaw) + z * sin(yaw), y, z * cos(yaw) - x * sin(yaw))

    private fun JobPoint.toPoint(end: JobPoint, amount: Double, lift: Double = .0): JobPoint {
        if (amount <= .0) return this
        if (amount >= 1.0) return end
        val d = (end - this) * amount
        return offset(d.x, d.y + sin(PI * amount) * lift, d.z)
    }

    // restaurant_mug_empty has a one-pixel bottom, a 3 x 3 opening and a five-pixel rim.
    private val pixel = config.emptyMug.scale * 1.38 / 16
    private val rim = 5 * pixel
    private val bottleGrip = config.pouringBottle.scale * 1.38 * 2.5 / 16
    private val neck = config.bottleMouthY.toDouble() + config.pouringBottle.lift - bottleGrip
    private val tray = bench.local(-.631, -.545, .0)
    private val seat = bench.local(-.197, .0, .045)
    private val spill = seat.offset(dy = rim)
    private val pocket = bench.local(-.748, -.186, .478)

    override val cues = listOf(
        ArtisanCue(22, bench.local(-.238, .0, -.047), .83f) { Sound.BLOCK_WOOL_HIT },
        ArtisanCue(28, bench.local(-.238, .0, .214), 1.09f) { Sound.BLOCK_WOOL_HIT },
        ArtisanCue(56, seat, 1.43f) { Sound.BLOCK_DECORATED_POT_PLACE },
        ArtisanCue(70, spill, .91f) { Sound.ITEM_BOTTLE_FILL },
        ArtisanCue(82, spill, 1.16f) { Sound.ITEM_BOTTLE_FILL },
        ArtisanCue(110, bench, 1.62f) { Sound.BLOCK_DECORATED_POT_PLACE },
    )

    override fun frame(tick: Int): ArtisanFrame {
        val t = tick.coerceIn(0, duration)
        fun ease(a: Int, b: Int) = ((t - a).toDouble() / (b - a)).coerceIn(.0, 1.0).let { it * it * (3 - 2 * it) }
        fun hold(a: Int, b: Int, c: Int, d: Int) = ease(a, b) - ease(c, d)

        // The cloth unfolds out of the apron. It clears the edge before descending onto the carpet.
        val wipe = hold(9, 17, 28, 36)
        val sweep = ease(17, 22) - ease(22, 28)
        val cloth = pocket.toPoint(bench.local(-.238 + .040 * sin(PI * sweep), .012, .214 - .261 * sweep), wipe, .179)
        val clean = hold(9, 14, 34, 36)

        // Lift vertically behind the lip first. Only the last push moves the filled mug to its pickup anchor.
        val mug = tray.local(.0, .0, .273).offset(dy = .601 * ease(38, 47))
            .toPoint(seat, ease(47, 56), .021).toPoint(bench, ease(98, 110))
        val handle = mug.local(.0, 2.85 * pixel, 3.5 * pixel)
        val upright = tray.local(.0, bottleGrip, -.415).offset(dy = .643 * hold(32, 43, 112, 121))
            .toPoint(bench.local(-.291 + .118 * ease(65, 90), .103 + bottleGrip, -.439), hold(43, 54, 103, 112), .071)

        // Aim the lip, then solve the grip down the bottle's axis. Two small wrist rolls accompany the glugs.
        val tip = hold(51, 66, 90, 101)
        val pulse = sin(PI * (t - 66) / 6) * hold(65, 69, 86, 90)
        val pitch = tip * (1.825 + .084 * pulse)
        val turn = .295 * tip
        fun JobPoint.along(length: Double) = local(
            length * sin(turn) * sin(pitch), length * cos(pitch), length * cos(turn) * sin(pitch),
        )
        val aim = spill.local(.011 * pulse, .59 * config.pourHeight + .024 * pulse, .0)
        val grip = upright.toPoint(aim.along(-neck), tip, .047)
        val mouth = grip.along(neck)

        val parts = buildList {
            add(JobPart("ledge", tray.offset(dy = -.022), Material.DARK_OAK_PLANKS, .262, .044, 1.0, yaw))
            if (clean > .0) {
                add(JobPart("cloth", cloth, Material.WHITE_WOOL, .215 * clean, .024, .176 * clean, yaw))
                add(JobPart("hem", cloth.local(.067 * clean, .013, .0), Material.CYAN_WOOL, .022 * clean, .003, .174 * clean, yaw))
            }
            add(JobPart("mug", mug.offset(dy = config.emptyMug.lift.toDouble()), Material.BOWL,
                config.emptyMug.scale.toDouble(), yaw = yaw, item = cup, ground = true))
            add(JobPart("bottle", mouth.along(-config.bottleMouthY.toDouble()), Material.GLASS_BOTTLE,
                config.pouringBottle.scale.toDouble(), yaw = yaw + turn, pitch = pitch, item = bottle, ground = true))

            val fill = ease(70, 92)
            val level = pixel + (rim - pixel) * fill
            val froth = .027 * ease(78, 92)
            val depth = level - pixel - froth
            val width = pixel * 2.98
            if (depth > .0) add(JobPart("ale", mug.offset(dy = pixel + depth / 2),
                Material.HONEYCOMB_BLOCK, width, depth, width, yaw))
            if (froth > .0) {
                add(JobPart("foam", mug.offset(dy = level - froth / 2), Material.QUARTZ_BLOCK, width, froth, width, yaw))
                add(JobPart("crown", mug.offset(dy = level), Material.YELLOW_CONCRETE, width * .65, .003, width * .65, yaw))
            }
            // A falling leading edge, then a short trailing edge after he rights the bottle.
            val column = mouth.y - mug.y - level
            val down = column * ease(66, 70)
            val tail = column * ease(88, 92)
            if (down > tail) {
                val radius = .035 + .006 * pulse
                add(JobPart("stream", mouth.offset(dy = -(down + tail) / 2), Material.YELLOW_CONCRETE,
                    radius, down - tail, radius, yaw))
            }
        }

        val approach = hold(0, 16, 119, 136)
        val push = hold(97, 108, 108, 117)
        val dip = hold(23, 30, 38, 47) + hold(109, 118, 123, 131)
        // Straighten as the cup clears the edge, leaving space for the villager's profile.
        val lift = hold(36, 43, 49, 56)
        val release = hold(94, 103, 112, 119)
        val straighten = hold(6, 11, 13, 18) + hold(26, 31, 34, 41) + hold(112, 116, 119, 123)
        val work = bench.local(-.916 + .016 * push - .090 * lift, stand.y - bench.y, .017)
        val feet = stand.toPoint(work, approach)
        val face = -180.0 - Math.toDegrees(yaw) + 90 * hold(0, 16, 120, 136) - 19 * push - 11 * sweep
        val stride = 2 * PI * approach
        val gaze = seat.toPoint(cloth, hold(13, 17, 27, 30)).toPoint(mug, ease(52, 56))
            .toPoint(mouth, hold(47, 62, 89, 99))
            .toPoint(mug.offset(dy = rim), ease(96, 106))
            .local(.150 * lift + .042 * straighten, .152 * lift + .098 * straighten, -.086 * lift + .105 * release)
        val pose = ScribePose(feet, face, feet.local(.0, 1.62, -1.0).toPoint(gaze, hold(1, 16, 113, 133)),
            lean = .216 * approach + .096 * push - .266 * lift - .180 * straighten,
            crouch = .169 * dip + .033 * wipe, stride = stride)
        val left = scribeRestHand(pose, false).toPoint(grip, hold(19, 32, 121, 130))
        val right = scribeRestHand(pose, true).toPoint(cloth.offset(dy = .098), hold(1, 10, 35, 40))
            .toPoint(handle, hold(33, 38, 110, 124), .343 * ease(108, 110))
            .local(.0, .0, .087 * hold(110, 117, 119, 124))
        return ArtisanFrame(pose.copy(right = right, left = left), parts)
    }
}
