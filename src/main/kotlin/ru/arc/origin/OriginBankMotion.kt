package ru.arc.origin

import org.bukkit.Material
import ru.arc.origin.scene.OriginSceneDefinition
import ru.arc.origin.scene.OriginScenePoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

private fun OriginScenePoint.point() = JobPoint(x, y, z)

/** Navigation stops at cell centres. The counter, cashier and the document on the counter use exact positions. */
internal class BankStage(
    val counter: JobPoint, window: JobPoint, aside: JobPoint, queue: JobPoint, val teller: JobPoint,
) {
    constructor(scene: OriginSceneDefinition) : this(
        scene.anchors.getValue("counter").point(), scene.anchors.getValue("window").point(),
        scene.anchors.getValue("aside").point(), scene.anchors.getValue("queue").point(),
        scene.actors.getValue(Artisan.NINA.id).home.point(),
    ) {
        seats = OriginBankSeats.from(scene)
        minerInQueue = scene.cycles.any { it.id == BankVisitor.MINER.cycle }
    }

    var seats: OriginBankSeats? = null
        private set

    // The old two-play hall still has Zina behind Taya during a rolling update.
    var minerInQueue = true
        private set

    private fun JobPoint.stop() = JobPoint(floor(x) + .5, y, floor(z) + .5)
    val window = window.stop()
    val aside = aside.stop()
    val queue = queue.stop()
    val bearing = atan2(this.queue.x - this.aside.x, this.queue.z - this.aside.z)
    val exchange = (this.aside - (this.aside - this.queue) * .5)
        .offset(-.253 * cos(bearing), 1.168, .253 * sin(bearing))
}

/** The running WAIT, MOVE or SWING owns the clock. Instant dialogue and equipment steps share its first frame. */
internal data class BankCue(val cycle: String, val step: String, val tick: Int, val stage: BankStage)

internal fun bankFrame(id: Int, walking: ScribePose, cue: BankCue?, main: Material?): ArtisanFrame {
    val actor = requireNotNull(Artisan.byId(id))
    require(actor.bankActor)
    if (cue != null) {
        val lead = BankVisitor.byCycle(cue.cycle)
        if (lead != null && lead != BankVisitor.PASSBOOK && lead != BankVisitor.TICKET) {
            return BankDispute(lead, actor, walking, cue).frame()
        }
    }
    return BankBeat(actor, walking, cue, main).frame()
}

private class BankBeat(val actor: Artisan, val walking: ScribePose, val cue: BankCue?, val main: Material?) {
    private val t = cue?.tick ?: 0
    private val step = cue?.step
    private val g = ScribeGesture(walking, t)
    private val parts = ArrayList<JobPart>(5)
    private var right = g.rightRest
    private var left = g.leftRest
    private var look = walking.look
    private var yaw = walking.yaw
    private var lean = walking.lean
    private var crouch = walking.crouch
    private var tilt = .72
    private var bookYaw = -Math.toRadians(yaw)
    private var bookAt: JobPoint? = null

    fun frame(): ArtisanFrame {
        val still = 1.0 - (walking.strideWeight ?: .0)
        when (actor) {
            Artisan.NINA -> {
                right = g.mix(right, g.point(.269, 1.105, .351), still)
                left = g.mix(left, g.point(-.255, 1.126, .362), still)
                lean += .038 * still
            }
            Artisan.ZINAIDA -> {
                left = g.mix(left, g.point(-.295, .951, .183), still)
                lean += .082 * still
                crouch += .042 * still
            }
            Artisan.TAISIYA -> {
                right = g.mix(right, g.point(.172, 1.019, .262), still)
                left = g.mix(left, g.point(-.093, .940, .265), still)
                lean += .055 * still
                crouch += .020 * still
            }
            else -> Unit
        }
        if (main == Material.BOOK || main == Material.PAPER) {
            val hand = g.point(if (actor == Artisan.TAISIYA && main == Material.BOOK) -.265 else .265,
                1.062 + .035 * walking.step, .331)
            if (actor == Artisan.TAISIYA && main == Material.BOOK) left = hand else right = hand
        }
        when (cue?.cycle) {
            "passbook" -> passbook(cue.stage)
            "ticket" -> ticket(cue.stage)
        }
        if (main == Material.BOOK) {
            val grip = if (actor == Artisan.TAISIYA) left else right
            val center = bookAt ?: grip.offset(.139 * sin(bookYaw) * cos(tilt), -.060 + .139 * sin(tilt),
                .139 * cos(bookYaw) * cos(tilt))
            bankPassbook(parts, center, bookYaw, tilt)
        }
        return ArtisanFrame(walking.copy(yaw = yaw, right = right, left = left, look = look,
            lean = lean, crouch = crouch), parts)
    }

