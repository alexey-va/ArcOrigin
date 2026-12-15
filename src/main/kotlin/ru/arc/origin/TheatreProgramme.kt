package ru.arc.origin

import java.util.UUID

internal enum class TheatreCraft { MEAL, HINGE, HORSE, CURTAIN }

/** A performance has no inventory or currency. One ballot per visitor, changed in place. */
internal class TheatreRound(val startsAt: Long) {
    private val ballots = mutableMapOf<UUID, Boolean>()
    private val makers = mutableMapOf<TheatreCraft, MutableSet<UUID>>()
    private var waveCurtain = false
    val wave get() = waveCurtain
    val gardenVotes get() = ballots.values.count { it }
    val lanternVotes get() = ballots.size - gardenVotes
    fun voteOf(player: UUID): Boolean? = ballots[player]
    fun has(craft: TheatreCraft) = craft in makers
    fun by(craft: TheatreCraft, player: UUID) = makers[craft]?.contains(player) == true

    fun deliver(player: UUID, craft: TheatreCraft, variant: Int): Boolean {
        val first = makers.getOrPut(craft) { mutableSetOf() }.add(player)
        if (craft == TheatreCraft.CURTAIN) waveCurtain = variant == 1
        return first
    }

    fun vote(player: UUID, garden: Boolean) = ballots.put(player, garden) != garden
}

internal data class TheatreAct(val round: TheatreRound, val garden: Boolean, val wave: Boolean)

/** Absolute time avoids drifting relative to the advertised show time when ticks are slow.
 * During a show, all new jobs and votes go to the following performance. */
internal class TheatreProgramme(intervalMinutes: Int, showSeconds: Int) {
    init {
        require(intervalMinutes in 1..60 && 60 % intervalMinutes == 0)
        require(showSeconds in 12..45)
    }

    private val period = intervalMinutes * 60_000L
    val duration = showSeconds * 1_000L
    private var preparing = TheatreRound(Long.MIN_VALUE)
    private var playing: TheatreAct? = null

    fun curtain(round: TheatreRound): Boolean = if (round.has(TheatreCraft.CURTAIN)) round.wave
        else round.startsAt / period % 2L == 0L

    fun next(now: Long): TheatreRound {
        val start = now - Math.floorMod(now, period)
        if (preparing.startsAt != start + period) {
            val current = preparing.takeIf { it.startsAt == start } ?: TheatreRound(start)
            // Residents cover vacant roles. Alternate tied and unattended endings.
            val alt = start / period % 2L == 1L
            val garden = when {
                current.gardenVotes == current.lanternVotes -> alt
                else -> current.gardenVotes > current.lanternVotes
            }
            playing = if (now - start < duration) {
                TheatreAct(current, garden, curtain(current))
            } else null
            preparing = TheatreRound(start + period)
        }
        if (playing?.let { now - it.round.startsAt >= duration } == true) playing = null
        return preparing
    }

    fun show(now: Long): TheatreAct? {
        next(now)
        return playing
    }
}
