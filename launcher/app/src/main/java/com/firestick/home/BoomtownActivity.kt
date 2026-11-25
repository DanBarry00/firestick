package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.min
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

    private val ICON = mapOf(Kind.PAYDAY to "💰", Kind.LUCKY to "🍀", Kind.TRAM to "🚋", Kind.TAX to "🏛️", Kind.REST to "☕",
        Kind.FAIR to "🎡", Kind.TOW to "🚛")
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF2B2B2B.toInt(); typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF5D4E37.toInt(); typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL) }

    override fun drawGame(c: Canvas) {
        // wooden table + board with a shadow
        gradientRect(c, X(0f), Y(0f), X(16f), Y(9f), 0xFF4E342E.toInt(), 0xFF2E1F1B.toInt())
        fill.color = 0x66000000; c.drawRoundRect(X(BOARD_L + 0.08f), Y(BOARD_T + 0.14f), X(BOARD_R + 0.08f), Y(BOARD_B + 0.14f), 0.25f * s, 0.25f * s, fill)
        fill.color = 0xFFEDE6D3.toInt(); c.drawRoundRect(X(BOARD_L), Y(BOARD_T), X(BOARD_R), Y(BOARD_B), 0.25f * s, 0.25f * s, fill)
        // inner field: soft green with the town's name and skyline
        val il = BOARD_L + cw; val it = BOARD_T + ch; val ir = BOARD_R - cw; val ib = BOARD_B - ch
        gradientRect(c, X(il), Y(it), X(ir), Y(ib), 0xFFCFE8C9.toInt(), 0xFFA9D3A0.toInt())
        drawSkyline(c, il, ir, ib)
        for (i in 0 until SPACES) drawSpace(c, i)
        // tokens: glossy counters, nudged apart when several share a space
        for (p in 0 until seats) if (inGame[p]) {
            val r = cell(pos[p])
            val tx = r.left + r.width() * (0.27f + (p % 3) * 0.23f); val ty = r.top + r.height() * (0.62f + (p / 3) * 0.2f)
            fill.color = 0x66000000; c.drawCircle(X(tx + 0.03f), Y(ty + 0.05f), 0.15f * s, fill)
            glossyCircle(c, X(tx), Y(ty), 0.14f * s, seatColor(p))
            fill.color = 0xFFFFFFFF.toInt(); text.textSize = 0.15f * s; text.color = 0xFF111111.toInt(); text.isFakeBoldText = true
            c.drawText("${p + 1}", X(tx), Y(ty + 0.055f), text); text.isFakeBoldText = false
        }
        if (state == State.MENU) { text.color = GameStyle.TEXT_DIM; return }
        val cr = cell(cursor)
        cursorBox(c, X(cr.left), Y(cr.top), X(cr.right), Y(cr.bottom), seatColor(turn), 0.12f * s)

        // centre: title, dice, the space under the cursor as a deed card, and what's happening
        val mx = (il + ir) / 2
        title.textSize = 0.62f * s; title.color = 0xFF2E7D32.toInt()
        c.drawText("BOOMTOWN", X(mx), Y(it + 0.75f), title); title.color = GameStyle.ACCENT
        text.textSize = 0.24f * s; text.color = 0xFF33512E.toInt()
        c.drawText("Round $round of $MAX_ROUNDS   ·   Town Fair pot $fairPot", X(mx), Y(it + 1.12f), text)
        drawDie(c, mx - 1.45f, it + 1.45f, dice.first); drawDie(c, mx - 0.65f, it + 1.45f, dice.second)
        drawDeed(c, mx + 0.25f, it + 1.3f, board[cursor])
        panel(c, X(il + 0.25f), Y(ib - 1.55f), X(ir - 0.25f), Y(ib - 0.2f), 0.15f * s)
        text.color = GameStyle.TEXT; text.textSize = 0.24f * s
        log.chunked(64).take(2).forEachIndexed { k, l -> c.drawText(l, X(mx), Y(ib - 1.15f + k * 0.32f), text) }
        if (!isComputer(turn)) drawHintsAt(c, X(mx), Y(ib - 0.48f), when (phase) {
            Phase.ROLL -> listOf("A" to "Roll the dice")
            Phase.BUY -> listOf("A" to "Buy for ${board[pos[turn]].price}", "B" to "Skip")
            Phase.AFTER -> listOf("◀▶" to "Look around", "A" to "Build", "B" to "End turn")
            Phase.MOVING -> emptyList()
        })

        // players
        for (p in 0 until seats) {
            val y = 0.25f + p * 1.42f
            panel(c, X(11.5f), Y(y), X(15.8f), Y(y + 1.25f), 0.15f * s, if (p == turn) 0xF0263A4D.toInt() else GameStyle.PANEL)
            if (p == turn) cursorBox(c, X(11.5f), Y(y), X(15.8f), Y(y + 1.25f), seatColor(p), 0.15f * s)
            glossyCircle(c, X(11.95f), Y(y + 0.45f), 0.25f * s, if (inGame[p]) seatColor(p) else 0xFF607D8B.toInt())
            text.textAlign = Paint.Align.LEFT; text.isFakeBoldText = true; text.textSize = 0.3f * s
            text.color = if (inGame[p]) GameStyle.TEXT else GameStyle.TEXT_DIM
            c.drawText(seatName(p) + (if (!inGame[p]) "  (out)" else ""), X(12.35f), Y(y + 0.42f), text)
            text.isFakeBoldText = false; text.textSize = 0.34f * s; text.color = 0xFF9CCC65.toInt()
            c.drawText("$${cash[p]}", X(12.35f), Y(y + 0.85f), text)
            // owned streets as little colour chips
            var chipX = 13.7f
            board.filter { it.owner == p }.forEach { sp ->
                if (chipX > 15.6f) return@forEach
                fill.color = if (sp.group >= 0) GROUP_COLORS[sp.group] else 0xFFB0BEC5.toInt()
                c.drawRoundRect(X(chipX), Y(y + 0.62f), X(chipX + 0.14f), Y(y + 0.92f), 0.03f * s, 0.03f * s, fill)
                chipX += 0.19f
            }
            text.textAlign = Paint.Align.CENTER
        }
        text.color = GameStyle.TEXT_DIM
        if (bannerT > 0) { title.textSize = 0.55f * s; c.drawText(banner, X(mx), Y(BOARD_B / 2 + 0.6f), title) }
    }

    private fun drawSpace(c: Canvas, i: Int) {
        val r = cell(i); val sp = board[i]
        val l = X(r.left + 0.03f); val t = Y(r.top + 0.03f); val rr = X(r.right - 0.03f); val b = Y(r.bottom - 0.03f)
        fill.color = 0xFFFBF8EF.toInt(); c.drawRoundRect(l, t, rr, b, 0.08f * s, 0.08f * s, fill)
        val cx = (l + rr) / 2
        if (sp.kind == Kind.STREET) {
            grad.shader = android.graphics.LinearGradient(0f, t, 0f, t + 0.26f * s, GameStyle.lighten(GROUP_COLORS[sp.group], 0.2f), GROUP_COLORS[sp.group], android.graphics.Shader.TileMode.CLAMP)
            c.drawRoundRect(l, t, rr, t + 0.26f * s, 0.08f * s, 0.08f * s, grad)
            c.drawRect(l, t + 0.13f * s, rr, t + 0.26f * s, grad)
            if (sp.level in 1..3) for (k in 0 until sp.level) drawHouse(c, cx + (k - (sp.level - 1) / 2f) * 0.26f * s, t + 0.13f * s, 0xFF2E7D32.toInt())
            if (sp.level == 4) drawTower(c, cx, t + 0.13f * s)
            label.textSize = 0.15f * s
            sp.name.split(" ").forEachIndexed { k, w -> c.drawText(w.uppercase(), cx, t + (0.48f + k * 0.18f) * s, label) }
        } else {
            emoji.textSize = 0.34f * s
            c.drawText(ICON[sp.kind] ?: if (sp.name.startsWith("Power")) "⚡" else "💧", cx, t + 0.45f * s, emoji)
            label.textSize = 0.13f * s
            c.drawText(sp.name.uppercase(), cx, t + 0.68f * s, label)
        }
        if (sp.owner >= 0) {   // owner ribbon along the bottom
            fill.color = seatColor(sp.owner); c.drawRoundRect(l + 0.08f * s, b - 0.12f * s, rr - 0.08f * s, b - 0.04f * s, 0.04f * s, 0.04f * s, fill)
        } else if (sp.price > 0) { ink.textSize = 0.15f * s; c.drawText("$${sp.price}", cx, b - 0.07f * s, ink) }
    }

    private fun drawHouse(c: Canvas, x: Float, y: Float, color: Int) {
        val w = 0.1f * s
        fill.color = color
        c.drawRect(x - w, y - w * 0.2f, x + w, y + w * 0.9f, fill)
        c.drawPath(android.graphics.Path().apply { moveTo(x - w * 1.25f, y - w * 0.1f); lineTo(x, y - w * 1.1f); lineTo(x + w * 1.25f, y - w * 0.1f); close() }, fill)
    }

    private fun drawTower(c: Canvas, x: Float, y: Float) {
        val w = 0.13f * s
        fill.color = 0xFFC62828.toInt(); c.drawRoundRect(x - w, y - w * 1.0f, x + w, y + w * 0.95f, w * 0.2f, w * 0.2f, fill)
        fill.color = 0xFFFFF59D.toInt()
        for (row in 0..2) for (col in -1..1 step 2) c.drawRect(x + col * w * 0.45f - w * 0.18f, y - w * 0.7f + row * w * 0.55f, x + col * w * 0.45f + w * 0.18f, y - w * 0.42f + row * w * 0.55f, fill)
    }

    private fun drawSkyline(c: Canvas, l: Float, r: Float, b: Float) {
        fill.color = 0x2A1B5E20
        val rnd = Random(7)
        var x = l + 0.1f
        while (x < r - 0.3f) { val w = 0.3f + rnd.nextFloat() * 0.4f; val h = 0.4f + rnd.nextFloat() * 1.2f; c.drawRect(X(x), Y(b - h), X(min(x + w, r)), Y(b), fill); x += w + 0.05f }
    }

    /** A rounded white die with pips. (x, y) = top-left in world units. */
    private fun drawDie(c: Canvas, x: Float, y: Float, v: Int) {
        val sz = 0.62f
        fill.color = 0x55000000; c.drawRoundRect(X(x + 0.04f), Y(y + 0.06f), X(x + sz + 0.04f), Y(y + sz + 0.06f), 0.12f * s, 0.12f * s, fill)
        fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(X(x), Y(y), X(x + sz), Y(y + sz), 0.12f * s, 0.12f * s, fill)
        val pips = when (v) { 1 -> listOf(1 to 1); 2 -> listOf(0 to 0, 2 to 2); 3 -> listOf(0 to 0, 1 to 1, 2 to 2)
            4 -> listOf(0 to 0, 2 to 0, 0 to 2, 2 to 2); 5 -> listOf(0 to 0, 2 to 0, 1 to 1, 0 to 2, 2 to 2); else -> listOf(0 to 0, 2 to 0, 0 to 1, 2 to 1, 0 to 2, 2 to 2) }
        fill.color = 0xFF263238.toInt()
        for ((px, py) in pips) c.drawCircle(X(x + 0.13f + px * 0.18f), Y(y + 0.13f + py * 0.18f), 0.055f * s, fill)
    }

    /** The space under the cursor as a little deed card: colour header, price, rents. */
    private fun drawDeed(c: Canvas, x: Float, y: Float, sp: Space) {
        val w = 2.6f; val h = 2.2f
        fill.color = 0x55000000; c.drawRoundRect(X(x + 0.05f), Y(y + 0.07f), X(x + w + 0.05f), Y(y + h + 0.07f), 0.1f * s, 0.1f * s, fill)
        fill.color = 0xFFFFFDF7.toInt(); c.drawRoundRect(X(x), Y(y), X(x + w), Y(y + h), 0.1f * s, 0.1f * s, fill)
        val head = if (sp.kind == Kind.STREET) GROUP_COLORS[sp.group] else 0xFF607D8B.toInt()
        fill.color = head; c.drawRoundRect(X(x + 0.08f), Y(y + 0.08f), X(x + w - 0.08f), Y(y + 0.52f), 0.06f * s, 0.06f * s, fill)
        label.textSize = 0.2f * s; label.color = 0xFFFFFFFF.toInt()
        c.drawText(sp.name.uppercase(), X(x + w / 2), Y(y + 0.37f), label); label.color = 0xFF2B2B2B.toInt()
        ink.textSize = 0.17f * s
        val lines = when (sp.kind) {
            Kind.STREET -> listOf("Price $${sp.price}   ·   build $${buildCost(sp)}", "Rent $${sp.rent}  (×2 with the set)",
                "Shops: $${sp.rent * RENT_MULT[1]} / $${sp.rent * RENT_MULT[2]} / $${sp.rent * RENT_MULT[3]}", "Tower: $${sp.rent * RENT_MULT[4]}",
                if (sp.owner >= 0) "Owner: ${seatName(sp.owner)}" else "For sale")
            Kind.TRAM -> listOf("Price $${sp.price}", "Rent $25, or $50 with both trams", if (sp.owner >= 0) "Owner: ${seatName(sp.owner)}" else "For sale")
            Kind.UTILITY -> listOf("Price $${sp.price}", "Rent 4× the dice", "10× with both works", if (sp.owner >= 0) "Owner: ${seatName(sp.owner)}" else "For sale")
            Kind.PAYDAY -> listOf("Collect $$PAYDAY", "every time you pass")
            Kind.LUCKY -> listOf("Draw a card:", "could be good, could be bad")
            Kind.TAX -> listOf("Pay 10% of your cash", "(at least $50)", "into the Town Fair pot")
            Kind.REST -> listOf("Just resting")
            Kind.FAIR -> listOf("Win the Town Fair pot!", "Currently $$fairPot")
            Kind.TOW -> listOf("Towed to the Rest Stop", "and miss a turn")
        }
        lines.forEachIndexed { k, l -> c.drawText(l, X(x + w / 2), Y(y + 0.8f + k * 0.27f), ink) }
    }

    /** Button hints centred on a screen-pixel position (drawHints uses 16 × 9 screen units). */
    private fun drawHintsAt(c: Canvas, px: Float, py: Float, hints: List<Pair<String, String>>) {
        c.save(); c.translate(px - UX(UI_W / 2), py - UY(4f)); drawHints(c, 4f, hints); c.restore()
    }
}
