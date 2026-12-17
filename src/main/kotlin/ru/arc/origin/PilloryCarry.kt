package ru.arc.origin

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.inventory.MainHand
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

private data class Grip(val center: Vector3f, val rotation: Quaternionf) {
    fun transform(part: JobPart): Transformation {
        val size = Vector3f(part.width.toFloat(), part.height.toFloat(), part.depth.toFloat())
        val local = part.rotation()
        val corner = local.transform(Vector3f(size).mul(-.5f))
            .add(part.at.x.toFloat(), part.at.y.toFloat(), part.at.z.toFloat())
        return Transformation(rotation.transform(corner).add(center), Quaternionf(rotation).mul(local), size, Quaternionf())
    }
}

private val Player.handSide get() = if (mainHand == MainHand.RIGHT) 1f else -1f

private fun Player.pilloryHand(): Grip {
    val turn = Quaternionf().rotationY(Math.toRadians(180.0 - bodyYaw).toFloat())
    val palm = Vector3f(.37f * handSide, if (isSneaking) .59f else .84f, -.20f)
    return Grip(turn.transform(palm).sub(0f, height.toFloat(), 0f), turn)
}

internal fun originPilloryRelease(player: Player): Location {
    val palm = player.pilloryHand().center
    return player.location.add(palm.x.toDouble(), player.height + palm.y, palm.z.toDouble())
}

// CENTER rotates the entire transform with the local camera. Only the passenger-to-eye gap is world vertical.
private fun Player.pilloryView(): Grip {
    val angle = Math.toRadians(pitch.toDouble())
    val gap = height - eyeHeight
    val side = handSide
    // Turn the bruised corner towards the eye on either side of the screen.
    val turn = Quaternionf().rotationYXZ(-.86f - .42f * side, .18f, 0f)
    return Grip(Vector3f(.43f * side, (-.30 - gap * cos(angle)).toFloat(),
        (-.94 - gap * sin(angle)).toFloat()), turn)
}

internal class PilloryCarry(private val renderer: PaperPacketDisplays) {
    private class View {
        val displays = mutableListOf<PacketBlockDisplay>()
        private var pose: Grip? = null

        fun update(next: Grip, parts: List<JobPart>) {
            if (next == pose) return
            displays.forEachIndexed { index, display ->
                display.interpolationDuration = if (pose == null) 0 else 1
                display.transformation = next.transform(parts[index])
            }
            pose = next
        }

        fun remove() = displays.forEach(PacketBlockDisplay::remove)
    }

    private class Carried(val parts: List<JobPart>, val item: PilloryThrow?, val expires: Long) {
        val hand = View()
        val camera = View()

        fun update(player: Player) {
            hand.update(player.pilloryHand(), parts)
            camera.update(player.pilloryView(), parts)
        }

        fun remove() {
            hand.remove()
            camera.remove()
        }
    }

    private val carried = mutableMapOf<UUID, Carried>()
    val holders: Set<UUID> get() = carried.keys.toSet()

    fun held(id: UUID): PilloryThrow? = carried[id]?.item

    fun take(player: Player, item: PilloryThrow, now: Long = System.currentTimeMillis()) {
        if (held(player.uniqueId) == item) return
        equip(player, Carried(originPilloryItem(item), item, now + 12_000))
    }

    // The vignette owns its timeout and any transfer to another player.
    fun model(player: Player, parts: List<JobPart>) {
        require(parts.isNotEmpty() && parts.all { it.block })
        equip(player, Carried(parts, null, Long.MAX_VALUE))
    }

    private fun equip(player: Player, prop: Carried) {
        val id = player.uniqueId
        val anchor = player.location.apply { yaw = 0f; pitch = 0f }
        try {
            for (view in listOf(prop.hand, prop.camera)) {
                val personal = view === prop.camera
                for (part in prop.parts) {
                    val display = renderer.spawnBlock(anchor, part.material.createBlockData())
                    view.displays += display
                    display.isVisibleByDefault = !personal
                    if (personal) display.showTo(id) else display.hideFrom(id)
                    display.billboard = if (personal) Display.Billboard.CENTER else Display.Billboard.FIXED
                    display.viewRange = PILLORY_VIEW_RANGE
                    display.brightness = Display.Brightness(15, 15)
                    display.pauseWhenNotObserved = false
                }
            }
            prop.update(player)
            prop.hand.displays.forEach { it.attachTo(player) }
            prop.camera.displays.forEach { it.attachTo(player) }
        } catch (failure: Exception) {
            prop.remove()
            throw failure
        }
        carried.put(id, prop)?.remove()
    }

    fun tick(now: Long = System.currentTimeMillis()) {
        carried.entries.removeIf { (id, prop) ->
            val player = Bukkit.getPlayer(id)?.takeIf { it.isOnline && now < prop.expires }
            if (player == null) prop.remove() else prop.update(player)
            player == null
        }
    }

    fun drop(id: UUID) {
        carried.remove(id)?.remove()
    }

    fun clear() {
        carried.values.forEach(Carried::remove)
        carried.clear()
    }
}
