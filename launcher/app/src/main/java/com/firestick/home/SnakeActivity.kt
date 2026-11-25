package com.firestick.home

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import kotlin.random.Random

/**
 * Snake. One snake per controller (up to 4); with one controller or just the remote it's solo.
 *   Solo: eat apples, don't hit the walls or yourself. Best score is remembered.
 *   2+ players: hitting a wall, yourself or another snake knocks you out. Last snake moving wins.
 * Start screen: Left/Right picks your colour. A = start, Start = pause, B = back.
 */
class SnakeActivity : GameActivity() {
    override fun createGame() = SnakeView(this)
}

class SnakeView(act: Activity) : GameView(act, COLS.toFloat(), ROWS.toFloat()) {
    companion object {
        const val COLS = 32; const val ROWS = 18
        const val START_SPEED = 7f      // moves per second
        const val SPEED_PER_APPLE = 0.25f
        const val MAX_SPEED = 16f
        const val START_LENGTH = 4
    }

    override val maxPlayers = 4

    private class Snake(val player: Int) {
        val body = ArrayDeque<Pair<Int, Int>>()   // head first
        var dir = Dir.RIGHT
        val turns = ArrayDeque<Dir>()             // queued turns (so quick double-taps aren't lost)
        var alive = true
        var grow = 0
        var score = 0
    }

    private enum class State { MENU, PLAY, PAUSED, OVER }
    private var state = State.MENU
    private var snakes = listOf<Snake>()
    private val apples = mutableListOf<Pair<Int, Int>>()
    private var speed = START_SPEED
    private var stepTimer = 0f
    private var winner: Int? = null

    private val prefs = act.getSharedPreferences("games", Context.MODE_PRIVATE)
    private var best: Int
        get() = prefs.getInt("snakeBest", 0)
        set(v) { prefs.edit().putInt("snakeBest", v).apply() }

    override fun inMenu() = state == State.MENU

