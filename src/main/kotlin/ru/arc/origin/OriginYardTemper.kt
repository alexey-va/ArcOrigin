package ru.arc.origin

import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import ru.arc.origin.mountyard.OriginMountYardAnimal
import ru.arc.util.TextUtils

/** Each accepted, quiet encounter leaves one bit in the player's native save, scoped to the Citizens UUID. */
private fun OriginMountYardAnimal.friendKey() = NamespacedKey("arcorigin", "yard_friend/$npcUuid")

internal fun OriginMountYardAnimal.recognizes(player: Player): Boolean =
    player.persistentDataContainer.has(friendKey(), PersistentDataType.BYTE)

internal fun OriginMountYardAnimal.remember(player: Player) {
    if (!recognizes(player)) player.persistentDataContainer.set(friendKey(), PersistentDataType.BYTE, 1.toByte())
}

/** Optional per-animal reactions in origin-mount-yard.yml. Existing lines still own ordinary first contact. */
internal fun originYardReactions(id: Int): Map<String, String> {
    val greeting = when (id) {
        422 -> "Буран узнал тебя и фыркает в ладонь."
        423 -> "Рыжик узнал твой шаг и бьёт копытом."
        442 -> "Репей узнал тебя и подставляет ухо."
        445 -> "Кнопка узнала тебя и тихонько блеет."
        446 -> "Плюша узнала тебя и тянется носом."
        else -> return emptyMap()
    }
    return mapOf(
        "greeting" to greeting,
        "startled" to "{animal} вздрагивает · подойди шагом",
        "listen" to "{animal} · дай обнюхать бубенцы",
        "fasten" to "Пристегни бубенцы · ЛКМ/ПКМ",
        "retry" to "Тише · дай опустить морду",
        "ready" to "Бубенцы на месте!",
    )
}

internal fun OriginMountYardAnimal.reaction(key: String) = reactions.getValue(key).replace("{animal}", name)

internal fun OriginMountYardAnimal.greetingSound() = when (entityType) {
    "DONKEY" -> Sound.ENTITY_DONKEY_AMBIENT
    "LLAMA" -> Sound.ENTITY_LLAMA_AMBIENT
    "GOAT" -> Sound.ENTITY_GOAT_AMBIENT
    else -> if (npcId == 423) Sound.ENTITY_HORSE_STEP else Sound.ENTITY_HORSE_BREATHE
}

internal fun Player.rushingInYard(): Boolean = !isSneaking && (isSprinting || velocity.let {
    it.x * it.x + it.z * it.z > .25 * .25
})

internal enum class OriginYardMood { DISTANT, STARTLED, LISTENING, TRUSTING }

/** The yard already samples the worker every four ticks. Rushing breaks the approach, never the order. */
internal class OriginYardApproach(private val animal: OriginMountYardAnimal, private val familiar: Boolean) {
    private val patience = when (animal.npcId) {
        422 -> 6 // Buran needs a moment to inspect the bells.
        423, 445 -> 3
        442 -> 5
        else -> 4
    } - if (familiar) 1 else 0
    private var calm = 0
    private var lastPosition: Location? = null
    var mood = OriginYardMood.DISTANT
        private set
    val pitch: Float get() = when (mood) {
        OriginYardMood.DISTANT -> 0f
        OriginYardMood.STARTLED -> -12f
        else -> 34f * (calm.toFloat() / (patience - 1)).coerceAtMost(1f)
    }

    fun observe(near: Boolean, rushed: Boolean, gentle: Boolean): OriginYardMood {
        calm = when {
            !near || rushed -> 0
            // Leave a complete sample for the native head to settle before the click is accepted.
            calm >= patience - 1 -> patience
            else -> (calm + if (gentle) 2 else 1).coerceAtMost(patience - 1)
        }
        mood = when {
            !near -> OriginYardMood.DISTANT
            rushed -> OriginYardMood.STARTLED
            calm == patience -> OriginYardMood.TRUSTING
            else -> OriginYardMood.LISTENING
        }
        return mood
    }

    fun readyToFasten(rushed: Boolean): Boolean = mood == OriginYardMood.TRUSTING && !rushed

    fun fasten(rushed: Boolean): Boolean {
        if (readyToFasten(rushed)) return true
        observe(near = true, rushed = true, gentle = false)
        return false
    }

    fun hint() = animal.reaction(when (mood) {
        OriginYardMood.TRUSTING -> "fasten"
        OriginYardMood.STARTLED -> "retry"
        else -> "listen"
    })

    fun tick(player: Player, entity: LivingEntity, bells: Boolean) {
        val at = player.location
        val before = lastPosition
        lastPosition = at
        val nearby = entity.world == at.world && entity.location.distanceSquared(at) <= 30.25 && player.hasLineOfSight(entity)
        val movedFast = before != null && before.world == at.world && before.distanceSquared(at) > 1.0
        val previous = mood
        observe(nearby, player.rushingInYard() || (!player.isSneaking && movedFast), player.isSneaking)
        if (previous == mood || mood == OriginYardMood.DISTANT) return
        val source = entity.location
        when (mood) {
            OriginYardMood.STARTLED -> {
                player.playSound(source, animal.greetingSound(), .42f, .72f)
                player.sendActionBar(TextUtils.mm(animal.reaction("startled")))
            }
            OriginYardMood.LISTENING -> if (previous == OriginYardMood.DISTANT) {
                if (familiar) player.sendActionBar(TextUtils.mm(animal.reaction("greeting")))
                player.playSound(source, if (bells) Sound.BLOCK_NOTE_BLOCK_BELL else animal.greetingSound(), .36f, 1.24f)
            }
            OriginYardMood.TRUSTING -> {
                val muzzle = if (bells) originYardTieCheek(source, entity.height, 0) else entity.eyeLocation
                player.spawnParticle(Particle.HEART, muzzle, 1, .05, .06, .05, 0.0)
                player.playSound(source, animal.greetingSound(), .34f, 1.08f)
            }
            OriginYardMood.DISTANT -> Unit
        }
    }
}
