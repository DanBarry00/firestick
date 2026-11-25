package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import kotlin.concurrent.thread

/**
 * Checkers (standard rules): pieces move diagonally forward; jumping is compulsory and multi-jumps must
 * be finished; reach the far side to be crowned (kings move both ways). Win by leaving the other side
 * with no moves. D-pad moves the cursor, A picks a piece then where it goes. Pass the controller or play the computer.
 */
class CheckersActivity : GameActivity() { override fun createGame() = CheckersView(this) }

class CheckersView(act: Activity) : ArcadeView(act, 16f, 9f) {
    companion object {
        const val SQ = 1f; const val LEFT = 4f; const val TOP = 0.5f
        const val CPU_DEPTH = 5
    }
    override val gameName = "Checkers"
    override val seatRange = 2..2
    override val allowComputers = true

    /** A full move: start square, landing squares in order, squares jumped. */
    private class Move(val from: Int, val path: List<Int>, val captured: List<Int>)

    // board: 0 empty; +1/+2 = seat 0 man/king (moves up); -1/-2 = seat 1 man/king (moves down)
    private var board = IntArray(64)
    private var turn = 0
    private var cx = 2; private var cy = 5
    private var selected = -1
    private var progress = 0                 // landing squares already taken in the current move
    private var options = listOf<Move>()     // legal full moves still consistent with what's been done
    @Volatile private var thinking = false
    private var winner = -1

    override fun menuLines() = listOf("Jumps are compulsory  •  reach the far side to be crowned",
        "D-pad moves  •  A picks a piece, then A again where it should go")

    override fun startGame() {
        board = IntArray(64)
        for (r in 0 until 8) for (c in 0 until 8) if ((r + c) % 2 == 1) {
            if (r < 3) board[r * 8 + c] = -1 else if (r > 4) board[r * 8 + c] = 1
        }
        turn = 0; selected = -1; progress = 0; winner = -1; cx = 2; cy = 5
    }

    private fun sideOf(v: Int) = if (v > 0) 0 else if (v < 0) 1 else -1

    private fun legalMoves(b: IntArray, side: Int): List<Move> {
        val jumps = mutableListOf<Move>(); val steps = mutableListOf<Move>()
        for (sq in 0 until 64) {
            if (sideOf(b[sq]) != side) continue
            val king = kotlin.math.abs(b[sq]) == 2
            val dirs = (if (side == 0 || king) listOf(-1) else emptyList()) + (if (side == 1 || king) listOf(1) else emptyList())
            jumpChains(b, sq, sq, side, king, emptyList(), emptyList(), jumps)
            for (dr in dirs) for (dc in listOf(-1, 1)) {
                val r = sq / 8 + dr; val c = sq % 8 + dc
                if (r in 0..7 && c in 0..7 && b[r * 8 + c] == 0) steps.add(Move(sq, listOf(r * 8 + c), emptyList()))
            }
        }
        return if (jumps.isNotEmpty()) jumps else steps
    }

    private fun jumpChains(b: IntArray, from: Int, at: Int, side: Int, king: Boolean, path: List<Int>, caps: List<Int>, out: MutableList<Move>) {
        val dirs = (if (side == 0 || king) listOf(-1) else emptyList()) + (if (side == 1 || king) listOf(1) else emptyList())
        var extended = false
        for (dr in dirs) for (dc in listOf(-1, 1)) {
            val mr = at / 8 + dr; val mc = at % 8 + dc; val lr = at / 8 + 2 * dr; val lc = at % 8 + 2 * dc
            if (lr !in 0..7 || lc !in 0..7) continue
            val mid = mr * 8 + mc; val land = lr * 8 + lc
            if (sideOf(b[mid]) != 1 - side || mid in caps || (b[land] != 0 && land != from)) continue
            // crowning ends the move
            val crowns = !king && ((side == 0 && lr == 0) || (side == 1 && lr == 7))
            extended = true
            if (crowns) out.add(Move(from, path + land, caps + mid))
            else jumpChains(b, from, land, side, king, path + land, caps + mid, out)
        }
        if (!extended && path.isNotEmpty()) out.add(Move(from, path, caps))
    }

    private fun apply(b: IntArray, m: Move): IntArray {
        val n = b.copyOf()
        val piece = n[m.from]; n[m.from] = 0
        m.captured.forEach { n[it] = 0 }
        val end = m.path.last()
        n[end] = when { piece == 1 && end / 8 == 0 -> 2; piece == -1 && end / 8 == 7 -> -2; else -> piece }
        return n
    }

