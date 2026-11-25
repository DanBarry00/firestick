package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.random.Random

/**
 * Boomtown: a property board game for 2–6 players (pass the controller; any seat can be the computer).
 * Roll, move round the 28-space board, buy streets, charge rent. Own both streets of a colour to build
 * shops (up to 3) and then a tower. Run out of money and you're out; last one standing wins, or the
 * richest after 25 rounds.
 *
 * A = roll / buy / build. B = skip buying, or end your turn. D-pad (after rolling) picks a street to build on.
 */
class BoomtownActivity : GameActivity() { override fun createGame() = BoomtownView(this) }

class BoomtownView(act: Activity) : ArcadeView(act, 16f, 9f) {
    companion object {
        const val SPACES = 28
        const val START_CASH = 1500; const val PAYDAY = 200
        const val MAX_ROUNDS = 25
        const val BOARD_L = 0.2f; const val BOARD_T = 0.2f; const val BOARD_R = 11.2f; const val BOARD_B = 8.8f
    }
    override val gameName = "Boomtown"
    override val seatRange = 2..6
    override val allowComputers = true

    private enum class Kind { PAYDAY, STREET, TRAM, UTILITY, LUCKY, TAX, REST, FAIR, TOW }
    private class Space(val name: String, val kind: Kind, val group: Int = -1, val price: Int = 0, val rent: Int = 0) {
        var owner = -1; var level = 0   // 0 = empty lot, 1..3 shops, 4 = tower
    }
    private val GROUP_COLORS = intArrayOf(0xFF8D6E63.toInt(), 0xFF4FC3F7.toInt(), 0xFFEC407A.toInt(), 0xFFFFA726.toInt(),
        0xFFE53935.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF3949AB.toInt())

    private fun newBoard() = listOf(
        Space("Payday Plaza", Kind.PAYDAY),
        Space("Mill Row", Kind.STREET, 0, 60, 4), Space("Lucky Draw", Kind.LUCKY), Space("Kiln Lane", Kind.STREET, 0, 70, 5),
        Space("Harbour Tram", Kind.TRAM, price = 180), Space("Bay Walk", Kind.STREET, 1, 100, 7), Space("Gull Street", Kind.STREET, 1, 110, 8),
        Space("Rest Stop", Kind.REST),
        Space("Rose Court", Kind.STREET, 2, 140, 10), Space("Power Works", Kind.UTILITY, price = 150), Space("Lily Avenue", Kind.STREET, 2, 150, 11),
        Space("Lucky Draw", Kind.LUCKY), Space("Copper Road", Kind.STREET, 3, 180, 14), Space("Brass Way", Kind.STREET, 3, 190, 15),
        Space("Town Fair", Kind.FAIR),
        Space("Ember Square", Kind.STREET, 4, 220, 18), Space("City Tax", Kind.TAX), Space("Forge Street", Kind.STREET, 4, 230, 19),
        Space("Summit Tram", Kind.TRAM, price = 180), Space("Sun Terrace", Kind.STREET, 5, 260, 22), Space("Gold Mile", Kind.STREET, 5, 270, 23),
        Space("Tow Truck", Kind.TOW),
        Space("Pine Heights", Kind.STREET, 6, 300, 26), Space("Lucky Draw", Kind.LUCKY), Space("Cedar Ridge", Kind.STREET, 6, 310, 27),
        Space("Water Works", Kind.UTILITY, price = 150), Space("Crown Park", Kind.STREET, 7, 350, 35), Space("Skyline Drive", Kind.STREET, 7, 400, 50),
    )
    /** Rent multiplier by level (0 = lot, ×2 if the owner has the whole colour; 1–3 shops; 4 = tower). */
    private val RENT_MULT = intArrayOf(1, 5, 14, 32, 50)
    private fun buildCost(sp: Space) = 50 + sp.group * 25

