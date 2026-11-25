package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Path
import kotlin.random.Random

/**
 * Gem Merge: slide every gem on the 4 × 4 board with the D-pad. Two matching gems that slide together
 * join into the next, bigger gem. Make the Crown Gem to win; the game ends when the board is full and
 * nothing can move. Best score is remembered.
 */
class GemMergeActivity : GameActivity() { override fun createGame() = GemMergeView(this) }

class GemMergeView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val N = 4
        const val CELL = 1.8f; const val BOARD_X = (W - N * CELL) / 2; const val BOARD_Y = 1.3f
        const val CROWN = 11
        val GEM_NAMES = listOf("", "Pebble", "Quartz", "Amber", "Jade", "Topaz", "Opal", "Sapphire", "Emerald", "Ruby", "Diamond", "Crown Gem")
        val GEM_COLORS = intArrayOf(0, 0xFF9E9E9E.toInt(), 0xFFE0E0E0.toInt(), 0xFFFFB300.toInt(), 0xFF00A86B.toInt(), 0xFFFFC87C.toInt(),
            0xFFB3E5FC.toInt(), 0xFF1E5BD6.toInt(), 0xFF2ECC71.toInt(), 0xFFE0115F.toInt(), 0xFFE1F5FE.toInt(), 0xFFFFD700.toInt())
    }
    override val maxPlayers = 1
    override val gameName = "Gem Merge"

    private val board = IntArray(N * N)          // gem level per cell, 0 = empty
    private val popT = FloatArray(N * N)         // little grow animation for new/merged gems
    private var score = 0
    private var won = false; private var wonT = 0f

    override fun menuLines() = listOf("Slide the gems with the D-pad  •  two matching gems join into a bigger one",
        "Make the Crown Gem!")
    override fun pickerNames() = emptyList<String>()   // nothing to colour in this one

    override fun startGame() { board.fill(0); score = 0; won = false; spawn(); spawn() }

    private fun spawn() {
        val empty = board.indices.filter { board[it] == 0 }
        if (empty.isEmpty()) return
        val i = empty[Random.nextInt(empty.size)]
        board[i] = if (Random.nextFloat() < 0.9f) 1 else 2; popT[i] = 0.15f
    }

    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY) return
        var moved = false; var anyMerge = false
        // walk each line in the slide direction, compacting and merging once per gem
        for (line in 0 until N) {
            val cells = (0 until N).map { k ->
                when (d) {
                    Dir.LEFT -> line * N + k; Dir.RIGHT -> line * N + (N - 1 - k)
                    Dir.UP -> k * N + line; Dir.DOWN -> (N - 1 - k) * N + line
                }
            }
            val gems = cells.map { board[it] }.filter { it > 0 }.toMutableList()
            val out = mutableListOf<Int>(); val merged = mutableListOf<Boolean>()
            var i = 0
            while (i < gems.size) {
                if (i + 1 < gems.size && gems[i] == gems[i + 1]) {
                    val lvl = gems[i] + 1
                    out.add(lvl); merged.add(true); score += 1 shl lvl; anyMerge = true
                    if (lvl >= CROWN && !won) { won = true; wonT = 2.5f }
                    i += 2
                } else { out.add(gems[i]); merged.add(false); i++ }
            }
            cells.forEachIndexed { k, cell ->
                val v = out.getOrElse(k) { 0 }
                if (board[cell] != v) moved = true
                board[cell] = v
                if (merged.getOrElse(k) { false }) popT[cell] = 0.15f
            }
        }
        if (!moved) return
        if (anyMerge) hit() else beep()
        spawn()
        if (!canMove()) { record(score); gameOver() }
    }

    private fun canMove(): Boolean {
        if (board.any { it == 0 }) return true
        for (r in 0 until N) for (c in 0 until N) {
            val v = board[r * N + c]
            if (c + 1 < N && board[r * N + c + 1] == v) return true
            if (r + 1 < N && board[(r + 1) * N + c] == v) return true
        }
        return false
    }

    override fun step(dt: Float) {
        for (i in popT.indices) if (popT[i] > 0) popT[i] -= dt
        if (wonT > 0) wonT -= dt
    }

    override fun overTitle() = if (won) "CROWNED!" else "NO MORE MOVES"
    override fun overLines() = listOf("Score $score  •  Best $best  •  Biggest gem: ${GEM_NAMES[board.maxOrNull() ?: 0]}")

    override fun drawGame(c: Canvas) {
        fill.color = 0xFF1A1A2E.toInt()
        c.drawRect(X(0f), Y(0f), X(W), Y(H), fill)
        fill.color = 0xFF2E2E4A.toInt()
        c.drawRoundRect(X(BOARD_X - 0.15f), Y(BOARD_Y - 0.15f), X(BOARD_X + N * CELL + 0.15f), Y(BOARD_Y + N * CELL + 0.15f), 0.2f * s, 0.2f * s, fill)
        for (r in 0 until N) for (col in 0 until N) {
            val i = r * N + col
            val cx = BOARD_X + col * CELL + CELL / 2; val cy = BOARD_Y + r * CELL + CELL / 2
            fill.color = 0xFF3A3A5C.toInt()
            c.drawRoundRect(X(cx - CELL / 2 + 0.08f), Y(cy - CELL / 2 + 0.08f), X(cx + CELL / 2 - 0.08f), Y(cy + CELL / 2 - 0.08f), 0.15f * s, 0.15f * s, fill)
            val lvl = board[i]
            if (lvl > 0) drawGem(c, cx, cy, lvl, if (popT[i] > 0) 1.15f else 1f)
        }
        text.textSize = 0.4f * s
        c.drawText("Score $score    Best $best", X(W / 2), Y(0.8f), text)
        // the gem ladder down the right side, so you know what comes next
        text.textSize = 0.26f * s; text.textAlign = android.graphics.Paint.Align.LEFT
        for (l in 1..CROWN) {
            val y = 1.2f + (l - 1) * 0.65f
            drawGem(c, 13.2f, y, l, 0.3f)
            c.drawText(GEM_NAMES[l], X(13.6f), Y(y + 0.1f), text)
        }
        text.textAlign = android.graphics.Paint.Align.CENTER
        if (wonT > 0) { title.textSize = 1f * s; c.drawText("CROWN GEM!", X(W / 2), Y(H / 2), title) }
    }

    /** A cut-gem shape: crown on top, point at the bottom, in the gem's colour with a highlight. */
    private fun drawGem(c: Canvas, cx: Float, cy: Float, lvl: Int, scale: Float) {
        val r = 0.62f * scale
        val p = Path().apply {
            moveTo(X(cx - r * 0.55f), Y(cy - r * 0.6f)); lineTo(X(cx + r * 0.55f), Y(cy - r * 0.6f))
            lineTo(X(cx + r), Y(cy - r * 0.1f)); lineTo(X(cx), Y(cy + r * 0.9f)); lineTo(X(cx - r), Y(cy - r * 0.1f)); close()
        }
        fill.color = GEM_COLORS[lvl.coerceAtMost(CROWN)]
        c.drawPath(p, fill)
        fill.color = 0x55FFFFFF
        c.drawPath(Path().apply {
            moveTo(X(cx - r * 0.55f), Y(cy - r * 0.6f)); lineTo(X(cx), Y(cy - r * 0.6f)); lineTo(X(cx - r * 0.3f), Y(cy - r * 0.1f)); lineTo(X(cx - r), Y(cy - r * 0.1f)); close()
        }, fill)
        if (scale > 0.5f) {
            text.textSize = 0.32f * s; text.color = 0xFF111111.toInt()
            c.drawText("$lvl", X(cx), Y(cy + 0.05f), text); text.color = 0xFFCFD8DC.toInt()
        }
    }
}
