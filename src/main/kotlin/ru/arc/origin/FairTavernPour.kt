package ru.arc.origin

import org.bukkit.Location
import org.bukkit.Sound
import ru.arc.origin.FairTavernModel.REFILL

/** The same fair clock drives both reserves even when a throw or a chase owns the keeper. */
internal class FairTavernPour(
    private val at: Location,
    private val home: Location,
    private val feet: Location,
    private val tray: OriginJobScene,
    private val keeper: OriginJobScene,
) {
    private val readyAt = IntArray(2)
    private val rest = FairKeeperPour(at, 0)
    private var pose = rest
    private var start: Int? = null
    private var pause = 48

    init { showTray(0) }

    fun ready(index: Int) = readyAt[index] == 0

    fun take(index: Int, now: Int) {
        if (!ready(index)) return
        readyAt[index] = now + REFILL
        showTray(now)
    }

    private fun showTray(now: Int) {
        fun age(i: Int) = if (ready(i)) REFILL else (REFILL - (readyAt[i] - now)).coerceIn(0, REFILL)
        tray.show(pose.tray(age(0), age(1)))
    }

    /** True on interruption only. The existing actor then turns or walks back from these feet. */
    fun tick(now: Int, canStart: Boolean, interrupt: Boolean): Boolean {
        var changed = false
        for (i in readyAt.indices) {
            if (ready(i)) continue
            if (now >= readyAt[i]) readyAt[i] = 0
            if ((readyAt[i] - now) % 2 == 0 || ready(i)) changed = true
        }
        if (interrupt && start != null) {
            start = null
            pause = 96
            pose = rest
            showTray(now)
            return true
        }
        if (start == null && canStart && !interrupt && --pause <= 0) start = now
        val age = now - (start ?: now)
        if (start != null && age % 2 == 0) {
            val done = age >= FairKeeperPour.END
            pose = if (done) rest else FairKeeperPour(at, age)
            val position = if (done) home else pose.feet
            feet.set(position.x, position.y, position.z)
            feet.yaw = position.yaw
            keeper.show(if (done) FairTavernModel.keeper(feet) else pose.keeper())
            changed = true
            when (age) {
                50, 84 -> at.world?.playSound(at, Sound.BLOCK_LEVER_CLICK, .23f, if (age == 50) .92f else .71f)
                54 -> at.world?.playSound(at, Sound.ITEM_BOTTLE_FILL, .28f, .82f)
                106 -> at.world?.playSound(at, Sound.BLOCK_WOOD_PLACE, .23f, 1.33f)
            }
            if (done) {
                start = null
                pause = 144
            }
        }
        if (changed) showTray(now)
        return false
    }
}
