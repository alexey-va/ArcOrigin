package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import kotlin.math.atan2

/** One shared mug per support. The counter keeps its separate, much faster serving animation. */
internal class FairMugStock(at: Location, scene: (Location) -> OriginJobScene) {
    private val world = requireNotNull(at.world)

    private inner class Place(
        val target: FairTarget, val support: Material, val frame: List<JobPart>, val display: OriginJobScene,
    ) {
        var refillAt = 0
        val ready get() = display.parts.isNotEmpty()

        fun supported(): Boolean {
            val p = target.center
            return world.isChunkLoaded(p.blockX shr 4, p.blockZ shr 4) &&
                world.getBlockAt(p.blockX, p.blockY - 1, p.blockZ).type == support &&
                world.getBlockAt(p.blockX, p.blockY, p.blockZ).type.isAir
        }

        fun update(now: Int) {
            val full = now >= refillAt && supported()
            if (ready != full) display.show(if (full) frame else emptyList())
        }
    }

    private val places = buildList {
        // Offsets from the counter in the brewery plan. Local +X is the handle.
        fun addMug(
            name: String, dx: Int, dz: Int, support: Material, handle: BlockFace,
            x: Double = .5, z: Double = .5,
        ) {
            val foot = Location(world, at.blockX + dx + x, at.blockY.toDouble(), at.blockZ + dz + z)
            val u = handle.modX.toDouble()
            val v = handle.modZ.toDouble()
            val yaw = atan2(-v, u)
            val center = foot.clone().add(.065 * u, .217, .065 * v)
            val target = FairTarget(name, center, if (u == .0) .186 else .245, .217, if (v == .0) .186 else .245)
            val origin = foot.jobPoint()
            val frame = FairTavernModel.mug().map { part ->
                val p = part.at
                part.copy(at = origin.offset(u * p.x - v * p.z, .178 + p.y, v * p.x + u * p.z), yaw = yaw)
            }
            add(Place(target, support, frame, scene(center)))
        }

        addMug("rail-west", -18, -3, Material.ANVIL, BlockFace.SOUTH)
        addMug("rail-north", -15, -17, Material.ANVIL, BlockFace.EAST)
        addMug("rail-east", 6, -14, Material.ANVIL, BlockFace.NORTH)
        // Leave the plate at the centre and the waiter's drink at +.38 X. Handles face the aisle.
        addMug("table-north", -11, -12, Material.STRIPPED_SPRUCE_LOG, BlockFace.SOUTH, .17, .83)
        addMug("table-south", -11, -5, Material.STRIPPED_SPRUCE_LOG, BlockFace.NORTH, .17, .17)
        addMug("table-east", 2, -6, Material.STRIPPED_SPRUCE_LOG, BlockFace.WEST, .17, .17)
        addMug("stage-west", 6, -8, Material.NOTE_BLOCK, BlockFace.WEST)
        addMug("stage-south", 7, -7, Material.NOTE_BLOCK, BlockFace.SOUTH)
    }

    private var nextCheck = 0

    fun tick(now: Int, nearby: Boolean) {
        if (now < nextCheck) return
        if (!nearby) {
            if (nextCheck != 0) {
                for (p in places) if (p.ready) p.display.show(emptyList())
                nextCheck = 0
            }
            return
        }
        nextCheck = now + 10
        for (p in places) p.update(now)
    }

    fun targets() = places.mapNotNull { if (it.ready) it.target else null }

    fun available(key: String) = places.firstOrNull { it.target.key == key && it.ready && it.supported() }?.target

    fun take(target: FairTarget, now: Int) {
        val place = places.first { it.target === target }
        place.refillAt = now + 100
        place.display.show(emptyList())
    }
}
