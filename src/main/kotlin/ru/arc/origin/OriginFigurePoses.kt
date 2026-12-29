package ru.arc.origin

import ru.arc.paper.display.PaperPacketDisplays

/** Per actor, shared by its persistent body and temporary props. Resolve only on mount.
 * The right hand has four links and at most two props (fork + bite or napkin + trim). */
internal class OriginFigurePoses(displays: PaperPacketDisplays) {
    private val right = displays.createPoseGroup()
    private val left = displays.createPoseGroup()
    private val head = displays.createPoseGroup()

    fun part(key: String) = when (key) {
        "right-sleeve", "right-cuff", "right-forearm", "right-hand",
        "fork", "bite", "napkin", "hem", "held-right", "hammer" -> right
        "left-sleeve", "left-cuff", "left-forearm", "left-hand", "held-left", "mug" -> left
        "head", "hat" -> head
        else -> null
    }
}