    private fun passbook(stage: BankStage): Unit = with(g) {
        if (actor == Artisan.NINA && main == Material.WRITABLE_BOOK) return@with ledger(stage)
        when (step) {
            "think", "heard" -> {
                val asking = step == "think"
                if (actor == Artisan.ZINAIDA) {
                    val palm = if (asking) hold(0, 10, 29, 47) else .0
                    right = mix(right, point(.329, 1.262, .492), palm)
                    lean += .122 * palm
                    if (!asking) {
                        val gasp = hold(7, 12, 21, 33)
                        left = mix(left, point(-.115, 1.321, .307), gasp)
                        right = mix(right, point(.265, 1.062, .331), ease(31, 41))
                        lean -= .158 * gasp
                    }
                } else if (actor == Artisan.TAISIYA) {
                    if (asking) {
                        val nod = hold(22, 30, 34, 45)
                        look = look.offset(dy = -.437 * nod)
                    } else {
                        val boast = hold(0, 9, 25, 41)
                        right = mix(right, point(.511, 1.463, .262), boast)
                        left = mix(left, point(-.390, .968, .110), boast)
                        lean -= .114 * boast
                    }
                }
            }
            "wait-turn", "bang", "protest" -> knock(stage)
            "taya-bend", "turn-page", "read", "silence" -> if (actor == Artisan.ZINAIDA) {
                val wait = when (step) {
                    "taya-bend" -> ease(0, 10)
                    "silence" -> 1 - ease(27, 49)
                    else -> 1.0
                }
                left = mix(left, point(-.405, .937, .031), wait)
                val doubt = if (step == "silence") hold(24, 35, 44, 65) else .0
                right = mix(right, point(.228, 1.244, .479), doubt)
                look = mix(look, right, doubt)
                lean += .079 * wait - .147 * doubt
            }
            "notice" -> if (actor == Artisan.ZINAIDA) {
                val me = hold(0, 8, 17, 26)
                val protest = hold(13, 23, 38, 55)
                left = mix(mix(left, point(-.073, 1.264, .286), me), point(-.573, 1.39, .361), protest)
                right = mix(right, point(.429, 1.228, .422), protest)
                lean += .156 * protest - .129 * me
                yaw -= 10 * protest
            } else if (actor == Artisan.TAISIYA) {
                val notice = hold(22, 33, 48, 56)
                lean += .223 * notice
                right = mix(right, point(.192, 1.393, .369), notice)
            }
            "realise" -> if (actor == Artisan.TAISIYA) {
                val reach = hold(0, 8, 22, 35)
                val mine = hold(27, 38, 48, 59)
                right = mix(mix(right, point(.233, 1.391, .674), reach), point(.085, 1.24, .26), mine)
                lean += .18 * reach - .078 * mine
            } else if (actor == Artisan.ZINAIDA) {
                val inspect = hold(6, 20, 42, 59)
                right = mix(right, point(.106, 1.168, .479), inspect)
                left = mix(left, point(-.163, 1.167, .487), inspect)
                tilt += .31 * inspect
                look = mix(look, right.offset(dy = .123), inspect)
                lean += .121 * inspect
            }
            "offer", "wave", "lower" -> exchange(stage)
        }
    }

    private fun ledger(stage: BankStage) = with(g) {
        val desk = stage.counter.offset(.483, .0, .404)
        val page = when (step) {
            "turn-page" -> .0
            "read" -> ease(0, 14)
            "receipt" -> 1.0
            "goodbye" -> 1 - ease(0, 12)
            "taya-out" -> .0
            else -> 1.0
        }
        val trace = bankLedger(parts, desk, page)
        val checking = when (step) {
            "turn-page", "receipt" -> ease(0, 3)
            "read" -> 1.0
            "silence", "goodbye" -> 1 - ease(0, 9)
            else -> .0
        }
        val traceLine = if (step == "read") hold(14, 23, 25, 31) else .0
        val call = if (step == "goodbye") hold(11, 19, 34, 49) else .0
        val explain = if (step == "silence") hold(11, 22, 45, 61) else .0
        val swing = sin(t * PI / 7) * call
        right = mix(right, trace.offset(dx = .182 * traceLine), checking)
        left = mix(left, desk.offset(-.337, .123, .174), checking)
        right = mix(right, point(.443 + .151 * swing, 1.683, .254), call)
        left = mix(left, point(-.248, 1.283, .565), explain)
        look = mix(stage.window.offset(dy = 1.617), trace, checking)
        look = mix(look, stage.aside.offset(dy = 1.624), call)
        lean += .219 * checking + .094 * call
        yaw += Math.IEEEremainder(177.0 - yaw, 360.0) * checking
    }