    private val CARDS = listOf(
        "Street party! Collect 50" to { p: Int -> cash[p] += 50 },
        "Pothole repairs: pay 40" to { p: Int -> pay(p, 40, -1) },
        "Your cake wins first prize: collect 100" to { p: Int -> cash[p] += 100 },
        "Parking fine: pay 30" to { p: Int -> pay(p, 30, -1) },
        "Take the scenic route to Payday Plaza" to { p: Int -> moveTo(p, 0) },
        "Hitch a ride 3 spaces forward" to { p: Int -> moveTo(p, (pos[p] + 3) % SPACES) },
        "It's your birthday: everyone gives you 20" to { p: Int -> (0 until seats).filter { it != p && inGame[it] }.forEach { o -> pay(o, 20, p) } },
        "Shop upkeep: pay 15 per shop, 60 per tower" to { p: Int -> pay(p, board.filter { it.owner == p }.sumOf { if (it.level == 4) 60 else it.level * 15 }, -1) },
        "Found a wallet, hand it in: reward 25" to { p: Int -> cash[p] += 25 },
        "Tow truck! Go to the Rest Stop and sit out a turn" to { p: Int -> pos[p] = 7; skip[p] = true },
    )

    private enum class Phase { ROLL, MOVING, BUY, AFTER }
    private var board = newBoard()
    private val cash = IntArray(6); private val pos = IntArray(6); private val inGame = BooleanArray(6); private val skip = BooleanArray(6)
    private var turn = 0; private var round = 1
    private var phase = Phase.ROLL
    private var dice = 1 to 1; private var rolledDouble = false
    private var stepsLeft = 0; private var stepT = 0f
    private var cursor = 0
    private var fairPot = 0
    private var log = ""; private var banner = ""; private var bannerT = 0f
    private var cpuT = 0f
    private var winner = -1

    override fun menuLines() = listOf("Buy streets, charge rent, build shops and towers  •  last one with money wins",
        "A rolls / buys / builds  •  B skips or ends your turn  •  pass the controller")

    override fun startGame() {
        board = newBoard()
        for (p in 0 until 6) { cash[p] = START_CASH; pos[p] = 0; inGame[p] = p < seats; skip[p] = false }
        turn = 0; round = 1; fairPot = 0; winner = -1
        beginTurn()
    }

    private fun beginTurn() {
        phase = Phase.ROLL; rolledDouble = false; cursor = pos[turn]; cpuT = 1f
        banner = "${seatName(turn)}'s turn" + (if (isComputer(turn)) "" else " — pass the controller"); bannerT = 1.6f
        log = "A to roll the dice"
        if (skip[turn]) { skip[turn] = false; log = "${seatName(turn)} sits out this turn at the Rest Stop"; phase = Phase.AFTER }
    }

    private fun roll() {
        dice = Random.nextInt(1, 7) to Random.nextInt(1, 7)
        rolledDouble = dice.first == dice.second
        stepsLeft = dice.first + dice.second; stepT = 0f; phase = Phase.MOVING; beep()
        log = "Rolled ${dice.first} + ${dice.second}" + if (rolledDouble) " — doubles, roll again after!" else ""
    }

    private fun moveTo(p: Int, target: Int) {
        if (target < pos[p]) { cash[p] += PAYDAY; log += "  •  passed Payday Plaza +$PAYDAY" }
        pos[p] = target; land(p)
    }

    /** Pay [amount] to [to] (-1 = the town, which feeds the Town Fair pot). Sells buildings if short; out if still short. */
    private fun pay(p: Int, amount: Int, to: Int) {
        if (amount <= 0) return
        cash[p] -= amount
        while (cash[p] < 0) {
            val sell = board.filter { it.owner == p && it.level > 0 }.maxByOrNull { it.level } ?: break
            sell.level--; cash[p] += buildCost(sell) / 2
        }
        val paid = if (cash[p] < 0) amount + cash[p] else amount
        if (to >= 0) cash[to] += paid else fairPot += paid
        if (cash[p] < 0) bankrupt(p)
    }

    private fun bankrupt(p: Int) {
        inGame[p] = false; cash[p] = 0
        board.filter { it.owner == p }.forEach { it.owner = -1; it.level = 0 }
        banner = "${seatName(p)} is bankrupt!"; bannerT = 2f; lose()
        val left = (0 until seats).filter { inGame[it] }
        if (left.size == 1) { winner = left[0]; gameOver() }
    }

