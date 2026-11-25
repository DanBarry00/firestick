package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Chess with the full rules: castling, en passant, check, checkmate, stalemate, the 50-move rule and
 * bare-kings draws. Pawns that reach the end become queens. D-pad moves the cursor; A picks a piece,
 * then A where it goes. Pass the controller, or play the computer.
 */
class ChessActivity : GameActivity() { override fun createGame() = ChessView(this) }

/** Board position. Squares are row * 8 + col with row 0 at the top (black's side).
 *  Pieces: 1 pawn, 2 knight, 3 bishop, 4 rook, 5 queen, 6 king; positive = white (seat 0), negative = black. */
class ChessPos(val b: IntArray, val side: Int, val castle: Int, val ep: Int, val halfmoves: Int) {
    data class Move(val from: Int, val to: Int, val promo: Int = 0)

    companion object {
        const val P = 1; const val N = 2; const val B = 3; const val R = 4; const val Q = 5; const val K = 6
        private val KNIGHT = listOf(-2 to -1, -2 to 1, -1 to -2, -1 to 2, 1 to -2, 1 to 2, 2 to -1, 2 to 1)
        private val KING = listOf(-1 to -1, -1 to 0, -1 to 1, 0 to -1, 0 to 1, 1 to -1, 1 to 0, 1 to 1)
        private val DIAG = listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
        private val ORTHO = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)

        fun start(): ChessPos {
            val back = intArrayOf(R, N, B, Q, K, B, N, R)
            val b = IntArray(64)
            for (c in 0 until 8) { b[c] = -back[c]; b[8 + c] = -P; b[48 + c] = P; b[56 + c] = back[c] }
            return ChessPos(b, 0, 15, -1, 0)
        }
    }

    private fun sideOf(v: Int) = if (v > 0) 0 else if (v < 0) 1 else -1
    private fun sq(r: Int, c: Int) = if (r in 0..7 && c in 0..7) r * 8 + c else -1

    /** Is [square] attacked by [by]? */
    fun attacked(square: Int, by: Int): Boolean {
        val r = square / 8; val c = square % 8; val sign = if (by == 0) 1 else -1
        val pawnRow = if (by == 0) r + 1 else r - 1   // white pawns attack upwards, so they sit below
        for (dc in listOf(-1, 1)) { val s = sq(pawnRow, c + dc); if (s >= 0 && b[s] == sign * P) return true }
        for ((dr, dc) in KNIGHT) { val s = sq(r + dr, c + dc); if (s >= 0 && b[s] == sign * N) return true }
        for ((dr, dc) in KING) { val s = sq(r + dr, c + dc); if (s >= 0 && b[s] == sign * K) return true }
        for ((dirs, kinds) in listOf(DIAG to setOf(B, Q), ORTHO to setOf(R, Q))) for ((dr, dc) in dirs) {
            var rr = r + dr; var cc = c + dc
            while (rr in 0..7 && cc in 0..7) {
                val v = b[rr * 8 + cc]
                if (v != 0) { if (sideOf(v) == by && abs(v) in kinds) return true; break }
                rr += dr; cc += dc
            }
        }
        return false
    }

    fun kingSquare(who: Int) = b.indexOfFirst { it == (if (who == 0) K else -K) }
    fun inCheck(who: Int = side) = kingSquare(who).let { it >= 0 && attacked(it, 1 - who) }

    private fun pseudo(): List<Move> {
        val out = ArrayList<Move>(48)
        val sign = if (side == 0) 1 else -1
        for (from in 0 until 64) {
            val v = b[from]; if (sideOf(v) != side) continue
            val r = from / 8; val c = from % 8
            fun add(to: Int) { if (to >= 0 && sideOf(b[to]) != side) out.add(Move(from, to)) }
            when (abs(v)) {
                P -> {
                    val dir = -sign; val last = if (side == 0) 0 else 7
                    fun pawnTo(to: Int) { if (to / 8 == last) out.add(Move(from, to, Q)) else out.add(Move(from, to)) }
                    val one = sq(r + dir, c)
                    if (one >= 0 && b[one] == 0) {
                        pawnTo(one)
                        val two = sq(r + 2 * dir, c)
                        if (r == (if (side == 0) 6 else 1) && b[two] == 0) out.add(Move(from, two))
                    }
                    for (dc in listOf(-1, 1)) {
                        val t = sq(r + dir, c + dc)
                        if (t >= 0 && (sideOf(b[t]) == 1 - side || t == ep)) pawnTo(t)
                    }
                }
                N -> for ((dr, dc) in KNIGHT) add(sq(r + dr, c + dc))
                K -> {
                    for ((dr, dc) in KING) add(sq(r + dr, c + dc))
                    val home = if (side == 0) 60 else 4
                    if (from == home && !attacked(home, 1 - side)) {
                        val (kBit, qBit) = if (side == 0) 1 to 2 else 4 to 8
                        if (castle and kBit != 0 && b[home + 1] == 0 && b[home + 2] == 0 && b[home + 3] == sign * R &&
                            !attacked(home + 1, 1 - side) && !attacked(home + 2, 1 - side)) out.add(Move(from, home + 2))
                        if (castle and qBit != 0 && b[home - 1] == 0 && b[home - 2] == 0 && b[home - 3] == 0 && b[home - 4] == sign * R &&
                            !attacked(home - 1, 1 - side) && !attacked(home - 2, 1 - side)) out.add(Move(from, home - 2))
                    }
                }
                else -> {
                    val dirs = when (abs(v)) { B -> DIAG; R -> ORTHO; else -> DIAG + ORTHO }
                    for ((dr, dc) in dirs) {
                        var rr = r + dr; var cc = c + dc
                        while (rr in 0..7 && cc in 0..7) {
                            val t = rr * 8 + cc
                            if (b[t] == 0) out.add(Move(from, t)) else { if (sideOf(b[t]) != side) out.add(Move(from, t)); break }
                            rr += dr; cc += dc
                        }
                    }
                }
            }
        }
        return out
    }

    fun play(m: Move): ChessPos {
        val n = b.copyOf()
        val piece = n[m.from]; val captured = n[m.to]
        n[m.to] = if (m.promo != 0) (if (piece > 0) m.promo else -m.promo) else piece
        n[m.from] = 0
        if (abs(piece) == P && m.to == ep) n[m.to + (if (piece > 0) 8 else -8)] = 0          // en passant
        if (abs(piece) == K && abs(m.to - m.from) == 2) {                                     // castling: move the rook
            if (m.to > m.from) { n[m.from + 1] = n[m.from + 3]; n[m.from + 3] = 0 } else { n[m.from - 1] = n[m.from - 4]; n[m.from - 4] = 0 }
        }
        var cr = castle
        fun touch(s: Int) { cr = cr and when (s) { 60 -> 3.inv(); 63 -> 1.inv(); 56 -> 2.inv(); 4 -> 12.inv(); 7 -> 4.inv(); 0 -> 8.inv(); else -> -1 } }
        touch(m.from); touch(m.to)
        val newEp = if (abs(piece) == P && abs(m.to - m.from) == 16) (m.from + m.to) / 2 else -1
        val hm = if (abs(piece) == P || captured != 0) 0 else halfmoves + 1
        return ChessPos(n, 1 - side, cr, newEp, hm)
    }

    fun legal(): List<Move> = pseudo().filter { !play(it).inCheck(side) }

    /** Only kings (or king + one minor piece) left: nobody can mate. */
    fun bareKings() = b.filter { it != 0 && abs(it) != K }.let { rest -> rest.isEmpty() || (rest.size == 1 && abs(rest[0]) in listOf(N, B)) }
}