    private fun exchange(stage: BankStage) = with(g) {
        if (actor == Artisan.NINA) return@with
        val giving = actor == Artisan.ZINAIDA
        val reach = when (step) {
            "offer" -> ease(if (giving) 0 else 3, 11)
            "wave" -> 1.0
            else -> 1 - ease(2, if (giving) 14 else 19)
        }
        val turn = when (step) {
            "offer" -> ease(0, 8)
            "wave" -> 1.0
            else -> 1 - ease(29, 49)
        }
        val angle = stage.bearing + if (giving) .0 else PI
        val facing = Math.IEEEremainder(-Math.toDegrees(angle) - yaw, 360.0) * turn
        val turned = ScribeGesture(walking.turnedBy(facing), t)
        yaw += facing
        lean += .156 * reach
        val center = stage.exchange
        val grip = center.offset(-.139 * sin(angle), .060, -.139 * cos(angle))
        if (giving) {
            right = mix(right, grip, reach)
            left = mix(left, turned.point(-.526, 1.233, .266), if (step == "lower") hold(6, 15, 33, 50) else .0)
        } else {
            right = mix(right, turned.point(.350, 1.089, .210), turn)
            left = mix(mix(left, turned.point(-.265, 1.062, .331), turn), grip, reach)
        }
        look = mix(look, if (giving) stage.queue.offset(dy = 1.599) else stage.aside.offset(dy = 1.599), turn)
        look = mix(look, center, reach)
        if (main == Material.BOOK) {
            // The very last frame of Zina's grip and the first frame of Taya's share all four transforms.
            val carry = if (giving) right else left
            bookYaw = -Math.toRadians(yaw)
            bookYaw = if (reach == 1.0) stage.bearing
                else bookYaw + Math.IEEEremainder(stage.bearing - bookYaw, PI * 2) * reach
            tilt *= 1 - reach
            bookAt = mix(carry.offset(.139 * sin(bookYaw) * cos(tilt), -.060 + .139 * sin(tilt),
                .139 * cos(bookYaw) * cos(tilt)), center, reach)
        }
    }

    private fun knock(stage: BankStage) = with(g) {
        // Lift before the first sound. Both contacts span two adjacent samples so either tick parity lands.
        val up = when (step) {
            "wait-turn" -> ease(0, 8)
            "bang" -> 1.0
            else -> 1 - ease(1, 15)
        }
        val down = when (step) {
            "bang" -> hold(0, 2, 4, 8) + ease(8, 10)
            "protest" -> 1 - ease(1, 9)
            else -> .0
        }
        if (actor == Artisan.ZINAIDA) {
            val thump = stage.counter.offset(-.280, .096, -.294)
            val raised = stage.counter.offset(-.348, .591, -.635)
            right = mix(mix(right, raised, up), thump, down)
            left = mix(left, point(-.403, 1.166, .302), up)
            lean += .063 * up + .223 * down
            crouch += .063 * down
            yaw += Math.IEEEremainder(-35.0 - yaw, 360.0) * up
            tilt = tilt * (1 - down)
            bookYaw += Math.IEEEremainder(.43 - bookYaw, PI * 2) * up
            look = mix(look, stage.teller.offset(dy = 1.665), up)
        } else if (actor == Artisan.NINA) {
            lean -= .118 * down
            left = mix(left, point(-.350, 1.316, .408), down)
            look = mix(look, stage.counter.offset(-.23, .10, -.20), up)
        }
    }

