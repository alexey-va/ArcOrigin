package ru.arc.origin

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper
import com.github.retrooper.packetevents.netty.channel.ChannelHelper
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.item.ItemStack as PacketItem
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.protocol.player.Equipment
import com.github.retrooper.packetevents.protocol.player.User
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import io.github.retrooper.packetevents.util.SpigotConversionUtil
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.logging.ArcLogging.warn
import ru.arc.paper.api.VisualPacketAdmission
import ru.arc.paper.packet.PaperVisualPackets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Mateo's requests and Edgar's return outline depend on native tracking. Only conceal their mesh.
 * Never set server invisibility, change public equipment, or override somebody else's glowing bit. */
internal class OriginScribeTracking(private val entityId: Int) :
    PacketListenerAbstract(PacketListenerPriority.HIGH), AutoCloseable {
    private class State(val user: User, val hidden: Boolean, val native: Byte) {
        @Volatile var admitted = false
        @Volatile var pairing = false
    }
    @Volatile private var closed = false
    private val retired = AtomicBoolean()
    private val states = ConcurrentHashMap<UUID, State>()
    private val packets = PaperVisualPackets(ArcOriginPlugin.instance, "worker-visibility")
    private val api = PacketEvents.getAPI()

    init { api.eventManager.registerListener(this) }

    fun admitted(viewer: Player) = states[viewer.uniqueId]?.let { it.hidden && it.admitted } == true
    fun selected(viewer: Player) = states[viewer.uniqueId]?.hidden == true

    fun pairing(viewer: Player) {
        states[viewer.uniqueId]?.takeIf { it.hidden }?.pairing = true
    }

    fun set(viewer: Player, actor: LivingEntity, hidden: Boolean): Boolean {
        val viewerId = viewer.uniqueId
        val user = api.playerManager.getUser(viewer)
        if (!viewer.isOnline || !actor.isValid || user == null || viewer.world !== actor.world ||
            (!hidden && !actor.isTrackedBy(viewer))) {
            states.remove(viewerId)
            return false
        }
        check(actor.entityId == entityId)
        val native = SpigotConversionUtil.getEntityMetadata(actor)
            .first { it.index == 0 && it.type == EntityDataTypes.BYTE }.value as Byte
        val state = State(user, hidden, native)
        states[viewerId] = state
        val flags = if (hidden) concealedFlags(native) else native
        val channel = user.channel
        ChannelHelper.runInEventLoop(channel) { send(viewerId, state, flags) }
        val hands = actor.equipment ?: return true
        val clothes = mutableMapOf<EquipmentSlot, ItemStack?>()
        for (slot in slots) {
            val item = hands.getItem(slot)
            if (!item.type.isAir) clothes[slot] = if (hidden) ItemStack.empty() else item
        }
        if (clothes.isNotEmpty()) viewer.sendEquipmentChange(actor, clothes)
        return true
    }

    /** Retain only the latest transition for that connection, including restoration during shutdown. */
    private fun send(id: UUID, state: State, flags: Byte) {
        if (states[id] !== state) return
        val channel = state.user.channel
        if (!ChannelHelper.isOpen(channel)) {
            finish(id, state)
            return
        }
        val update = WrapperPlayServerEntityMetadata(entityId, listOf(EntityData(0, EntityDataTypes.BYTE, flags)))
        try {
            when (packets.write(channel, listOf(update), cleanup = !state.hidden)) {
                VisualPacketAdmission.ALLOWED -> {
                    ChannelHelper.flush(channel)
                    if (state.hidden) state.admitted = true else finish(id, state)
                }
                VisualPacketAdmission.CLOSED -> finish(id, state)
                else -> PaperVisualPackets.retry(channel) { send(id, state, flags) }
            }
        } catch (failure: Exception) {
            finish(id, state)
            warn("ORIGIN_SCENE phase=ACTOR_VISIBILITY_FAILED entity={}", entityId, failure)
        }
    }

    fun forget(viewer: Player) { states.remove(viewer.uniqueId) }

    private fun finish(id: UUID, state: State) {
        if (states.remove(id, state)) retireIfDrained()
    }

    private fun retireIfDrained() {
        if (closed && states.isEmpty() && retired.compareAndSet(false, true)) api.eventManager.unregisterListener(this)
    }

    override fun onPacketSend(event: PacketSendEvent) {
        val type = event.packetType
        if (event.isCancelled || type != PacketType.Play.Server.ENTITY_METADATA &&
            type != PacketType.Play.Server.ENTITY_EQUIPMENT && type != PacketType.Play.Server.DESTROY_ENTITIES) return
        val id = event.user.uuid ?: return
        val state = states[id] ?: return
        if (state.user !== event.user) return
        if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
            if (!state.hidden && entityId in WrapperPlayServerDestroyEntities(event).entityIds) finish(id, state)
            return
        }
        if (!addressesActor(event)) return
        if (type == PacketType.Play.Server.ENTITY_METADATA) {
            val packet = WrapperPlayServerEntityMetadata(event)
            val fields = packet.entityMetadata
            val index = fields.indexOfFirst { it.index == 0 && it.type == EntityDataTypes.BYTE }
            // A newer authoritative flag update supersedes a restoration waiting for network capacity.
            if (!state.hidden) {
                if (index >= 0) event.tasksAfterSend += Runnable { if (!event.isCancelled) finish(id, state) }
                return
            }
            val pairing = state.pairing
            state.pairing = false
            if (index < 0 && !pairing) return
            val original = if (index < 0) state.native else fields[index].value as? Byte ?: return
            val adjusted = concealedFlags(original)
            if (index >= 0 && original == adjusted) return
            val flag = EntityData(0, EntityDataTypes.BYTE, adjusted)
            packet.entityMetadata = fields.toMutableList().also { if (index < 0) it.add(flag) else it[index] = flag }
        } else {
            if (!state.hidden) return
            val packet = WrapperPlayServerEntityEquipment(event)
            packet.equipment = packet.equipment.map { Equipment(it.slot, PacketItem.EMPTY) }
        }
        event.markForReEncode(true)
    }

    // Only the two native ids matter. Do not decode every display transformation or item in the scene.
    private fun addressesActor(event: PacketSendEvent): Boolean = when (val wrapper = event.lastUsedWrapper) {
        is WrapperPlayServerEntityMetadata -> wrapper.entityId == entityId
        is WrapperPlayServerEntityEquipment -> wrapper.entityId == entityId
        else -> {
            val buf = event.byteBuf
            val index = ByteBufHelper.readerIndex(buf)
            try { ByteBufHelper.readVarInt(buf) == entityId } finally { ByteBufHelper.readerIndex(buf, index) }
        }
    }

    override fun close() {
        closed = true
        states.entries.removeIf { it.value.hidden }
        retireIfDrained()
    }

    companion object {
        private val slots = listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
            EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}

internal fun concealedFlags(native: Byte) = (native.toInt() or 0x20).toByte()
