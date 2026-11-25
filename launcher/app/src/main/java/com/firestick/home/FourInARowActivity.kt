package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import kotlin.concurrent.thread

/**
 * Four in a Row: drop discs into a 7 × 6 frame; first to line up four (across, down or diagonal) wins.
 * Left/Right picks the column, A drops. Pass the controller, or play the computer.
 */
class FourInARowActivity : GameActivity() { override fun createGame() = FourInARowView(this) }

class FourInARowView(act: Activity) : ArcadeView(act, 16f, 9f) {
    companion object {
        const val COLS = 7; const val ROWS = 6
        const val CELL = 1.15f; const val LEFT = (16f - COLS * CELL) / 2; const val TOP = 1.6f
        const val CPU_DEPTH = 5
    }
    override val gameName = "Four in a Row"
    override val seatRange = 2..2
    override val allowComputers = true

    private val board = IntArray(COLS * ROWS) { -1 }   // seat number or -1; row 0 is the top
    private var turn = 0; private var cursor = COLS / 2
    private var winLine: List<Int>? = null; private var draw = false
    private var dropCol = -1; private var dropRow = 0; private var dropY = 0f   // falling disc animation
    @Volatile private var thinking = false

    override fun menuLines() = listOf("Line up four of your discs across, down or diagonally",
        "◀ ▶ choose a column  •  A drops your disc")

    override fun startGame() { board.fill(-1); turn = 0; cursor = COLS / 2; winLine = null; draw = false; dropCol = -1 }

    private fun landingRow(b: IntArray, col: Int) = (ROWS - 1 downTo 0).firstOrNull { b[it * COLS + col] < 0 }

    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY || isComputer(turn) || dropCol >= 0) return
        if (d.dx != 0) { cursor = (cursor + d.dx + COLS) % COLS; beep() }
        if (d == Dir.DOWN) drop(cursor)
    }

    override fun onAction(player: Int) { if (!isComputer(turn) && dropCol < 0) drop(cursor) }

    private fun drop(col: Int) {
        val row = landingRow(board, col) ?: return
        dropCol = col; dropRow = row; dropY = -0.6f; cursor = col
    }

    override fun step(dt: Float) {
        if (dropCol >= 0) {
            dropY += dt * 14f
            if (dropY >= dropRow) {
                board[dropRow * COLS + dropCol] = turn; dropCol = -1; hit()
                winLine = findWin(board, turn)
                when {
                    winLine != null -> gameOver()
                    board.none { it < 0 } -> { draw = true; gameOver() }
                    else -> turn = 1 - turn
                }
            }
            return
        }
        if (isComputer(turn) && !thinking) {
            thinking = true
            val snapshot = board.copyOf(); val me = turn
            thread {
                val col = bestMove(snapshot, me)
                post { thinking = false; if (state == State.PLAY && turn == me) drop(col) }
            }
        }
    }

    // ---------- rules + computer ----------
    private fun findWin(b: IntArray, who: Int): List<Int>? {
        val dirs = listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)
        for (r in 0 until ROWS) for (c in 0 until COLS) for ((dc, dr) in dirs) {
            val cells = (0..3).map { k -> (r + dr * k) to (c + dc * k) }
            if (cells.all { (rr, cc) -> rr in 0 until ROWS && cc in 0 until COLS && b[rr * COLS + cc] == who }) return cells.map { (rr, cc) -> rr * COLS + cc }
        }
        return null
    }

    /** Score a position for [me]: count open lines of 2 and 3, prefer the centre. */
    private fun evaluate(b: IntArray, me: Int): Int {
        var score = 0
        for (r in 0 until ROWS) if (b[r * COLS + COLS / 2] == me) score += 3
        val dirs = listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)
        for (r in 0 until ROWS) for (c in 0 until COLS) for ((dc, dr) in dirs) {
            val er = r + dr * 3; val ec = c + dc * 3
            if (er !in 0 until ROWS || ec !in 0 until COLS) continue
            var mine = 0; var theirs = 0
            for (k in 0..3) { val v = b[(r + dr * k) * COLS + c + dc * k]; if (v == me) mine++ else if (v >= 0) theirs++ }
            if (theirs == 0) score += when (mine) { 2 -> 2; 3 -> 6; else -> 0 }
            if (mine == 0) score -= when (theirs) { 2 -> 2; 3 -> 8; else -> 0 }
        }
        return score
    }

    private fun minimax(b: IntArray, depth: Int, toMove: Int, me: Int, alpha0: Int, beta0: Int): Int {
        if (findWin(b, 1 - toMove) != null) return if (1 - toMove == me) 100000 + depth else -100000 - depth
        if (depth == 0 || b.none { it < 0 }) return evaluate(b, me)
        var alpha = alpha0; var beta = beta0
        for (col in listOf(3, 2, 4, 1, 5, 0, 6)) {
            val row = landingRow(b, col) ?: continue
            b[row * COLS + col] = toMove
            val v = minimax(b, depth - 1, 1 - toMove, me, alpha, beta)
            b[row * COLS + col] = -1
            if (toMove == me) alpha = maxOf(alpha, v) else beta = minOf(beta, v)
            if (alpha >= beta) break
        }
        return if (toMove == me) alpha else beta
    }

    private fun bestMove(b: IntArray, me: Int): Int {
        var best = 3; var bestV = Int.MIN_VALUE
        for (col in listOf(3, 2, 4, 1, 5, 0, 6)) {
            val row = landingRow(b, col) ?: continue
            b[row * COLS + col] = me
            val v = minimax(b, CPU_DEPTH - 1, 1 - me, me, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
            b[row * COLS + col] = -1
            if (v > bestV) { bestV = v; best = col }
        }
        return best
    }

    override fun overTitle() = if (draw) "DRAW!" else "${seatName(turn)} WINS!"

    // ---------- drawing ----------
    override fun drawGame(c: Canvas) {
        fill.color = 0xFF0D1B2A.toInt(); c.drawRect(X(0f), Y(0f), X(16f), Y(9f), fill)
        fill.color = 0xFF1565C0.toInt()
        c.drawRoundRect(X(LEFT - 0.2f), Y(TOP - 0.2f), X(LEFT + COLS * CELL + 0.2f), Y(TOP + ROWS * CELL + 0.2f), 0.3f * s, 0.3f * s, fill)
        for (r in 0 until ROWS) for (col in 0 until COLS) {
            val v = board[r * COLS + col]
            fill.color = if (v < 0) 0xFF0D1B2A.toInt() else seatColor(v)
            c.drawCircle(X(LEFT + col * CELL + CELL / 2), Y(TOP + r * CELL + CELL / 2), CELL * 0.4f * s, fill)
        }
        winLine?.forEach { i ->
            fill.color = 0xFFFFFFFF.toInt()
            c.drawCircle(X(LEFT + (i % COLS) * CELL + CELL / 2), Y(TOP + (i / COLS) * CELL + CELL / 2), CELL * 0.14f * s, fill)
        }
        if (state == State.PLAY || state == State.PAUSED) {
            val col = if (dropCol >= 0) dropCol else cursor
            val y = if (dropCol >= 0) TOP + dropY * CELL + CELL / 2 else TOP - 0.7f
            fill.color = seatColor(turn)
            c.drawCircle(X(LEFT + col * CELL + CELL / 2), Y(y), CELL * 0.4f * s, fill)
            text.textSize = 0.4f * s; text.color = seatColor(turn)
            c.drawText(if (thinking) "${seatName(turn)} is thinking…" else "${seatName(turn)}'s turn", X(8f), Y(0.6f), text)
            text.color = 0xFFCFD8DC.toInt()
        }
    }
}