    // ---------- input ----------
    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY || isComputer(turn)) return
        cx = (cx + d.dx).coerceIn(0, 7); cy = (cy + d.dy).coerceIn(0, 7)
    }

    override fun onAction(player: Int) {
        if (isComputer(turn)) return
        val sq = cy * 8 + cx
        if (progress == 0 && sideOf(board[sq]) == turn) {   // pick (or re-pick) a piece
            val mine = legalMoves(board, turn).filter { it.from == sq }
            if (mine.isEmpty()) { lose(); return }   // e.g. another piece must jump
            selected = sq; options = mine; beep(); return
        }
        if (selected < 0) return
        val next = options.filter { it.path[progress] == sq }
        if (next.isEmpty()) { if (progress == 0) { selected = -1 }; return }
        options = next; progress++; hit()
        val done = options.firstOrNull { it.path.size == progress }
        if (done != null) finish(done)
    }

    private fun finish(m: Move) {
        board = apply(board, m)
        selected = -1; progress = 0; options = emptyList()
        turn = 1 - turn
        if (legalMoves(board, turn).isEmpty()) { winner = 1 - turn; gameOver() }
    }

    // ---------- computer ----------
    private fun evaluate(b: IntArray, me: Int): Int {
        var v = 0
        for (sq in 0 until 64) {
            val p = b[sq]; if (p == 0) continue
            val worth = if (kotlin.math.abs(p) == 2) 170 else 100 + (if (p > 0) 7 - sq / 8 else sq / 8) * 3
            v += if (sideOf(p) == me) worth else -worth
        }
        return v
    }

    private fun search(b: IntArray, depth: Int, toMove: Int, me: Int, a0: Int, b0: Int): Int {
        val moves = legalMoves(b, toMove)
        if (moves.isEmpty()) return if (toMove == me) -100000 else 100000
        if (depth == 0) return evaluate(b, me)
        var alpha = a0; var beta = b0
        for (m in moves) {
            val v = search(apply(b, m), depth - 1, 1 - toMove, me, alpha, beta)
            if (toMove == me) alpha = maxOf(alpha, v) else beta = minOf(beta, v)
            if (alpha >= beta) break
        }
        return if (toMove == me) alpha else beta
    }

    override fun step(dt: Float) {
        if (!isComputer(turn) || thinking) return
        thinking = true
        val snapshot = board.copyOf(); val me = turn
        thread {
            val moves = legalMoves(snapshot, me).shuffled()
            val best = moves.maxByOrNull { search(apply(snapshot, it), CPU_DEPTH - 1, 1 - me, me, -1_000_000, 1_000_000) }
            post { thinking = false; if (state == State.PLAY && turn == me && best != null) { hit(); finish(best) } }
        }
    }

    override fun overTitle() = "${seatName(winner)} WINS!"

    // ---------- drawing ----------
    override fun drawGame(c: Canvas) {
        fill.color = 0xFF1B1B1B.toInt(); c.drawRect(X(0f), Y(0f), X(16f), Y(9f), fill)
        val targets = if (selected >= 0) options.map { it.path[progress] }.toSet() else emptySet()
        val movable = if (state == State.PLAY && !isComputer(turn) && selected < 0) legalMoves(board, turn).map { it.from }.toSet() else emptySet()
        for (r in 0 until 8) for (col in 0 until 8) {
            val sq = r * 8 + col
            fill.color = if ((r + col) % 2 == 0) 0xFFF0D9B5.toInt() else 0xFF8B5A2B.toInt()
            if (sq == selected) fill.color = 0xFF4E8F3A.toInt()
            c.drawRect(X(LEFT + col), Y(TOP + r), X(LEFT + col + 1), Y(TOP + r + 1), fill)
            if (sq in targets) { fill.color = 0x88FFFFFF.toInt(); c.drawCircle(X(LEFT + col + 0.5f), Y(TOP + r + 0.5f), 0.15f * s, fill) }
            val p = board[sq]
            if (p != 0) {
                if (sq in movable) { fill.color = 0x66FFFFFF; c.drawCircle(X(LEFT + col + 0.5f), Y(TOP + r + 0.5f), 0.45f * s, fill) }
                fill.color = 0xFF000000.toInt(); c.drawCircle(X(LEFT + col + 0.5f), Y(TOP + r + 0.53f), 0.4f * s, fill)
                fill.color = seatColor(sideOf(p)); c.drawCircle(X(LEFT + col + 0.5f), Y(TOP + r + 0.5f), 0.38f * s, fill)
                if (kotlin.math.abs(p) == 2) { text.textSize = 0.45f * s; text.color = 0xFF000000.toInt(); c.drawText("♔", X(LEFT + col + 0.5f), Y(TOP + r + 0.66f), text); text.color = 0xFFCFD8DC.toInt() }
            }
        }
        if (state == State.PLAY && !isComputer(turn)) {   // cursor
            fill.color = seatColor(turn)
            val l = X(LEFT + cx); val t = Y(TOP + cy); val w = 0.07f * s
            c.drawRect(l, t, l + s, t + w, fill); c.drawRect(l, t + s - w, l + s, t + s, fill)
            c.drawRect(l, t, l + w, t + s, fill); c.drawRect(l + s - w, t, l + s, t + s, fill)
        }
        text.textSize = 0.4f * s
        for (side in 0..1) {
            val n = board.count { sideOf(it) == side }
            text.color = seatColor(side)
            c.drawText("${seatName(side)}", X(2f), Y(if (side == 1) 1.5f else 7.5f), text)
            c.drawText("$n pieces", X(2f), Y(if (side == 1) 2.1f else 8.1f), text)
        }
        text.color = seatColor(turn)
        if (state == State.PLAY) c.drawText(if (thinking) "Thinking…" else "Your move", X(14f), Y(if (turn == 1) 1.5f else 7.5f), text)
        text.color = 0xFFCFD8DC.toInt()
    }
}