    private fun ownsGroup(p: Int, g: Int) = board.filter { it.group == g }.all { it.owner == p }

    private fun rentFor(sp: Space): Int = when (sp.kind) {
        Kind.STREET -> sp.rent * (if (sp.level == 0 && ownsGroup(sp.owner, sp.group)) 2 else RENT_MULT[sp.level])
        Kind.TRAM -> 25 * (1 shl (board.count { it.kind == Kind.TRAM && it.owner == sp.owner } - 1))
        Kind.UTILITY -> (dice.first + dice.second) * (if (board.count { it.kind == Kind.UTILITY && it.owner == sp.owner } == 2) 10 else 4)
        else -> 0
    }

    private fun land(p: Int) {
        val sp = board[pos[p]]
        when (sp.kind) {
            Kind.STREET, Kind.TRAM, Kind.UTILITY -> when (sp.owner) {
                -1 -> { if (cash[p] >= sp.price) { phase = Phase.BUY; log = "${sp.name} is for sale: ${sp.price}. A buys, B skips."; return } else log = "${sp.name}: can't afford it" }
                p -> log = "Your own ${sp.name}"
                else -> { val r = rentFor(sp); pay(p, r, sp.owner); log = "Rent at ${sp.name}: paid $r to ${seatName(sp.owner)}"; lose() }
            }
            Kind.LUCKY -> {
                val (text, effect) = CARDS.random()
                val before = pos[p]
                log = ""; effect(p)   // may move the player and land them somewhere else
                log = "Lucky Draw: $text" + (if (pos[p] != before && log.isNotEmpty()) "  •  $log" else "")
                if (phase != Phase.BUY) phase = Phase.AFTER
                return
            }
            Kind.TAX -> { val t = maxOf(50, cash[p] / 10); pay(p, t, -1); log = "City Tax: paid $t" }
            Kind.FAIR -> { cash[p] += fairPot; log = "Town Fair! You win the pot: $fairPot"; fairPot = 0; hit() }
            Kind.TOW -> { pos[p] = 7; skip[p] = true; rolledDouble = false; log = "Towed to the Rest Stop: sit out your next turn" }
            Kind.PAYDAY, Kind.REST -> {}
        }
        if (phase != Phase.BUY) phase = Phase.AFTER
    }

    private fun buy() {
        val sp = board[pos[turn]]
        cash[turn] -= sp.price; sp.owner = turn; hit()
        log = "Bought ${sp.name}"; phase = Phase.AFTER
    }

    private fun canBuild(p: Int, sp: Space) = sp.kind == Kind.STREET && sp.owner == p && sp.level < 4 && ownsGroup(p, sp.group) && cash[p] >= buildCost(sp) &&
        board.filter { it.group == sp.group }.all { it.level >= sp.level }   // build evenly across the colour

    private fun build(sp: Space) { cash[turn] -= buildCost(sp); sp.level++; hit(); log = "Built ${if (sp.level == 4) "a tower" else "a shop"} on ${sp.name}" }

    private fun endTurn() {
        if (state != State.PLAY) return
        if (rolledDouble && inGame[turn] && !skip[turn]) { phase = Phase.ROLL; rolledDouble = false; log = "Doubles: roll again!"; cpuT = 0.8f; return }
        do {
            turn = (turn + 1) % seats
            if (turn == 0) round++
        } while (!inGame[turn])
        if (round > MAX_ROUNDS) { winner = (0 until seats).filter { inGame[it] }.maxByOrNull { worth(it) }!!; gameOver(); return }
        beginTurn()
    }

    private fun worth(p: Int) = cash[p] + board.filter { it.owner == p }.sumOf { it.price + it.level * buildCost(it) }

    // ---------- input ----------
    override fun onAction(player: Int) {
        if (isComputer(turn) || bannerT > 1f) return
        when (phase) {
            Phase.ROLL -> roll()
            Phase.BUY -> buy()
            Phase.AFTER -> board[cursor].let { if (canBuild(turn, it)) build(it) else if (cursor == pos[turn]) endTurn() else lose() }
            else -> {}
        }
    }

