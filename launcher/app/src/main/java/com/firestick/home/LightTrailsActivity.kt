package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import kotlin.random.Random

/**
 * Light Trails: every rider leaves a glowing wall behind them. Hit any wall (or the edge) and you're out;
 * last rider moving wins the round, first to 3 rounds wins. 1 human -> plays a computer rider.
 */
class LightTrailsActivity : GameActivity() { override fun createGame() = LightTrailsView(this) }

class LightTrailsView(act: Activity) : ArcadeView(act, COLS.toFloat(), ROWS.toFloat()) {
    companion object {
        const val COLS = 48; const val ROWS = 27
        const val MOVES_PER_SEC = 11f
        const val ROUNDS_TO_WIN = 3
        const val ROUND_PAUSE = 1.5f
    }
    override val maxPlayers = 4
    override val gameName = "Light Trails"

    private class Rider(val slot: Int, var x: Int, var y: Int, var dir: Dir, val cpu: Boolean) {
        var alive = true
        val turns = ArrayDeque<Dir>()
    }

    private val grid = IntArray(COLS * ROWS) { -1 }       // which rider's trail is in each cell
    private var riders = listOf<Rider>()
    private val wins = IntArray(4)
    private var stepTimer = 0f
    private var roundOverT = 0f
    private var roundWinner: Int? = null
    private var matchWinner: Int? = null

    private val slots get() = maxOf(2, humans)

    override fun menuLines() = listOf(
        if (humans == 1) "You vs the computer: trap it with your trail" else "$humans players: trap each other with your trails",
        "Don't hit any wall  •  first to $ROUNDS_TO_WIN rounds wins")

    override fun startGame() { wins.fill(0); matchWinner = null; newRound() }

    private fun newRound() {
        grid.fill(-1)
        // different rows, so nobody starts head-on into someone else's trail
        val starts = listOf(Triple(6, ROWS / 2 - 5, Dir.RIGHT), Triple(COLS - 7, ROWS / 2 + 5, Dir.LEFT),
            Triple(COLS / 2, 4, Dir.DOWN), Triple(COLS / 2, ROWS - 5, Dir.UP))
        riders = List(slots) { i -> starts[i].let { (x, y, d) -> Rider(i, x, y, d, cpu = i >= humans) } }
        riders.forEach { grid[it.y * COLS + it.x] = it.slot }
        stepTimer = 0f; roundOverT = 0f; roundWinner = null
    }

    override fun onDirection(player: Int, d: Dir) {
        val r = riders.getOrNull(player) ?: return
        if (r.cpu || state != State.PLAY) return
        val last = r.turns.lastOrNull() ?: r.dir
        if (d != last && d != last.opposite() && r.turns.size < 2) r.turns.addLast(d)
    }

    private fun free(x: Int, y: Int) = x in 0 until COLS && y in 0 until ROWS && grid[y * COLS + x] < 0

    /** How far a rider could go straight in [d] from (x, y): the computer prefers open space. */
    private fun room(x: Int, y: Int, d: Dir): Int {
        var n = 0; var cx = x + d.dx; var cy = y + d.dy
        while (n < 30 && free(cx, cy)) { n++; cx += d.dx; cy += d.dy }
        return n
    }

    private fun think(r: Rider) {
        val options = Dir.values().filter { it != r.dir.opposite() }
        val ahead = room(r.x, r.y, r.dir)
        if (ahead > 4 && Random.nextFloat() > 0.04f) return
        r.dir = options.maxByOrNull { room(r.x, r.y, it) + Random.nextFloat() } ?: r.dir
    }

    override fun step(dt: Float) {
        if (roundOverT > 0) {
            roundOverT -= dt
            if (roundOverT <= 0) { if (matchWinner != null) gameOver() else newRound() }
            return
        }
        stepTimer += dt
        val t = 1f / MOVES_PER_SEC
        while (stepTimer >= t && roundOverT <= 0) { stepTimer -= t; move() }
    }

