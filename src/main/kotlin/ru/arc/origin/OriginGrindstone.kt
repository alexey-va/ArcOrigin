package ru.arc.origin

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Window bay west of Iris. The gauge, wheel and cradle are actual display transforms. */
internal class OriginGrindstone(table: JobPoint) {
    companion object {
        const val CYCLE = 40
        const val TRAVEL = .770
        const val SWEET = .267
        private const val CX = -.342
        private const val CY = 1.590
        private const val PITCH = -.24
    }
    private val center = table.offset(dx = -4.78)
    private fun at(x: Double, y: Double, z: Double) = center.offset(x, y, z)
    val wheel = at(CX, CY, .326)
    val work = at(.560, 1.531, .067)

    // Fixed hit volumes cover the rotating stone and the whole strip, including its stationary inlay.
    val tapTargets = listOf(
        JobPart("gr-wheel", wheel.offset(dz = -.35), Material.ANDESITE, 1.03, 1.03, .47, target = CHARM_GRIND),
        JobPart("gr-scale", at(.0, .885, .741), Material.SPRUCE_PLANKS, 1.78, .208, .073, target = CHARM_GRIND),
    )

    fun facesReader(eye: JobPoint) =
        eye.z > center.z + .84 && eye.x in (center.x - 1.03)..(center.x + 2.26)

    private fun position(phase: Double) = TRAVEL * (1.0 - abs(phase - CYCLE / 2) / (CYCLE / 4))
    fun green(phase: Double) = abs(position(phase)) <= SWEET

    private val wood = Material.DARK_OAK_PLANKS
    private val brass = Material.GOLD_BLOCK
    private val teal = Material.DARK_PRISMARINE
    private val copper = Material.CUT_COPPER

    val furniture: List<JobPart> = buildList {
        fun box(key: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            add(JobPart("gr-$key", at(x,y,z),mat,w,h,d))
        }
        // The toe board, plank top and drawer match the other station. No floating panel.
        box("base",wood,.0,.074,-.005,1.825,.148,1.306)
        box("case",Material.SPRUCE_PLANKS,.0,.405,-.045,1.70,.57,1.142)
        for (i in listOf(-1,1)) {
            box("leg$i",wood,i*.817,.425,-.01,.147,.60,1.241)
            box("panel$i",teal,i*.364,.420,.55,.689,.45,.083)
            box("pull$i",brass,i*.364,.472,.614,.161,.059,.055)
        }
        box("cap",Material.SPRUCE_PLANKS,.0,.770,-.013,1.936,.174,1.416)
        box("rim",wood,.0,.856,.617,1.873,.292,.146)
        box("dial",Material.POLISHED_BLACKSTONE,.0,.883,.701,1.768,.166,.030)
        for (i in listOf(-1,1)) {
            box("inlay$i",copper,i*(.848+SWEET)/2,.883,.723,.848-SWEET,.092,.032)
            box("stop$i",brass,i*.882,.875,.713,.049,.169,.073)
        }
        box("sweet",Material.LIME_CONCRETE,.0,.883,.724,2*SWEET,.126,.038)
        box("sill",Material.SPRUCE_PLANKS,CX,.893,-.113,1.180,.072,.894)
        box("post",wood,CX,1.272,-.410,.32,.704,.188)
        box("support",teal,CX,1.240,.156,.198,.628,.146)
        box("bolt",copper,CX,CY,.174,.275,.276,.186)
        box("axle",brass,CX,CY,.283,.148,.148,.063)
        box("shoe-bed",wood,.549,.940,-.036,.689,.166,.811)
        box("shoe-foot",copper,.562,1.085,-.073,.448,.144,.358)
        box("rail",Material.POLISHED_DEEPSLATE,.521,1.183,-.052,.681,.094,.329)
    }

