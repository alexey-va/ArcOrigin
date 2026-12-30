package ru.arc.origin

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

internal data class ArtisanFrame(val pose: ScribePose, val parts: List<JobPart>)
internal data class ArtisanCue(val tick: Int, val at: JobPoint, val pitch: Float, val sound: () -> Sound)

internal interface ArtisanSequence {
    val duration: Int
    val cues: List<ArtisanCue>
    fun frame(tick: Int): ArtisanFrame
}

/** Identity is pinned separately from the venue's reloadable route and timing. Never borrow a replacement NPC. */
internal enum class Artisan(
    val id: Int,
    val uuid: UUID,
    val shirt: Material,
    val trim: Material,
    val apron: Material,
    val trousers: Material,
    val glove: Material,
    val headwear: OriginHeadwear? = null,
) {
    BRAN(355, UUID.fromString("7b7a6529-09d8-4f63-8cd9-0d99e93248ff"),
        Material.RED_TERRACOTTA, Material.CUT_COPPER, Material.BROWN_TERRACOTTA,
        Material.GRAY_TERRACOTTA, Material.BROWN_WOOL),
    DORAN(358, UUID.fromString("be2b2460-4d86-4558-9629-3b7ff6ccbc73"),
        Material.CYAN_TERRACOTTA, Material.COPPER_BLOCK, Material.BROWN_TERRACOTTA,
        Material.BROWN_WOOL, Material.GRAY_TERRACOTTA),
    EDGAR(349, UUID.fromString("88a32d61-e684-478e-b2e8-6e2fe739dd27"),
        Material.SMOOTH_SANDSTONE, Material.BROWN_WOOL, Material.BROWN_TERRACOTTA,
        Material.RED_TERRACOTTA, Material.BROWN_TERRACOTTA,
        OriginHeadwear("fantasy_npc:mechanic_glasses", 1.8, .14, .015)),
    MILA(350, UUID.fromString("9b6b7f2c-65c1-458b-ad81-f77a7852943f"),
        Material.RED_TERRACOTTA, Material.SMOOTH_SANDSTONE, Material.BROWN_TERRACOTTA,
        Material.GRAY_TERRACOTTA, Material.WHITE_TERRACOTTA),
    ARTHUR(367, UUID.fromString("c46e56ea-96f7-4770-8f71-c9ed234ba01b"),
        Material.BLUE_WOOL, Material.RED_WOOL, Material.BLACK_WOOL,
        Material.BLACK_TERRACOTTA, Material.WHITE_TERRACOTTA),
    GUIDE(447, UUID.fromString("fb8f3d0e-2e02-420f-bcff-4ea6696a8dcb"),
        Material.RED_TERRACOTTA, Material.LIGHT_BLUE_TERRACOTTA, Material.BROWN_TERRACOTTA,
        Material.GRAY_TERRACOTTA, Material.BROWN_WOOL),
    GARRETT(426, UUID.fromString("5db29a65-f3d7-46bc-87c7-373c7897f19b"),
        Material.CYAN_TERRACOTTA, Material.GOLD_BLOCK, Material.POLISHED_DEEPSLATE,
        Material.GRAY_WOOL, Material.BROWN_TERRACOTTA),
    GRIGORY(OriginMaster.GRIGORY.npcId, OriginMaster.GRIGORY.uuid,
        Material.SMOOTH_SANDSTONE, Material.BROWN_TERRACOTTA, Material.RED_TERRACOTTA,
        Material.BROWN_WOOL, Material.WHITE_TERRACOTTA),
    EMMA(369, UUID.fromString("54436e45-ffca-4945-a841-d9876f48ce6f"),
        Material.RED_NETHER_BRICKS, Material.PINK_TERRACOTTA, Material.GRAY_WOOL,
        Material.GRAY_CONCRETE, Material.WHITE_TERRACOTTA),
    JASPER(411, UUID.fromString("f4484211-2f1f-4f93-84cc-02b496f518f7"),
        Material.BROWN_WOOL, Material.RED_WOOL, Material.SMOOTH_SANDSTONE,
        Material.GREEN_TERRACOTTA, Material.WHITE_TERRACOTTA,
        OriginHeadwear("fantasy_npc:cook_hat", 1.56, .185, -.015)),
    MATEO(OriginMaster.MATEO.npcId, OriginMaster.MATEO.uuid,
        Material.WHITE_TERRACOTTA, Material.RED_WOOL, Material.BLACK_WOOL,
        Material.GRAY_CONCRETE, Material.TERRACOTTA),
    REMI(405, UUID.fromString("d4342fdb-3749-4a5a-b6c5-e505022d6e60"),
        Material.BROWN_WOOL, Material.YELLOW_TERRACOTTA, Material.GREEN_TERRACOTTA,
        Material.BROWN_TERRACOTTA, Material.TERRACOTTA),
    CHRIS(OriginMaster.CHRIS.npcId, OriginMaster.CHRIS.uuid,
        Material.RED_WOOL, Material.WHITE_TERRACOTTA, Material.RED_NETHER_BRICKS,
        Material.GRAY_TERRACOTTA, Material.WHITE_TERRACOTTA),
    NINA(466, UUID.fromString("91545305-b9f0-499c-bc9c-866dd757363a"),
        Material.LIGHT_BLUE_TERRACOTTA, Material.CYAN_TERRACOTTA, Material.SMOOTH_SANDSTONE,
        Material.LIGHT_BLUE_TERRACOTTA, Material.WHITE_TERRACOTTA),
    ZINAIDA(467, UUID.fromString("41fb5709-91ec-40a0-8ed3-00ae7373d9a2"),
        Material.WHITE_WOOL, Material.PINK_TERRACOTTA, Material.BROWN_TERRACOTTA,
        Material.LIGHT_GRAY_TERRACOTTA, Material.WHITE_TERRACOTTA),
    TAISIYA(468, UUID.fromString("bd9c4203-6cea-45a6-99f9-7d7f3daebc73"),
        Material.BROWN_WOOL, Material.SMOOTH_SANDSTONE, Material.RED_TERRACOTTA,
        Material.GREEN_TERRACOTTA, Material.WHITE_TERRACOTTA);

    val bankActor get() = this == NINA || this == ZINAIDA || this == TAISIYA
    val villager get() = this == MATEO || this == REMI
    val greetsVisitors get() = this == MILA || this == ARTHUR || this == GRIGORY || this == MATEO || this == GUIDE

    companion object {
        fun byId(id: Int) = entries.firstOrNull { it.id == id }
    }
}