class ChessView(act: Activity) : ArcadeView(act, 16f, 9f) {
    companion object {
        const val LEFT = 4f; const val TOP = 0.5f
        const val CPU_DEPTH = 3
        val VALUE = intArrayOf(0, 100, 320, 330, 500, 900, 0)
        val GLYPH = arrayOf("", "♟", "♞", "♝", "♜", "♛", "♚")
    }
    override val gameName = "Chess"
    override val seatRange = 2..2
    override val allowComputers = true

    private var pos = ChessPos.start()
    private var legal = pos.legal()
    private var cx = 4; private var cy = 6; private var selected = -1
    private var lastMove: ChessPos.Move? = null
    private var result = ""
    @Volatile private var thinking = false
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; color = 0xFF000000.toInt() }

    override fun menuLines() = listOf("Full rules: castling, en passant, checkmate  •  pawns promote to queens",
        "D-pad moves  •  A picks a piece, then A again where it should go")

    override fun startGame() { pos = ChessPos.start(); legal = pos.legal(); selected = -1; lastMove = null; result = ""; cx = 4; cy = 6 }

    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY || isComputer(pos.side)) return
        cx = (cx + d.dx).coerceIn(0, 7); cy = (cy + d.dy).coerceIn(0, 7)
    }

    override fun onAction(player: Int) {
        if (isComputer(pos.side)) return
        val sq = cy * 8 + cx
        val v = pos.b[sq]
        if (v != 0 && (v > 0) == (pos.side == 0)) {
            if (legal.any { it.from == sq }) { selected = sq; beep() } else lose()
            return
        }
        val m = legal.firstOrNull { it.from == selected && it.to == sq } ?: return
        makeMove(m)
    }

    private fun makeMove(m: ChessPos.Move) {
        pos = pos.play(m); lastMove = m; selected = -1; hit()
        legal = pos.legal()
        result = when {
            legal.isEmpty() && pos.inCheck() -> "CHECKMATE! ${seatName(1 - pos.side)} WINS"
            legal.isEmpty() -> "STALEMATE: DRAW"
            pos.halfmoves >= 100 -> "DRAW (50 MOVES)"
            pos.bareKings() -> "DRAW (NOT ENOUGH PIECES)"
            else -> ""
        }
        if (result.isNotEmpty()) gameOver()
    }

    // ---------- computer: alpha-beta on material + a little centre/advancement bonus ----------
    private fun evaluate(p: ChessPos, me: Int): Int {
        var v = 0
        for (s in 0 until 64) {
            val x = p.b[s]; if (x == 0) continue
            val r = s / 8; val c = s % 8
            var w = VALUE[abs(x)]
            if (abs(x) in 1..3) w += (3 - abs(3.5f - c).toInt()) * 4 + (3 - abs(3.5f - r).toInt()) * 4
            if (abs(x) == 1) w += (if (x > 0) 6 - r else r - 1) * 6
            v += if ((x > 0) == (me == 0)) w else -w
        }
        return v
    }

    private fun search(p: ChessPos, depth: Int, me: Int, a0: Int, b0: Int): Int {
        val moves = p.legal()
        if (moves.isEmpty()) return if (p.inCheck()) (if (p.side == me) -100000 - depth else 100000 + depth) else 0
        if (depth == 0) return evaluate(p, me)
        var alpha = a0; var beta = b0
        for (m in moves.sortedByDescending { abs(p.b[it.to]) }) {   // captures first
            val v = search(p.play(m), depth - 1, me, alpha, beta)
            if (p.side == me) alpha = maxOf(alpha, v) else beta = minOf(beta, v)
            if (alpha >= beta) break
        }
        return if (p.side == me) alpha else beta
    }

    override fun step(dt: Float) {
        if (!isComputer(pos.side) || thinking) return
        thinking = true
        val p = pos; val me = p.side
        thread {
            val best = p.legal().shuffled().maxByOrNull { search(p.play(it), CPU_DEPTH - 1, me, -1_000_000, 1_000_000) }
            post { thinking = false; if (state == State.PLAY && pos === p && best != null) makeMove(best) }
        }
    }

    override fun overTitle() = result

    override fun drawGame(c: Canvas) {
        val targets = if (selected >= 0) legal.filter { it.from == selected }.map { it.to }.toSet() else emptySet()
        val checkSq = if (pos.inCheck()) pos.kingSquare(pos.side) else -1
        woodBoard(c, LEFT, TOP) { sq ->
            val light = (sq / 8 + sq % 8) % 2 == 0
            when {
                sq == selected -> 0xFF5E9E4A.toInt()
                sq == checkSq -> 0xFFE57373.toInt()
                lastMove?.let { sq == it.from || sq == it.to } == true -> if (light) 0xFFF6F08A.toInt() else 0xFFBACA44.toInt()
                else -> null
            }
        }
        for (r in 0 until 8) for (col in 0 until 8) {
            val sq = r * 8 + col
            if (sq in targets) { fill.color = 0x66000000; c.drawCircle(X(LEFT + col + 0.5f), Y(TOP + r + 0.5f), (if (pos.b[sq] != 0) 0.45f else 0.15f) * s, fill) }
            val v = pos.b[sq]
            if (v != 0) {
                big.textSize = 0.85f * s; outline.textSize = 0.85f * s; outline.strokeWidth = 0.05f * s
                big.color = 0x55000000   // drop shadow
                c.drawText(GLYPH[abs(v)], X(LEFT + col + 0.54f), Y(TOP + r + 0.86f), big)
                val pc = seatColor(if (v > 0) 0 else 1)
                big.shader = android.graphics.LinearGradient(0f, Y(TOP + r + 0.1f), 0f, Y(TOP + r + 0.85f), GameStyle.lighten(pc, 0.4f), GameStyle.darken(pc, 0.25f), android.graphics.Shader.TileMode.CLAMP)
                big.color = 0xFFFFFFFF.toInt()
                c.drawText(GLYPH[abs(v)], X(LEFT + col + 0.5f), Y(TOP + r + 0.8f), big)
                big.shader = null
                outline.color = GameStyle.darken(pc, 0.7f)
                c.drawText(GLYPH[abs(v)], X(LEFT + col + 0.5f), Y(TOP + r + 0.8f), outline)
            }
        }
        big.color = 0xFFFFFFFF.toInt()
        if (state == State.PLAY && !isComputer(pos.side)) {
            cursorBox(c, X(LEFT + cx), Y(TOP + cy), X(LEFT + cx + 1), Y(TOP + cy + 1), seatColor(pos.side))
        }
        text.textSize = 0.4f * s
        for (side in 0..1) { text.color = seatColor(side); c.drawText(seatName(side), X(2f), Y(if (side == 1) 1.5f else 7.5f), text) }
        if (state == State.PLAY) {
            text.color = seatColor(pos.side)
            c.drawText(when { thinking -> "Thinking…"; pos.inCheck() -> "Check!"; else -> "To move" }, X(2f), Y(if (pos.side == 1) 2.1f else 8.1f), text)
        }
        text.color = 0xFFCFD8DC.toInt()
    }
}