    private fun ticket(stage: BankStage): Unit = with(g) {
        val spectator = actor == Artisan.ZINAIDA
        val miner = spectator && stage.minerInQueue
        val visitor = actor == Artisan.TAISIYA
        if (miner) left = bankPickGrip(g)
        if (actor == Artisan.NINA) look = stage.window.offset(dy = 1.582)
        when (step) {
            "pause" -> {
                if (visitor) {
                    // Taya leans past the next customer, then promises to be very quick.
                    val please = hold(0, 9, 33, 51)
                    val one = hold(9, 17, 24, 34)
                    right = mix(right, point(.420, 1.323 + .198 * one, .452), please)
                    left = mix(left, point(-.104, 1.234, .318), please)
                    lean += .138 * please
                } else if (spectator) {
                    val pass = hold(18, 30, 42, 52)
                    if (miner) right = mix(right, point(.674, 1.182, .357), pass)
                    else left = mix(left, point(-.694, 1.182, .357), pass)
                    lean -= .113 * pass
                    yaw += 12 * pass
                }
            }
            "wait" -> if (visitor) {
                val demand = hold(0, 10, 26, 42)
                val again = hold(33, 43, 53, 67)
                left = mix(left, point(-.492, 1.37, .523), demand)
                right = mix(right, point(.304, 1.302 + .059 * sin(t * PI / 7), .437), again)
                lean += .172 * demand - .099 * again
                tilt += .649 * again
            } else if (spectator) {
                val disbelief = hold(12, 21, 33, 52)
                right = mix(right, point(.222, 1.394, .386), disbelief)
                look = look.offset(dy = .284 * disbelief)
                lean -= .145 * disbelief
            }
            "wait-slip" -> if (actor == Artisan.NINA) {
                val ask = hold(1, 13, 30, 48)
                left = mix(left, point(-.294, 1.256, .545), ask)
                right = mix(right, point(.523, 1.210, .323), ask)
                lean += .109 * ask
                look = look.offset(dy = -.473 * hold(16, 23, 24, 32))
            }
            "wait-answer" -> if (visitor) {
                val pat = hold(0, 8, 18, 29)
                val other = hold(11, 18, 27, 38)
                val shrug = hold(29, 37, 45, 53)
                right = mix(mix(right, point(.289, .823, .183), pat), point(.670, 1.277, .283), shrug)
                left = mix(mix(left, point(-.262, .822, .194), other), point(-.670, 1.277, .283), shrug)
                look = mix(mix(look, right, pat), left, other)
                lean += .153 * pat + .079 * other - .177 * shrug
                crouch += .054 * other
            }
            "wait-news" -> if (spectator) {
                val know = hold(0, 7, 18, 31)
                val store = hold(16, 24, 46, 61)
                right = mix(right, point(.264, 1.446, .286), know)
                if (miner) left = mix(left, point(-.578, 1.114, .212), store)
                else left = mix(left, point(-.753, 1.311, .276), store)
                yaw += 14 * store
                lean += .091 * know + .052 * sin(t * PI / 7) * hold(42, 52, 61, 71)
            } else if (visitor) {
                val shock = hold(9, 17, 31, 48)
                left = mix(left, point(-.159, 1.502, .341), shock)
                lean -= .184 * shock
                look = mix(look, stage.aside.offset(dy = 1.615), shock)
            }
            "wait-laugh" -> if (visitor) {
                val sigh = hold(0, 12, 26, 44)
                left = mix(left, point(-.552, 1.115, .259), sigh)
                lean += .201 * sigh
                crouch += .086 * sigh
                look = mix(look, right, sigh)
            } else if (actor == Artisan.NINA) {
                val laugh = hold(13, 21, 33, 49)
                right = mix(right, point(.094, 1.414, .290), laugh)
                lean += (.064 + .046 * sin(t * PI / 6)) * laugh
            }
        }
        if (miner) parts.add(bankHandProp(BankVisitor.MINER, left, yaw, BANK_PICK_CARRY))
        if ((visitor && main == Material.PAPER) || actor == Artisan.NINA) shoppingList(stage)
    }

    private fun shoppingList(stage: BankStage) = with(g) {
        // Let the sheet coast to Nina's side, then slide it back before Taya turns to leave.
        val push = when (step) {
            "read" -> ease(0, 12)
            "wait-list", "wait-answer" -> 1.0
            "wait-news" -> 1 - ease(36, 52)
            else -> .0
        }
        val drop = when (step) {
            "tap" -> ease(0, 2)
            "read", "wait-list", "wait-answer" -> 1.0
            "wait-news" -> 1 - ease(56, 70)
            else -> .0
        }
        val paper = stage.counter.offset(-.141 + .177 * push, .010, -.149 + .343 * push)
        if (actor == Artisan.NINA) {
            val check = when (step) {
                "read" -> ease(0, 13)
                "wait-list" -> 1 - ease(39, 57)
                // Release at the near edge. The paper keeps sliding after the hand pulls back.
                "wait-news" -> hold(24, 34, 36, 46)
                else -> .0
            }
            val row = if (step == "wait-list") ease(0, 14) + ease(19, 34) else .0
            val guide = paper.offset(-.04 + .058 * sin(PI * row), .112, .142 + .047 * row)
            left = mix(left, guide, check)
            look = mix(look, paper, check)
            lean += .243 * check
            crouch += .043 * check
            return@with
        }
        val raise = when (step) {
            "wait-slip" -> ease(37, 48)
            "tap" -> 1.0
            else -> .0
        }
        val reach = when (step) {
            "tap" -> drop
            "read" -> 1 - ease(1, 15)
            "wait-news" -> hold(39, 53, 56, 70)
            else -> .0
        }
        right = mix(mix(right, point(.314, 1.328, .398), raise),
            stage.counter.offset(-.187, .109, -.288), reach)
        lean += .206 * reach
        tilt = (tilt + .531 * raise) * (1 - drop)
        val heading = bookYaw + Math.IEEEremainder(.239 - bookYaw, PI * 2) * drop
        val held = right.offset(.139 * sin(heading) * cos(tilt), -.062 + .139 * sin(tilt),
            .139 * cos(heading) * cos(tilt))
        bankList(parts, mix(held, paper, drop), heading, tilt)
    }
}
