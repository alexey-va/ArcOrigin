package ru.arc.origin

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Two visitor slots take turns at the window. All three performers sample the same line clock. */
internal class BankDispute(
    private val lead: BankVisitor,
    actor: Artisan,
    private val walking: ScribePose,
    cue: BankCue,
) {
    private val guest = when (actor.id) {
        lead.actorId -> lead
        lead.next.actorId -> lead.next
        else -> null
    }
    private val g = ScribeGesture(walking, cue.tick)
    private val stage = cue.stage
    private val line = if (cue.step.startsWith("beat-")) cue.step.substring(5).toIntOrNull() else null
    private var left = g.leftRest
    private var right = g.rightRest
    private var lean = walking.lean
    private var crouch = walking.crouch
    private var look = walking.look
    private var turn = .0
    private var elevation = .0
    private var swivel = .0
    private var spread = .0

    fun frame(): ArtisanFrame {
        carry()
        if (line != null) {
            look = (if (guest == lead) stage.teller else stage.window).offset(dy = 1.624)
            when (lead) {
                BankVisitor.MINER -> miner()
                BankVisitor.FISH -> fish()
                BankVisitor.BRIDE -> bride()
                BankVisitor.COURIER -> courier()
                BankVisitor.FARMER -> farmer()
                BankVisitor.GUARD -> guard()
                BankVisitor.PIRATE -> pirate()
                BankVisitor.BAKER -> baker()
                else -> Unit
            }
        }
        // Pivot the grip and the coat together. The eyes can lead the turn or stay on the counter.
        val pose = walking.copy(left = left, right = right, lean = lean, crouch = crouch).turnedBy(turn).copy(look = look)
        val parts = when (guest) {
            null, BankVisitor.PASSBOOK, BankVisitor.TICKET -> emptyList()
            BankVisitor.COURIER -> bankParcel(requireNotNull(pose.left), pose.yaw)
            else -> listOf(bankHandProp(guest, requireNotNull(pose.left), pose.yaw, elevation, swivel, spread))
        }
        return ArtisanFrame(pose, parts)
    }

    private fun carry() = with(g) {
        val still = 1 - (walking.strideWeight ?: .0)
        val bob = .033 * walking.step
        when (guest) {
            null -> {
                right = point(.269, 1.126, .330)
                left = point(-.255, 1.126, .362)
                lean += .038
            }
            BankVisitor.MINER -> {
                left = bankPickGrip(g)
                elevation = BANK_PICK_CARRY
                lean += .055 * still
            }
            BankVisitor.FISH -> {
                left = point(-.236, 1.139 + bob, .411)
                elevation = -.097
                lean += .074 * still
            }
            BankVisitor.BRIDE -> {
                left = point(-.287, 1.046 + bob, .313)
                elevation = 1.055
                swivel = .24
            }
            BankVisitor.COURIER -> {
                left = point(-.256, 1.107 + bob, .448)
                right = point(.256, 1.107 + bob, .448)
                lean -= .062 * still
            }
            BankVisitor.FARMER -> {
                left = point(-.222, 1.031 + bob, .273)
                elevation = .92
                lean += .114 * still
                crouch += .054 * still
            }
            BankVisitor.GUARD -> {
                left = point(-.492, .967 + bob, .174)
                elevation = -1.244
                swivel = .21
                lean -= .039 * still
            }
            BankVisitor.PIRATE -> {
                left = point(-.347, 1.084 + bob, .351)
                elevation = .36
            }
            BankVisitor.BAKER -> {
                left = point(-.336, 1.066 + bob, .249)
                elevation = .948
            }
            else -> {
                left = mix(left, point(-.295, .951, .183), still)
                lean += .082 * still
                crouch += .042 * still
            }
        }
    }

    private fun leftTo(side: Double, up: Double, front: Double, amount: Double) {
        left = g.mix(left, g.point(side, up, front), amount)
    }

    private fun rightTo(side: Double, up: Double, front: Double, amount: Double) {
        right = g.mix(right, g.point(side, up, front), amount)
    }

    private fun watch(target: JobPoint, amount: Double) {
        look = g.mix(look, target, amount)
    }

    private fun faceQueue(amount: Double, height: Double = 1.62) {
        val delta = stage.aside - walking.feet
        turn = Math.IEEEremainder(-Math.toDegrees(atan2(delta.x, delta.z)) - walking.yaw, 360.0) * amount
        watch(stage.aside.offset(dy = height), amount)
    }

    private fun miner() = with(g) {
        when (line) {
            1, 2 -> {
                val rest = if (line == 1) ease(1, 13) else 1 - ease(7, 23)
                if (guest == lead) {
                    left = mix(left, stage.counter.offset(.297, bankPickDepth, -.273), rest)
                    swivel -= 1.29 * rest
                    elevation *= 1 - rest
                    lean += .206 * rest
                    if (line == 1) rightTo(.293, 1.461, .519, hold(9, 15, 23, 35))
                } else if (guest == null) {
                    watch(stage.counter, if (line == 1) ease(6, 17) else 1 - ease(1, 8))
                    if (line == 2) {
                        val pull = hold(0, 5, 14, 28)
                        rightTo(.543, 1.315, .124, pull)
                        leftTo(-.476, 1.229, .083, pull)
                        lean -= .159 * pull
                    }
                }
            }
            3 -> pickStrike()
            4 -> if (guest == null) {
                val shout = hold(6, 11, 23, 34)
                leftTo(-.602, 1.341, .497, shout)
                rightTo(.519, 1.253, .520, shout)
                lean += .294 * shout - .149 * hold(0, 4, 5, 10)
            }
            5 -> if (guest == lead.next) {
                val point = hold(3, 10, 23, 34)
                rightTo(.273, .644, .472, point)
                leftTo(-.521, .993, .348, point)
                crouch += .163 * point
                lean += .285 * point
                watch(g.point(.147, .137, .204), hold(0, 6, 14, 22))
            }
            6 -> if (guest == lead) {
                val turn = hold(0, 12, 24, 38)
                faceQueue(turn, 1.112)
                lean += .201 * turn
                rightTo(.239, 1.182, .600, turn)
                leftTo(-.391, .911, .006, turn)
            }
        }
    }

    private fun pickStrike() = with(g) {
        val blow = hold(7, 12, 13, 31)
        val recoil = hold(13, 17, 18, 25)
        val grip = stage.counter.offset(.275, bankPickDepth, -.472)
        when (guest) {
            BankVisitor.MINER -> {
                val up = hold(0, 7, 7, 12)
                leftTo(-.517, 1.592, .370, up)
                left = mix(left, grip, blow).offset(dy = .075 * recoil)
                rightTo(.487, 1.206, .411, hold(0, 8, 14, 29))
                elevation = elevation * (1 - blow) + .625 * up + .246 * recoil
                lean += .226 * blow - .157 * up
                crouch += .069 * blow
                watch(stage.counter, hold(3, 10, 14, 25))
            }
            null -> {
                val flinch = hold(12, 16, 20, 33)
                rightTo(.508, 1.554, .239, flinch)
                leftTo(-.576, 1.437, .289, flinch)
                lean -= .252 * flinch
                watch(grip, hold(4, 10, 19, 30))
            }
            else -> {
                val jump = hold(13, 17, 18, 28)
                rightTo(.551, 1.388, .269, jump)
                lean -= .159 * jump
                crouch += .121 * jump
            }
        }
    }

    private fun fish() = with(g) {
        when (line) {
            1 -> if (guest == lead) {
                val offer = hold(0, 7, 21, 33)
                leftTo(-.125, 1.259, .733, offer)
                rightTo(.114, 1.173, .531, offer)
                lean += .244 * offer
                elevation -= .19 * offer
                swivel -= .34 * offer
            } else if (guest == null) {
                val sniff = hold(8, 15, 17, 26)
                watch(stage.counter.offset(dy = .284), sniff)
                lean += .158 * sniff
            }
            2 -> if (guest == null) {
                val recoil = hold(0, 5, 23, 36)
                val shoo = hold(5, 9, 11, 18)
                rightTo(.121, 1.445, .322, recoil)
                leftTo(-.551, 1.452, .327 + .189 * shoo, recoil)
                turn -= 27 * recoil
                watch(point(.943, 1.649, .253), recoil)
                lean -= .178 * recoil
            }
            3 -> if (guest == lead) {
                // Hold the belly still while the tail flips up, slaps the other palm, then rebounds.
                val lift = hold(2, 8, 8, 14)
                val catch = hold(0, 5, 18, 30)
                val flop = hold(15, 18, 18, 24)
                leftTo(-.123, 1.306, .609, catch)
                rightTo(.054, 1.130, .404, catch)
                elevation += 1.099 * lift + .231 * flop
                lean -= .044 * lift
                watch(left.offset(dy = .140), hold(2, 8, 17, 24))
            } else if (guest == null) {
                lean -= .143 * hold(14, 17, 18, 27)
            }
            4 -> if (guest == lead.next) {
                val flowers = hold(6, 15, 22, 36)
                lean += .179 * hold(0, 6, 13, 30)
                leftTo(-.576, 1.311, .401, flowers)
                turn += 52 * flowers
                swivel += 1.09 * flowers
                elevation -= .718 * flowers
                watch(stage.queue, flowers)
            }
            5 -> if (guest == lead) {
                val check = hold(10, 15, 22, 28)
                faceQueue(hold(0, 10, 25, 38))
                leftTo(-.116, 1.109, .453, check)
                rightTo(.016, 1.115, .392, hold(12, 16, 17, 23))
                lean += .168 * check
                watch(point(.166, 1.116, -.331), check)
            }
        }
    }

    private fun bride() = with(g) {
        if (guest == lead) {
            val cock = when (line) {
                3 -> ease(15, 22)
                4 -> 1 - ease(7, 32)
                7 -> hold(13, 21, 29, 38)
                else -> .0
            }
            leftTo(-.570, 1.719, .128, cock)
            rightTo(.511, 1.239, .528, cock)
            elevation += 1.021 * cock
            lean -= .149 * cock
            turn += 13 * cock
            when (line) {
                1 -> {
                    val accuse = hold(1, 8, 20, 32)
                    leftTo(-.138, 1.104, .435, accuse)
                    rightTo(.343, 1.394, .659, accuse)
                    lean += .247 * accuse
                }
                5 -> {
                    val hide = hold(8, 15, 27, 38)
                    leftTo(-.394, .778, -.093, hide)
                    lean += .172 * hide
                    crouch += .062 * hide
                    watch(left, hide)
                }
                6, 7 -> {
                    val glance = if (line == 6) ease(6, 20) else 1 - ease(1, 13)
                    leftTo(-.334, 1.184, .299, glance)
                    faceQueue(glance * .81, 1.628)
                }
            }
        } else if (guest == null) {
            when (line) {
                2 -> {
                    val who = hold(0, 7, 14, 25)
                    rightTo(.092, 1.305, .236, who)
                    lean -= .146 * who
                }
                4, 7 -> {
                    val stop = if (line == 4) hold(0, 4, 20, 34) else hold(18, 23, 30, 38)
                    leftTo(-.346, 1.520, .494, stop)
                    rightTo(.468, 1.274, .431, stop)
                    lean -= .161 * stop
                }
                6 -> faceQueue(hold(11, 17, 22, 34))
            }
        } else if (line == 6) {
            val deliver = hold(0, 11, 22, 35)
            leftTo(-.256, 1.627, .593, deliver)
            rightTo(.256, 1.627, .593, deliver)
            lean += .219 * deliver
            watch(stage.teller.offset(dy = 1.625), deliver)
        }
    }

    private fun courier() = with(g) {
        val push = when (line) {
            2 -> ease(7, 18)
            3 -> 1.0
            else -> .0
        }
        val box = stage.counter.offset(.016, BANK_BOX_HALF, -.046 - .186 * push)
        if (guest == lead) {
            val drop = when (line) {
                1 -> ease(5, 10)
                2 -> 1.0
                3 -> 1 - ease(0, 10)
                else -> .0
            }
            val lift = if (line == 1) hold(0, 5, 5, 10) else .0
            val angle = -Math.toRadians(walking.yaw)
            val x = .256 * cos(angle)
            val z = -.256 * sin(angle)
            left = mix(left.offset(dy = .311 * lift), box.offset(x, .0, z), drop)
            right = mix(right.offset(dy = .311 * lift), box.offset(-x, .0, -z), drop)
            lean += .419 * drop - .104 * lift - .124 * push * drop
            crouch += .054 * drop
            when (line) {
                1 -> watch(box, hold(1, 7, 14, 24))
                3 -> rightTo(.387, 1.499, .474, hold(8, 15, 26, 34))
                4 -> faceQueue(ease(10, 23))
                5 -> {
                    val recoil = hold(0, 6, 12, 26)
                    faceQueue(1 - ease(22, 38))
                    leftTo(-.256, 1.231, .346, recoil)
                    rightTo(.256, 1.231, .346, recoil)
                    lean -= .125 * recoil
                }
            }
        } else if (guest == null) {
            when (line) {
                1 -> {
                    val jump = hold(10, 14, 17, 27)
                    lean -= .161 * jump
                    rightTo(.423, 1.411, .302, jump)
                    watch(box, ease(4, 12))
                }
                2 -> {
                    val reach = hold(0, 6, 8, 14)
                    left = mix(left, box.offset(.062, .046, .263), reach)
                    rightTo(.593, 1.328, .215, reach)
                    lean += .337 * reach
                    watch(box, 1 - ease(10, 22))
                }
            }
        } else when (line) {
            4 -> {
                val grab = hold(2, 8, 19, 32)
                rightTo(.208, 1.307, .764, grab)
                lean += .303 * grab
            }
            6 -> {
                val back = hold(12, 19, 24, 37)
                rightTo(.239, 1.279, .680, hold(0, 6, 11, 19))
                rightTo(.570, 1.432, -.252, back)
                turn += 31 * back
            }
        }
    }

    private fun farmer() = with(g) {
        if (guest == lead) {
            when (line) {
                1, 2 -> {
                    val hide = if (line == 1) hold(0, 4, 5, 12) else .0
                    val offer = if (line == 1) ease(6, 14) else 1 - ease(12, 27)
                    turn += 31 * hide
                    watch(point(.926, 1.601, -.147), hide)
                    leftTo(-.082, 1.162, .666, offer)
                    rightTo(.121, 1.166, .652, offer)
                    right = right.offset(dy = .412 * offer * (1 - offer))
                    lean += .184 * offer
                }
                3 -> {
                    val size = hold(10, 16, 23, 36)
                    leftTo(-.366, 1.332, .398, hold(0, 6, 10, 16))
                    rightTo(.831, 1.302, .162, size)
                    leftTo(-.831, 1.306, .179, size)
                    lean -= .219 * size
                }
                4 -> faceQueue(ease(13, 30) * .445)
                5 -> {
                    val stop = hold(12, 17, 26, 36)
                    faceQueue(.445 + .555 * ease(0, 11) - ease(25, 38))
                    rightTo(.804, 1.231, .412, stop)
                    lean += .196 * stop
                    watch(stage.teller.offset(dy = 1.579), hold(21, 28, 29, 38))
                }
            }
        } else if (guest == null && line == 2) {
            val inspect = hold(0, 8, 15, 28)
            lean += .332 * inspect
            crouch += .148 * inspect
            watch(stage.counter.offset(dy = .237), inspect)
            leftTo(-.245, 1.151, .688, inspect)
        } else if (guest == lead.next && line == 4) {
            val wave = hold(0, 5, 8, 15)
            val caught = hold(10, 15, 26, 36)
            rightTo(.592, 1.432, .331, wave)
            rightTo(.365, .976, -.324, caught)
            lean += .091 * wave - .179 * caught
            watch(point(-.982, 1.833, .165), caught)
        }
    }

    private fun guard() = with(g) {
        val vote = when (line) {
            5 -> ease(2, 11)
            6 -> 1.0
            7 -> 1 - ease(0, 9)
            else -> .0
        }
        if (guest == lead) {
            val turn = when (line) {
                3 -> ease(6, 20)
                4, 5, 6 -> 1.0
                7 -> 1 - ease(21, 34)
                else -> .0
            }
            faceQueue(turn)
            val hip = if (line == 1) hold(0, 6, 22, 36) else turn
            rightTo(.388, .986, -.036, hip)
            // Tuck the point against the boot before turning past the counter.
            val tuck = when (line) {
                3 -> ease(0, 6)
                7 -> 1 - ease(34, 38)
                else -> turn
            }
            leftTo(-.316, .982, -.097, tuck)
            elevation -= .327 * tuck
            leftTo(-.486, 1.781, .188, vote)
            elevation += 3.096 * vote
            lean -= .082 * vote
            if (line == 7) {
                val offended = hold(8, 14, 17, 23)
                leftTo(-.563, 1.226, .403, offended)
                rightTo(.679, 1.326, .246, offended)
                lean -= .102 * offended
            }
        } else if (guest == null && line == 2) {
            val inspect = hold(0, 9, 23, 34)
            faceQueue(inspect)
            lean += .191 * inspect
            watch(stage.aside.offset(dy = .783), hold(9, 13, 14, 19))
        } else if (guest == null && line == 4) {
            val reach = hold(0, 10, 11, 16)
            leftTo(-.326, 1.344, .768, reach)
            lean += .284 * reach - .186 * hold(12, 17, 19, 30)
        } else {
            val surrender = when (line) {
                5 -> ease(if (guest == null) 8 else 12, 17)
                6 -> 1.0
                7 -> 1 - ease(4, 19)
                else -> .0
            }
            val peek = if (line == 6 && guest != null) hold(0, 7, 18, 30) else .0
            leftTo(-.557 - .198 * peek, 1.735 - .272 * peek, .233, surrender)
            rightTo(.582, 1.758, .265, surrender)
            lean -= .167 * surrender - .229 * peek
            spread = .279 * surrender
        }
    }

    private fun pirate() = with(g) {
        if (guest == lead) {
            val open = when (line) {
                3 -> ease(3, 10)
                4 -> 1 - ease(9, 24)
                else -> .0
            }
            spread = open
            leftTo(-.238, 1.204, .606, open)
            rightTo(.236, 1.201, .611, open)
            right = right.offset(dy = .312 * open * (1 - open))
            swivel += .51 * open
            elevation -= .836 * open
            lean += .225 * open
            when (line) {
                1 -> {
                    val jab = hold(3, 7, 11, 25)
                    leftTo(-.283, 1.082, .680, jab)
                    elevation += .897 * jab
                    lean += .214 * jab
                    watch(left, hold(0, 6, 12, 24))
                }
                5 -> {
                    val fan = hold(1, 7, 25, 36)
                    val flick = hold(6, 10, 11, 15) + hold(16, 20, 21, 26)
                    leftTo(-.565 - .105 * flick, 1.385, .309, fan)
                    elevation -= .947 * flick
                    swivel += 1.239 * fan + .623 * flick
                    spread = .496 * fan
                    lean -= .116 * fan
                    watch(point(.421, 1.812, .540), fan)
                }
                7 -> {
                    val blame = hold(9, 14, 21, 30)
                    faceQueue(hold(0, 10, 24, 38))
                    leftTo(-.359, 1.281, .726, blame)
                    elevation += .978 * blame
                    lean += .201 * blame
                }
            }
        } else if (guest == null) {
            when (line) {
                2 -> {
                    val explain = hold(2, 11, 21, 34)
                    turn -= 64 * explain
                    leftTo(-.640, 1.419, .212, explain)
                    watch(point(-.938, 1.605, -.489), explain)
                }
                4 -> {
                    val study = hold(0, 6, 11, 19)
                    watch(stage.counter.offset(dy = .330), study)
                    lean += .277 * study - .119 * hold(13, 19, 22, 34)
                }
            }
        } else if (line == 6) {
            val recognise = hold(1, 7, 18, 30)
            leftTo(-.501, 1.390, .381, recognise)
            rightTo(.244, 1.549, .563, recognise)
            lean += .259 * recognise
            elevation += .498 * recognise
        }
    }

    private fun baker() = with(g) {
        val knock = stage.counter.offset(.128, .0, .020)
        if (guest == lead) {
            when (line) {
                1 -> {
                    val present = hold(0, 8, 24, 37)
                    leftTo(-.239, 1.211, .545, present)
                    swivel += .661 * present - 1.37 * hold(10, 20, 24, 35)
                    elevation -= .596 * present
                    lean += .156 * present
                }
                3 -> {
                    val lift = hold(0, 8, 8, 12)
                    val tap = hold(8, 12, 13, 19)
                    val shock = hold(13, 19, 21, 36)
                    val raised = point(-.451, 1.418, .410)
                    val grip = knock.offset(-.071, bankCrustDepth, -.211)
                    left = left - (left - raised) * lift - (left - grip) * tap
                    leftTo(-.577, 1.528, .170, shock)
                    rightTo(.575, 1.322, .281, shock)
                    lean += .246 * tap - .207 * shock
                    crouch += .067 * tap
                    elevation = elevation * (1 - tap) + .716 * shock
                    watch(knock, hold(0, 7, 15, 24))
                }
                5 -> {
                    val show = hold(0, 11, 25, 38)
                    val slice = hold(10, 14, 15, 18) + hold(18, 21, 22, 26)
                    faceQueue(show)
                    lean += .192 * show
                    leftTo(-.200, 1.076, .509, show)
                    rightTo(.119, 1.501 - .233 * slice, .558, show)
                    swivel -= 1.338 * show
                    elevation *= 1 - show
                }
            }
        } else if (guest == null && line == 2) {
            val show = hold(0, 6, 21, 32)
            val tap = hold(6, 10, 11, 15) + hold(15, 19, 20, 25)
            left = mix(left, knock.offset(.0, .292 - .160 * tap, .244), show)
            lean += .336 * show
            watch(knock, show)
        } else if (guest == null && line == 3) {
            val ring = hold(12, 16, 20, 34)
            leftTo(-.392, 1.677, .044, ring)
            rightTo(.392, 1.677, .044, ring)
            lean -= .209 * ring
        } else if (guest == lead.next) {
            when (line) {
                4 -> {
                    val ask = hold(0, 8, 18, 32)
                    rightTo(.235, 1.175, .730, ask)
                    lean += .239 * ask
                }
                6 -> {
                    val grip = hold(0, 6, 26, 37)
                    val hammer = hold(7, 11, 12, 17) + hold(18, 22, 23, 29)
                    rightTo(.362, 1.601 - .412 * hammer, .281 + .342 * hammer, grip)
                    leftTo(-.189, 1.079, .483, grip)
                    lean += .189 * hammer
                    crouch += .061 * hammer
                    watch(left, grip)
                }
            }
        }
    }
}