internal fun World.artisanAudience(point: JobPoint, range: Double): Boolean {
    val at = point.inWorld(this)
    return name == GUILD_WORLD && isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) &&
        getNearbyPlayers(at, range) {
            !it.isDead && it.gameMode != GameMode.SPECTATOR && !it.hasMetadata("NPC")
        }.isNotEmpty()
}

/** A venue owns its work pose, props and sounds. The same body stays at the station between shifts. */
internal class OriginArtisan(
    private val world: World, displays: PaperPacketDisplays, val role: Artisan, home: JobPoint,
) : AutoCloseable {
    private val actor = OriginScribeActor(world, displays, FRAME, role.id, role.uuid, home)
    private val props = OriginJobScene(displays, world, FRAME, displayRange = 32f / 64f,
        poseAt = actor::propPose, audienceAt = actor.audienceAt)
    private var previous = -1
    val displayCount get() = props.parts.size + actor.displayCount

    fun start() = actor.start()

    fun show(frame: ArtisanFrame): Boolean {
        if (!actor.show(frame.pose)) return false
        props.show(frame.parts)
        return true
    }

    fun show(sequence: ArtisanSequence, tick: Int): Boolean {
        if (!show(sequence.frame(tick))) return false
        // Sounds belong to the displayed contact, after the client's two ticks of interpolation.
        val visible = tick - FRAME
        for (cue in sequence.cues) {
            if (cue.tick <= previous || cue.tick > visible) continue
            val at = cue.at.inWorld(world)
            for (viewer in world.getNearbyPlayers(at, 10.0)) viewer.playSound(at, cue.sound(), .24f, cue.pitch)
        }
        previous = visible
        return true
    }

    override fun close() {
        try { actor.close() } finally { props.close() }
    }

    companion object { const val FRAME = 2 }
}