    // ---------- input ----------
    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY) return
        val sn = snakes.getOrNull(player) ?: return
        val last = sn.turns.lastOrNull() ?: sn.dir
        if (d != last && d != last.opposite() && sn.turns.size < 2) sn.turns.addLast(d)
    }

    override fun onConfirm(player: Int) {
        when (state) {
            State.MENU, State.OVER -> newGame()
            State.PAUSED -> state = State.PLAY
            else -> {}
        }
    }

    override fun onPauseKey() { state = when (state) { State.PLAY -> State.PAUSED; State.PAUSED -> State.PLAY; else -> state } }
    override fun onPauseKeyIfPlaying() { if (state == State.PLAY) state = State.PAUSED }
    override fun onBackKey() {
        when (state) {
            State.MENU -> act.finish()
            State.PLAY -> state = State.PAUSED
            else -> state = State.MENU
        }
    }

    // ---------- game ----------
    private fun newGame() {
        val n = humans
        snakes = List(n) { i ->
            Snake(i).apply {
                // one row each, spread down the board; even players start on the left heading right, odd on the right heading left
                val y = ROWS * (i + 1) / (n + 1)
                dir = if (i % 2 == 0) Dir.RIGHT else Dir.LEFT
                val startX = if (i % 2 == 0) 4 + START_LENGTH else COLS - 5 - START_LENGTH
                for (k in 0 until START_LENGTH) body.addLast((startX - dir.dx * k) to y)
            }
        }
        apples.clear()
        repeat(n) { placeApple() }
        speed = START_SPEED; stepTimer = 0f; winner = null
        state = State.PLAY
    }

    private fun occupied(c: Pair<Int, Int>) = snakes.any { s -> s.alive && c in s.body } || c in apples

    private fun placeApple() {
        repeat(500) {
            val c = Random.nextInt(1, COLS - 1) to Random.nextInt(1, ROWS - 1)
            if (!occupied(c)) { apples.add(c); return }
        }
    }

    override fun update(dt: Float) {
        if (state != State.PLAY) return
        stepTimer += dt
        val stepTime = 1f / speed
        while (stepTimer >= stepTime && state == State.PLAY) { stepTimer -= stepTime; step() }
    }

    private fun step() {
        val live = snakes.filter { it.alive }
        // 1. everyone turns and works out their next head position
        val next = live.associateWith { sn ->
            sn.turns.removeFirstOrNull()?.let { sn.dir = it }
            val (hx, hy) = sn.body.first()
            (hx + sn.dir.dx) to (hy + sn.dir.dy)
        }
        // 2. move (tails leave first, so following a tail is safe)
        for (sn in live) {
            sn.body.addFirst(next.getValue(sn))
            if (sn.grow > 0) sn.grow-- else sn.body.removeLast()
        }
        // 3. crashes: walls, any body (own body minus own head), head-to-head
        val dead = live.filter { sn ->
            val h = sn.body.first()
            h.first !in 0 until COLS || h.second !in 0 until ROWS ||
                live.any { o -> if (o === sn) sn.body.drop(1).contains(h) else o.body.contains(h) }
        }
        dead.forEach { it.alive = false }
        if (dead.isNotEmpty()) lose()
        // 4. apples
        for (sn in live.filter { it.alive }) {
            val h = sn.body.first()
            if (apples.remove(h)) {
                sn.grow += 2; sn.score++
                speed = (speed + SPEED_PER_APPLE).coerceAtMost(MAX_SPEED)
                placeApple(); hit()
            }
        }
        // 5. round over?
        val alive = snakes.filter { it.alive }
        if (snakes.size == 1 && alive.isEmpty()) {
            if (snakes[0].score > best) best = snakes[0].score
            state = State.OVER
        } else if (snakes.size > 1 && alive.size <= 1) {
            winner = alive.firstOrNull()?.player
            state = State.OVER
        }
    }

    // ---------- drawing ----------
    override fun drawWorld(c: Canvas) {
        // board: checkerboard of two dark greens
        for (x in 0 until COLS) for (y in 0 until ROWS) {
            fill.color = if ((x + y) % 2 == 0) 0xFF1B2A1E.toInt() else 0xFF203324.toInt()
            c.drawRect(X(x.toFloat()), Y(y.toFloat()), X(x + 1f), Y(y + 1f), fill)
        }
        // apples
        for ((ax, ay) in apples) {
            fill.color = 0xFFE53935.toInt()
            c.drawCircle(X(ax + 0.5f), Y(ay + 0.55f), 0.38f * s, fill)
            fill.color = 0xFF66BB6A.toInt()
            c.drawOval(X(ax + 0.5f), Y(ay + 0.05f), X(ax + 0.85f), Y(ay + 0.3f), fill)
        }
        // snakes
        for (sn in snakes) {
            val col = color(sn.player)
            sn.body.forEachIndexed { i, (x, y) ->
                fill.color = if (sn.alive) col else (col and 0x00FFFFFF) or 0x66000000
                val inset = if (i == 0) 0.04f else 0.1f
                c.drawRoundRect(X(x + inset), Y(y + inset), X(x + 1 - inset), Y(y + 1 - inset), 0.25f * s, 0.25f * s, fill)
            }
            if (sn.body.isNotEmpty()) {   // eyes on the head
                val (hx, hy) = sn.body.first()
                fill.color = 0xFF111111.toInt()
                val ex = sn.dir.dy.toFloat() * 0.22f; val ey = sn.dir.dx.toFloat() * 0.22f
                val fx = hx + 0.5f + sn.dir.dx * 0.18f; val fy = hy + 0.5f + sn.dir.dy * 0.18f
                c.drawCircle(X(fx + ex), Y(fy + ey), 0.09f * s, fill)
                c.drawCircle(X(fx - ex), Y(fy - ey), 0.09f * s, fill)
            }
        }
        // scores along the top
        text.textSize = 0.5f * s
        if (state != State.MENU) {
            if (snakes.size == 1) {
                c.drawText("Apples: ${snakes[0].score}    Best: $best", X(COLS / 2f), Y(0.75f), text)
            } else snakes.forEachIndexed { i, sn ->
                text.color = color(sn.player)
                c.drawText("P${i + 1}: ${sn.score}${if (sn.alive) "" else " ✗"}", X((i + 0.5f) * COLS / snakes.size), Y(0.75f), text)
            }
            text.color = 0xFFCFD8DC.toInt()
        }

        when (state) {
            State.MENU -> {
                overlay(c, "SNAKE", listOf(
                    if (humans == 1) "Eat the apples, don't hit the walls or your own tail" else "$humans players: last snake moving wins",
                    "Steer with the D-pad or stick  •  ◀ ▶ pick your colour",
                    "Press A to start  •  B to go back"), cy = 3.2f)
                drawColorPicker(c, List(humans) { if (humans == 1) "YOU" else "PLAYER ${it + 1}" })
            }
            State.PAUSED -> overlay(c, "PAUSED", listOf("A or Start: resume  •  B: quit to menu"))
            State.OVER -> overlay(c,
                when {
                    snakes.size == 1 -> "GAME OVER"
                    winner == null -> "DRAW!"
                    else -> "PLAYER ${winner!! + 1} WINS!"
                },
                (if (snakes.size == 1) listOf("Apples: ${snakes[0].score}  •  Best: $best") else emptyList()) +
                    listOf("", "A: play again  •  B: menu"))
            else -> {}
        }
    }
}
