package ru.arc.origin

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.ResolvableProfile
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockSupport
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import kotlin.math.floor
import kotlin.random.Random

/** The visitor keeps normal movement, both hands and their real equipment throughout. */
internal class FairGoblin(fair: FairPlay, at: Location) : FairAct(fair, at) {
    private val taunts = OriginJobDeck(listOf("Догони себя!", "Как в зеркало!", "Кто тут настоящий?"))
    private val blushes = OriginJobDeck(listOf("Ладно, нос твой!", "Я только примерил!", "А мне шло..."))
    private val resting = mutableMapOf<UUID, Int>()
    private var next = 0
    private var run: FairGoblinRun? = null
    private val mask = moving(1.0) { run?.feet?.clone()?.add(.0, .65, .0) }
    private val actor = scene(2) { mask }
    val snowRun get() = run
    val snowParts get() = actor.parts
    private var skin: (() -> ItemStack)? = null
    private var hit = emptyList<FairTarget>()

    override fun tick(t: Int, viewers: List<Player>) {
        val trick = run
        if (trick == null) {
            if (t >= next && viewers.isNotEmpty()) visit(t, viewers)
            return
        }
        val player = viewers.firstOrNull { it.uniqueId == trick.player }
        if (player == null || !available(player) || player.location.distanceSquared(at) > 7 * 7 ||
            !trick.advance(player.location, player.eyeLocation, player.isSneaking) || !clear(trick.feet)) {
            if (trick.finished) puff(trick.feet)
            leave(trick.player)
            return
        }
        if (trick.snatching) {
            val eye = player.eyeLocation
            val reach = trick.feet.clone().add(.0, .87, .0).subtract(eye).toVector()
            if (reach.lengthSquared() < 1e-6 ||
                world.rayTraceBlocks(eye, reach, reach.length(), FluidCollisionMode.NEVER, true) != null) {
                leave(trick.player)
                return
            }
            // Snapshot the already connected profile once. Never resolve a name or fetch a skin.
            val copy = ItemStack.of(Material.PLAYER_HEAD)
            copy.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(player.playerProfile))
            skin = { copy }
            world.playSound(trick.feet, Sound.ENTITY_ITEM_PICKUP, .34f, 1.65f)
        }
        if (trick.chasing && trick.tick == 0) {
            world.playSound(trick.feet, Sound.ITEM_ARMOR_EQUIP_LEATHER, .46f, 1.42f)
            speak(trick, taunts.draw())
        } else if (trick.chasing && trick.tick == 84) {
            speak(trick, if (player.isSneaking) "И я так умею!" else "Смотри, я — это ты!")
        }
        if (trick.tick % 2 == 0) draw(trick)
    }

    private fun visit(t: Int, viewers: List<Player>) {
        next = t + 30
        resting.entries.removeIf { it.value <= t }
        val player = viewers.filter { it.uniqueId !in resting && it.location.distanceSquared(at) <= 3.65 * 3.65 }
            .randomOrNull() ?: return
        if (!available(player)) return
        val trick = FairGoblinRun.enter(player.uniqueId, at, player.location, if (Random.nextBoolean()) 1 else -1) ?: return
        if (!clear(trick.feet)) return
        next = t + (45..75).random() * 20
        resting[player.uniqueId] = t + 180 * 20
        run = trick
        puff(trick.feet)
        draw(trick)
    }

    private fun available(player: Player) = fair.free(player) && player.isVisibleByDefault &&
        !player.isFlying && !player.isGliding && !player.isSwimming &&
        world.players.none { it !== player && !it.canSee(player) }

    private fun clear(feet: Location): Boolean {
        val y = at.blockY
        for (x in floor(feet.x - .49).toInt()..floor(feet.x + .49).toInt()) {
            for (z in floor(feet.z - .49).toInt()..floor(feet.z + .49).toInt()) {
                if (!world.isChunkLoaded(x shr 4, z shr 4) ||
                    !world.getBlockAt(x, y - 1, z).blockData.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)) return false
                for (i in y..y + 2) {
                    val block = world.getBlockAt(x, i, z)
                    if (!block.isPassable || block.isLiquid) return false
                }
            }
        }
        return true
    }

    private fun draw(trick: FairGoblinRun) {
        val parts = trick.frame(skin)
        actor.show(parts)
        hit = if (trick.chasing) listOf(
            FairTarget("catch", parts.first { it.key == "mask" }.at.inWorld(world), .52, .425, .52),
            FairTarget("catch", trick.feet.clone().add(.0, .355, .0), .43, .36, .43),
        ) else emptyList()
    }

    private fun speak(trick: FairGoblinRun, line: String) {
        fun anchor() = trick.feet.clone().add(.0, 1.51, .0)
        fair.say(anchor(), line) { if (run === trick) anchor() else null }
    }

    private fun puff(feet: Location) = world.spawnParticle(Particle.POOF, feet.clone().add(.0, .43, .0),
        6, .16, .21, .16, .023)

    fun swing(id: UUID) = run?.swing(id)

    override fun targets(player: Player): List<FairTarget> =
        if (run?.player == player.uniqueId) hit else emptyList()

    override fun click(player: Player, key: String) {
        val trick = run ?: return
        if (key != "catch" || !available(player) || !trick.catch(player.uniqueId)) return
        hit = emptyList()
        world.playSound(trick.feet, Sound.ENTITY_RABBIT_JUMP, .41f, 1.35f)
        speak(trick, blushes.draw())
    }

    override fun leave(id: UUID) {
        if (run?.player != id) return
        run = null
        skin = null
        hit = emptyList()
        actor.close()
    }

    override fun close() {
        run?.let { leave(it.player) }
        resting.clear()
        super.close()
    }
}