    override fun onBackKey() {
        if (state != State.PLAY) return super.onBackKey()
        if (isComputer(turn)) return
        when (phase) {
            Phase.BUY -> { log = "Skipped ${board[pos[turn]].name}"; phase = Phase.AFTER }
            Phase.AFTER -> endTurn()
            else -> {}
        }
    }

    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY || isComputer(turn) || phase != Phase.AFTER) return
        cursor = (cursor + (if (d == Dir.RIGHT || d == Dir.DOWN) 1 else -1) + SPACES) % SPACES; beep()
    }

    // ---------- flow + computer ----------
    override fun step(dt: Float) {
        if (bannerT > 0) bannerT -= dt
        if (phase == Phase.MOVING) {
            stepT += dt
            if (stepT >= 0.22f) {
                stepT = 0f; pos[turn] = (pos[turn] + 1) % SPACES; stepsLeft--; beep()
                if (pos[turn] == 0) { cash[turn] += PAYDAY; log += "  •  Payday +$PAYDAY" }
                if (stepsLeft == 0) { cursor = pos[turn]; land(turn) }
            }
            return
        }
        if (!isComputer(turn)) return
        cpuT -= dt; if (cpuT > 0) return
        cpuT = 0.7f
        when (phase) {
            Phase.ROLL -> roll()
            Phase.BUY -> if (cash[turn] - board[pos[turn]].price >= 150) buy() else { log = "${seatName(turn)} passes"; phase = Phase.AFTER }
            Phase.AFTER -> {
                val target = board.filter { canBuild(turn, it) && cash[turn] - buildCost(it) >= 250 }.minByOrNull { it.level }
                if (target != null) { cursor = board.indexOf(target); build(target) } else endTurn()
            }
            else -> {}
        }
    }

    override fun overTitle() = "${seatName(winner)} WINS BOOMTOWN!"
    override fun overLines() = listOf((0 until seats).joinToString("   ") { "${seatName(it)}: ${worth(it)}" })

    // ---------- drawing ----------
    // 8 spaces along each side (corners shared), so each side is 8 cells
    private val cw = (BOARD_R - BOARD_L) / 8; private val ch = (BOARD_B - BOARD_T) / 8
    /** Space rectangle: clockwise from the top-left corner. */
    private fun cell(i: Int): RectF {
        val (col, row) = when {
            i <= 7 -> i to 0
            i <= 14 -> 7 to (i - 7)
            i <= 21 -> (21 - i) to 7
            else -> 0 to (28 - i)
        }
        val l = BOARD_L + col * cw; val t = BOARD_T + row * ch
        return RectF(l, t, l + cw, t + ch)
    }

    override fun drawGame(c: Canvas) {
        fill.color = 0xFF1B2631.toInt(); c.drawRect(X(0f), Y(0f), X(16f), Y(9f), fill)
        fill.color = 0xFF2E7D32.toInt(); c.drawRect(X(BOARD_L + cw), Y(BOARD_T + ch), X(BOARD_R - cw), Y(BOARD_B - ch), fill)
        val small = Paint(text).apply { textSize = 0.17f * s; color = 0xFF111111.toInt() }
        for (i in 0 until SPACES) {
            val r = cell(i); val sp = board[i]
            fill.color = if (sp.kind == Kind.STREET) 0xFFF5F0E1.toInt() else 0xFFE0E0E0.toInt()
            c.drawRect(X(r.left + 0.02f), Y(r.top + 0.02f), X(r.right - 0.02f), Y(r.bottom - 0.02f), fill)
            if (sp.kind == Kind.STREET) { fill.color = GROUP_COLORS[sp.group]; c.drawRect(X(r.left + 0.02f), Y(r.top + 0.02f), X(r.right - 0.02f), Y(r.top + 0.25f), fill) }
            val words = sp.name.split(" ")
            words.forEachIndexed { k, w -> c.drawText(w, X(r.centerX()), Y(r.top + 0.45f + k * 0.2f), small) }
            if (sp.price > 0 && sp.owner < 0) c.drawText("${sp.price}", X(r.centerX()), Y(r.bottom - 0.08f), small)
            if (sp.owner >= 0) {
                fill.color = seatColor(sp.owner); c.drawRect(X(r.left + 0.02f), Y(r.bottom - 0.14f), X(r.right - 0.02f), Y(r.bottom - 0.02f), fill)
                if (sp.level > 0) c.drawText(if (sp.level == 4) "TOWER" else "■".repeat(sp.level), X(r.centerX()), Y(r.top + 0.2f), small)
            }
        }
        // tokens
        for (p in 0 until seats) if (inGame[p]) {
            val r = cell(pos[p])
            fill.color = 0xFF000000.toInt(); c.drawCircle(X(r.left + 0.25f + (p % 3) * 0.42f), Y(r.top + 0.55f + (p / 3) * 0.3f), 0.15f * s, fill)
            fill.color = seatColor(p); c.drawCircle(X(r.left + 0.25f + (p % 3) * 0.42f), Y(r.top + 0.55f + (p / 3) * 0.3f), 0.12f * s, fill)
        }
        if (state == State.MENU) return
        // cursor
        val cr = cell(cursor)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.06f * s; color = seatColor(turn) }
        c.drawRect(X(cr.left), Y(cr.top), X(cr.right), Y(cr.bottom), ring)

        // centre: dice, round, Fair pot, info on the space under the cursor
        val mx = (BOARD_L + BOARD_R) / 2
        big.textSize = 1f * s
        c.drawText("⚀⚁⚂⚃⚄⚅"[dice.first - 1].toString() + " " + "⚀⚁⚂⚃⚄⚅"[dice.second - 1], X(mx), Y(3.2f), big)
        text.textSize = 0.32f * s
        c.drawText("Round $round / $MAX_ROUNDS   •   Town Fair pot: $fairPot", X(mx), Y(1.8f), text)
        val sp = board[cursor]
        val info = when (sp.kind) {
            Kind.STREET -> if (sp.owner < 0) "${sp.name}: ${sp.price} to buy, rent ${sp.rent}" else "${sp.name}: ${seatName(sp.owner)}, rent ${rentFor(sp)}" +
                (if (canBuild(turn, sp)) "  •  A builds for ${buildCost(sp)}" else "")
            Kind.TRAM -> "${sp.name}: tram line, rent 25/50"
            Kind.UTILITY -> "${sp.name}: rent 4× dice (10× with both works)"
            else -> sp.name
        }
        c.drawText(info, X(mx), Y(4.3f), text)
        val wrapped = log.chunked(62)
        wrapped.forEachIndexed { k, l -> c.drawText(l, X(mx), Y(5f + k * 0.42f), text) }
        text.color = seatColor(turn)
        c.drawText(when (phase) {
            Phase.ROLL -> if (isComputer(turn)) "" else "A: roll the dice"
            Phase.BUY -> "A: buy   •   B: skip"
            Phase.AFTER -> if (isComputer(turn)) "" else "◀ ▶ streets  •  A builds on a full set  •  B ends turn"
            Phase.MOVING -> ""
        }, X(mx), Y(6.6f), text)
        text.color = 0xFFCFD8DC.toInt()

        // players panel
        text.textAlign = Paint.Align.LEFT; text.textSize = 0.36f * s
        for (p in 0 until seats) {
            val y = 0.8f + p * 1.3f
            fill.color = if (p == turn) 0xFF37474F.toInt() else 0xFF263238.toInt()
            c.drawRoundRect(X(11.5f), Y(y - 0.5f), X(15.8f), Y(y + 0.65f), 0.12f * s, 0.12f * s, fill)
            text.color = if (inGame[p]) seatColor(p) else 0xFF607D8B.toInt()
            c.drawText(seatName(p) + (if (!inGame[p]) " (out)" else ""), X(11.7f), Y(y), text)
            text.color = 0xFFCFD8DC.toInt()
            c.drawText("$${cash[p]}   •   ${board.count { it.owner == p }} places", X(11.7f), Y(y + 0.45f), text)
        }
        text.textAlign = Paint.Align.CENTER
        if (bannerT > 0) { title.textSize = 0.6f * s; c.drawText(banner, X(mx), Y(7.4f), title) }
    }
}
