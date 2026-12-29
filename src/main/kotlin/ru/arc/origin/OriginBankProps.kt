package ru.arc.origin

import org.bukkit.Material
import org.joml.Quaterniond
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val PICK_SIZE = .72
private const val BREAD_SIZE = .53
internal const val BANK_PICK_CARRY = 1.13

// At a horizontal strike the two lowest edges of the pick sprite are (14,12) and (15,11).
// The handle runs through (4.5,11.5). Rotating the diagonal by -45° gives the true tip depth.
internal val bankPickDepth = PICK_SIZE * 10 / (16 * sqrt(2.0))
// The long crust runs from (7,16) to (15,8) in the same diagonal frame.
internal val bankCrustDepth = BREAD_SIZE * 7 / (16 * sqrt(2.0))
internal const val BANK_BOX_HALF = .137

internal fun bankPickGrip(g: ScribeGesture) =
    g.point(-.423, 1.028 + .036 * g.idle.step, .197 + .057 * g.idle.step)

/** FIXED sprites share the actor's wrist pivot. The flower stem and paper have off-diagonal grips. */
internal fun bankHandProp(
    visitor: BankVisitor, grip: JobPoint, yaw: Double, elevation: Double, swivel: Double = .0, spread: Double = .0,
): JobPart {
    val heading = -Math.toRadians(yaw) + swivel
    fun diagonal(key: String, material: Material, size: Double, handle: Double, angle: Double = heading): JobPart {
        val rotation = Quaterniond().rotationY(angle).rotateX(-elevation).rotateY(-PI / 2).rotateZ(-PI / 4)
        return scribeHandheld("bank-$key", grip, material, rotation, size, handle = handle).copy(worldLight = true)
    }
    return when (visitor) {
        BankVisitor.MINER -> diagonal("pick", Material.IRON_PICKAXE, PICK_SIZE, 3.5 / 16)
        BankVisitor.GUARD -> diagonal("sword", Material.IRON_SWORD, .78, 3.5 / 16)
        BankVisitor.BAKER -> diagonal("bread", Material.BREAD, BREAD_SIZE, .18)
        BankVisitor.FARMER -> diagonal("potato", Material.POTATO, .438, .158, heading + .41)
        // The eye is at the lower left of the texture. Point the nose towards Nina.
        BankVisitor.FISH -> diagonal("fish", Material.SALMON, .68, -.018, heading + PI + .71)
        BankVisitor.BRIDE -> {
            val rotation = Quaterniond().rotationY(heading).rotateX(-elevation).rotateY(-PI / 2).rotateZ(-PI / 2)
            scribeHandheld("bank-bouquet", grip, Material.ROSE_BUSH, rotation, .50, handle = .0)
                .copy(worldLight = true).withGrip(-.023, -.180)
        }
        BankVisitor.PIRATE -> {
            val width = .183 + .393 * spread
            JobPart("bank-map", grip, Material.MAP, width, .428, yaw = heading - .51,
                pitch = elevation, fixed = true, worldLight = true).withGrip(.35 * width, -.115)
        }
        else -> error("No hand prop for ${visitor.cycle}")
    }
}

private fun JobPart.withGrip(x: Double, y: Double): JobPart {
    val offset = rotation().transform(Vector3f(-x.toFloat(), -y.toFloat(), .0f))
    return copy(at = at.offset(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble()))
}

/** The courier's left palm stays on the side even when the other hand points at the window. */
internal fun bankParcel(left: JobPoint, yaw: Double): List<JobPart> {
    val angle = -Math.toRadians(yaw)
    val center = left.offset(-.256 * cos(angle), .0, .256 * sin(angle))
    fun layer(key: String, material: Material, w: Double, h: Double, d: Double, up: Double = .0) =
        JobPart("bank-$key", center.offset(dy = up), material, w, h, d, angle, worldLight = true)
    return listOf(
        layer("parcel", Material.STRIPPED_OAK_WOOD, .386, BANK_BOX_HALF * 2, .325),
        layer("string", Material.RED_WOOL, .067, BANK_BOX_HALF * 2 + .004, .333, .002),
        layer("band", Material.RED_WOOL, .394, BANK_BOX_HALF * 2 + .008, .057, .004),
        layer("bow", Material.GOLD_BLOCK, .098, .051, .091, BANK_BOX_HALF + .028),
    )
}

/** The cover, ivory page edges and brass bank seal rotate together around the same spine. */
internal fun bankPassbook(parts: MutableList<JobPart>, center: JobPoint, yaw: Double, tilt: Double) {
    fun layer(key: String, material: Material, y: Double, w: Double, h: Double, d: Double) {
        val at = center.offset(-sin(yaw) * y * sin(tilt), y * cos(tilt), -cos(yaw) * y * sin(tilt))
        parts.add(JobPart("bank-$key", at, material, w, h, d, yaw, pitch = -tilt, worldLight = true))
    }
    layer("cover", Material.WARPED_PLANKS, -.027, .294, .018, .357)
    layer("pages", Material.SMOOTH_SANDSTONE, .0, .279, .039, .343)
    layer("binding", Material.WARPED_PLANKS, .027, .294, .018, .357)
    layer("seal", Material.GOLD_BLOCK, .040, .127, .011, .082)
}

/** One sheet pivots about the ledger's crease; its free edge drives Nina's fingertips. */
internal fun bankLedger(parts: MutableList<JobPart>, desk: JobPoint, page: Double): JobPoint {
    fun layer(key: String, at: JobPoint, material: Material, w: Double, h: Double, d: Double) {
        parts.add(JobPart("ledger-$key", at, material, w, h, d, worldLight = true))
    }
    layer("cover", desk.offset(dy = .015), Material.RED_TERRACOTTA, .529, .030, .337)
    for (s in intArrayOf(-1, 1)) {
        layer("side-$s", desk.offset(dx = s * .123, dy = .054), Material.SMOOTH_SANDSTONE, .235, .048, .310)
    }
    val angle = Math.PI * page
    val center = desk.offset(.109 * cos(angle), .087 + .109 * sin(angle))
    parts.add(JobPart("ledger-leaf", center, Material.WHITE_WOOL, .218, .013, .295, angle,
        pitch = -Math.PI / 2, basePitch = Math.PI / 2, worldLight = true))
    return center.offset(.072 * cos(angle), .090 + .072 * sin(angle), .048)
}

/** The shopping list has one red header and two rows of ink, legible even when shown face-on. */
internal fun bankList(parts: MutableList<JobPart>, at: JobPoint, yaw: Double, tilt: Double) {
    fun strip(key: String, material: Material, z: Double, w: Double, d: Double) {
        val depth = z * cos(tilt) - .013 * sin(tilt)
        val center = at.offset(sin(yaw) * depth, z * sin(tilt) + .013 * cos(tilt), cos(yaw) * depth)
        parts.add(JobPart("list-$key", center, material, w, .006, d, yaw, pitch = -tilt, worldLight = true))
    }
    parts.add(JobPart("list-sheet", at, Material.WHITE_WOOL, .264, .020, .365, yaw, pitch = -tilt, worldLight = true))
    strip("heading", Material.RED_TERRACOTTA, .111, .181, .032)
    strip("ink", Material.GRAY_TERRACOTTA, .033, .200, .022)
    strip("total", Material.GRAY_TERRACOTTA, -.038, .143, .024)
}