    // Five thick, stepped stone strips form a solid wheel. The local X axis is the axle.
    // The spindle and crank rotate about exactly the same world point, never the player's camera.
    fun parts(phase: Double, hits: Int, recoil: Int, order: CharmOrder?, canStrike: Boolean = false): List<JobPart> = buildList {
        val working = order != null
        val turning = working && hits != 2
        val target = CHARM_GRIND.takeIf { turning }
        val theta = phase * (2 * PI / CYCLE)
        val c = cos(theta)
        val s = sin(theta)
        fun rotor(key: String, material: Material, dx: Double, dy: Double, z: Double, w: Double, h: Double, d: Double) {
            val p = at(CX + dx*c + dy*s, CY - dx*s + dy*c, z)
            val outline = when {
                !turning || !key.startsWith("stone") -> null
                canStrike -> OriginJobFocus.NOW
                else -> OriginJobFocus.NEXT
            }
            add(JobPart("gr-$key", p, material, d, h, w, yaw = PI/2, pitch = theta, target = target, glow = outline))
        }
        for (i in -2..2) {
            val w = when(abs(i)) { 2 -> .602; 1 -> .840; else -> 1.080 }
            val h = if (i == 0) .600 else .120
            val offset = when(i) { -2 -> -.480; -1 -> -.360; 1 -> .360; 2 -> .480; else -> .0 }
            rotor("stone$i",Material.ANDESITE,.0,offset,-.111,w,h,.342)
        }
        rotor("cross",copper,.0,.0,.078,.583,.121,.043)
        rotor("crossbar",copper,.0,.0,.079,.119,.586,.043)
        for (i in listOf(-1,1)) rotor("pin$i",brass,.0,i*.298,.109,.114,.092,.043)
        val push = if (working) sin(recoil * PI / 10.0) else .0
        val x = .560 - push * .090
        fun part(key: String, mat: Material, px: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
                 angle: Double = .0, click: Int? = null) {
            add(JobPart("gr-$key", at(px,y,z),mat,w,h,d,pitch=angle,target=click))
        }
        part("plate",wood,x,1.506,-.044,.664,.637,.131,PITCH)
        part("mat",teal,x,1.506,.023,.596,.556,.022,PITCH)
        part("ledge",brass,x,1.227,.129,.655,.053,.166)
        part("clamp",if (push > .4) Material.SEA_LANTERN else copper,x-.347,1.525,-.096,.125,.090,.162)
        for(i in 0..1) {
            val inlay = when {
                !working -> copper
                hits > i -> Material.SEA_LANTERN
                else -> Material.AMETHYST_BLOCK
            }
            part("gem$i",inlay,.435+i*.238,1.075,.136,.152,.108,.068)
        }
        if (order == null) return@buildList
        val clean = hits == 2
        add(JobPart("gr-item", work.offset(dx = -push * .090), order.material, .565, fixed = true, pitch = PITCH,
            glow = OriginJobFocus.NEXT.takeIf { clean && recoil == 0 },
            target = CHARM_ITEM.takeIf { clean && recoil == 0 }, item = if (clean) null else order.finishedStack))
        // Only the working player sees a moving pointer and can trigger it.
        val mark = if (clean) .0 else position(phase)
        part("slider",wood,mark,.885,.756,.116,.246,.041,click=target)
        part("needle",if(clean) Material.SEA_LANTERN else Material.WHITE_CONCRETE,mark,.888,.781,.053,.208,.021,click=target)
        // Wider tab and a lit pointer make the timing window legible without distinguishing red and green.
        part("tab", if (canStrike) Material.SEA_LANTERN else brass, mark, 1.01, .755,
            if (canStrike) .222 else .123, .065, .076, click = target)
        if (turning) {
            // Foreground hub and strip are also valid, in addition to the exposed stone.
            part("hub",brass,CX,CY,.326,.136,.136,.033,click=target)
            part("guide",wood,.0,.779,.739,1.797,.046,.048,click=target)
        }
    }

    val idle = parts(.0, 0, 0, null)
}
