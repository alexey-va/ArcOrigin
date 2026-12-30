package ru.arc.origin

import com.google.gson.Gson
import org.bukkit.Material
import org.joml.Quaterniond
import org.joml.Vector3d
import ru.arc.origin.scene.OriginScenePoint
import java.io.File
import kotlin.math.abs
import kotlin.math.round

/** Bake directly from the live pose functions. Never maintain a second set of body dimensions. */
internal object OriginBankModelExport {
    private val directions = listOf("down", "up", "north", "south", "west", "east")
    private val full = listOf(.0, .0, 16.0, 16.0)
    private fun clean(value: Double) = if (abs(value) < .0000005) .0 else round(value * 1e6) / 1e6
    private fun Vector3d.values() = listOf(clean(x), clean(y), clean(z))
    private fun JobPart.axes() = Quaterniond().rotationX(basePitch).rotateY(yaw).rotateX(pitch)

    data class Rotation(val origin: List<Double>, val x: Double, val y: Double, val z: Double)
    data class Face(val texture: String, val uv: List<Double> = full)
    data class Element(
        val from: List<Double>, val to: List<Double>, val faces: Map<String, Face>, val rotation: Rotation? = null,
    )

    /** The native item renderer applies a half turn about Y before the model's FIXED transform. */
    data class Mesh(val textures: Map<String, String>, val elements: List<Element>) {
        val display = mapOf("fixed" to mapOf("rotation" to listOf(0, 180, 0)))
    }

    private fun texture(material: Material, side: String) = when (material) {
        Material.SMOOTH_SANDSTONE -> "sandstone_top"
        Material.STRIPPED_OAK_WOOD -> "stripped_oak_log"
        Material.HAY_BLOCK -> if (side == "up" || side == "down") "hay_block_top" else "hay_block_side"
        else -> material.name.lowercase()
    }

    fun mesh(pivot: JobPart, parts: List<JobPart>): Mesh {
        val textures = linkedMapOf<String, String>()
        val elements = mutableListOf<Element>()
        val inverse = pivot.axes().invert()
        val scales = Vector3d(pivot.width, pivot.height, pivot.itemDepth)
        for (part in parts) {
            check(part.block && part.worldLight)
            val delta = part.at - pivot.at
            val center = inverse.transform(Vector3d(delta.x, delta.y, delta.z)).div(scales).mul(16.0).add(8.0, 8.0, 8.0)
            val half = Vector3d(part.width, part.height, part.depth).div(scales).mul(8.0)
            val from = Vector3d(center).sub(half).values()
            val to = Vector3d(center).add(half).values()
            check((from + to).all { it in -16.0..32.0 })
            val angles = Quaterniond(inverse).mul(part.axes()).getEulerAnglesZYX(Vector3d()).mul(180.0 / Math.PI).values()
            val rotation = if (angles.all { it == .0 }) null else Rotation(center.values(), angles[0], angles[1], angles[2])
            val faces = directions.associateWith { side ->
                val key = texture(part.material, side)
                textures[key] = "minecraft:block/$key"
                Face("#$key")
            }
            elements.add(Element(from, to, faces, rotation))
        }
        // The two ribbons are flush with the parcel's bottom. Cut out the covered rectangles, leaving
        // exactly one owner for every surface pixel and preserving each original block's full UV range.
        if (pivot.key == "bank-parcel") {
            val string = parts.indexOfFirst { it.key == "bank-string" }
            val band = parts.indexOfFirst { it.key == "bank-band" }
            cutBottom(elements, parts.indexOfFirst { it.key == "bank-parcel" }, elements[string], elements[band])
            cutBottom(elements, string, null, elements[band])
        }
        textures["particle"] = textures.values.first()
        return Mesh(textures, elements)
    }

    private fun cutBottom(elements: MutableList<Element>, index: Int, string: Element?, band: Element) {
        val base = elements[index]
        elements[index] = base.copy(faces = base.faces - "down")
        val (left, y, back) = base.from
        val (right, _, front) = base.to
        val xs = if (string == null) listOf(left to right) else listOf(left to string.from[0], string.to[0] to right)
        fun u(x: Double) = clean(16 * (x - left) / (right - left))
        fun v(z: Double) = clean(16 * (front - z) / (front - back))
        for ((x0, x1) in xs) for ((z0, z1) in listOf(back to band.from[2], band.to[2] to front)) {
            val face = base.faces.getValue("down").copy(uv = listOf(u(x0), v(z1), u(x1), v(z0)))
            elements.add(Element(listOf(x0, y, z0), listOf(x1, y, z1), mapOf("down" to face)))
        }
    }

    fun write(root: File, path: String, mesh: Mesh) {
        val gson = Gson()
        fun write(key: String, data: Any) {
            val file = root.resolve("assets/arc/$key/$path.json")
            file.parentFile.mkdirs()
            file.writeText(gson.toJson(data) + "\n")
        }
        write("items/blokbank", mapOf("model" to mapOf("type" to "minecraft:model", "model" to "arc:item/blokbank/$path")))
        write("models/item/blokbank", mesh)
    }

    fun seat(visitor: BankVisitor, floor: Double, yaw: Float = 0f): ArtisanFrame {
        val feet = JobPoint(.0, floor, .0)
        val stage = BankStage(feet, feet, feet, feet, feet)
        val seat = BankSeat(visitor, OriginScenePoint(.0, floor, .0, yaw))
        return seat.frame(BankCue(visitor.cycle, "idle", 0, stage), 1.0)
    }
}