    private fun move() {
        val live = riders.filter { it.alive }
        live.forEach { r -> if (r.cpu) think(r) else r.turns.removeFirstOrNull()?.let { r.dir = it } }
        val next = live.associateWith { (it.x + it.dir.dx) to (it.y + it.dir.dy) }
        val crashed = live.filter { r ->
            val (nx, ny) = next.getValue(r)
            !free(nx, ny) || live.any { o -> o !== r && next[o] == next[r] }   // head-on into the same cell
        }
        crashed.forEach { it.alive = false }
        if (crashed.isNotEmpty()) lose()
        for (r in live) if (r.alive) { val (nx, ny) = next.getValue(r); r.x = nx; r.y = ny; grid[ny * COLS + nx] = r.slot }

        val still = riders.filter { it.alive }
        if (still.size <= 1) {
            roundWinner = still.firstOrNull()?.slot
            roundWinner?.let { w -> wins[w]++; hit(); if (wins[w] >= ROUNDS_TO_WIN) matchWinner = w }
            roundOverT = ROUND_PAUSE
        }
    }

    private fun name(slot: Int) = when {
        slot >= humans -> "COMPUTER"
        humans == 1 -> "YOU"
        else -> "PLAYER ${slot + 1}"
    }

    override fun overTitle() = matchWinner?.let { if (name(it) == "YOU") "YOU WIN!" else "${name(it)} WINS!" } ?: "GAME OVER"
    override fun overLines() = listOf(riders.joinToString("   ") { "${name(it.slot)}: ${wins[it.slot]}" })

    override fun drawGame(c: Canvas) {
        gradientRect(c, X(0f), Y(0f), X(COLS.toFloat()), Y(ROWS.toFloat()), 0xFF0B1022.toInt(), 0xFF05070F.toInt())
        fill.color = 0xFF16213A.toInt()   // faint grid
        for (x in 0..COLS step 4) c.drawRect(X(x - 0.03f), Y(0f), X(x + 0.03f), Y(ROWS.toFloat()), fill)
        for (y in 0..ROWS step 4) c.drawRect(X(0f), Y(y - 0.03f), X(COLS.toFloat()), Y(y + 0.03f), fill)
        for (y in 0 until ROWS) for (x in 0 until COLS) {
            val owner = grid[y * COLS + x]
            if (owner < 0) continue
            val dead = riders.getOrNull(owner)?.alive == false
            fill.color = (slotColor(owner) and 0x00FFFFFF) or (if (dead) 0x18000000 else 0x40000000)   // neon glow
            c.drawRoundRect(X(x - 0.2f), Y(y - 0.2f), X(x + 1.2f), Y(y + 1.2f), 0.4f * s, 0.4f * s, fill)
            fill.color = if (dead) (slotColor(owner) and 0x00FFFFFF) or 0x55000000 else GameStyle.lighten(slotColor(owner), 0.25f)
            c.drawRoundRect(X(x + 0.12f), Y(y + 0.12f), X(x + 0.88f), Y(y + 0.88f), 0.15f * s, 0.15f * s, fill)
        }
        for (r in riders) if (r.alive) {   // bright heads
            fill.color = (slotColor(r.slot) and 0x00FFFFFF) or 0x55000000
            c.drawCircle(X(r.x + 0.5f), Y(r.y + 0.5f), 1.0f * s, fill)
            fill.color = 0xFFFFFFFF.toInt()
            c.drawCircle(X(r.x + 0.5f), Y(r.y + 0.5f), 0.55f * s, fill)
            glossyCircle(c, X(r.x + 0.5f), Y(r.y + 0.5f), 0.42f * s, slotColor(r.slot))
        }
        if (state != State.MENU) {
            text.textSize = 0.8f * s
            riders.forEachIndexed { i, r ->
                text.color = slotColor(r.slot)
                c.drawText("${name(r.slot)}  ${wins[r.slot]}", X((i + 0.5f) * COLS / riders.size), Y(1.4f), text)
            }
            text.color = 0xFFCFD8DC.toInt()
            if (roundOverT > 0 && matchWinner == null) {
                title.textSize = 2f * s
                c.drawText(roundWinner?.let { "${name(it)} takes the round" } ?: "Crash! No one", X(COLS / 2f), Y(ROWS / 2f), title)
            }
        }
    }
}
