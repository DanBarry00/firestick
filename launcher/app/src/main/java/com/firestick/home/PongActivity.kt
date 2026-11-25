package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Pong. The start screen picks the mode from how many controllers are connected:
 *   0–1 controllers -> you vs the computer (the remote works too)
 *   2+ controllers  -> player vs player (first pad = left paddle, second = right)
 * Start screen: Left/Right picks your colour. In game: stick or D-pad up/down. A = start, Start = pause, B = back.
 */
class PongActivity : GameActivity() {
    override fun createGame() = PongView(this)
}

class PongView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        // World is 16 x 9 units.
        const val W = 16f; const val H = 9f
        const val PADDLE_H = 1.8f; const val PADDLE_W = 0.28f; const val PADDLE_X = 0.7f
        const val BALL = 0.28f; const val PADDLE_SPEED = 11f; const val CPU_SPEED = 7.2f; const val WIN = 7
        const val SERVE_DELAY = 1.0f
    }
    override val gameName = "Pong"
    private val vsCpu get() = humans == 1

    private val y = floatArrayOf(H / 2, H / 2)          // paddle centres
    private val score = intArrayOf(0, 0)
    private var bx = W / 2; private var by = H / 2; private var vx = 0f; private var vy = 0f
    private var serveTimer = 0f; private var serveDir = 1   // ball waits in the middle while serveTimer > 0
    private var cpuError = 0f

    override fun menuLines() = listOf(when (pads.size) {
        0 -> "No controller: you'll play the computer with the remote"
        1 -> "1 controller: you vs the computer  •  connect another to play each other"
        else -> "2 controllers: Player 1 vs Player 2"
    }, "Move with the stick or D-pad  •  first to $WIN wins")
    override fun pickerNames() = if (vsCpu) listOf("YOU") else listOf("PLAYER 1", "PLAYER 2")

    /** Paddle colour: each human's pick; the computer takes the first colour player 1 didn't. */
    private fun paddleColor(i: Int) =
        if (vsCpu && i == 1) PlayerColors.COLORS[PlayerColors.free(setOf(colorIndex(0)))] else color(i)

    // ---------- game ----------
    override fun startGame() {
        score[0] = 0; score[1] = 0; y[0] = H / 2; y[1] = H / 2
        serveDir = if (Math.random() < 0.5) 1 else -1
        serve()
    }

    private fun serve() { bx = W / 2; by = H / 2; vx = 0f; vy = 0f; serveTimer = SERVE_DELAY }

    private fun launch() {
        val angle = Math.toRadians((Math.random() * 50 - 25)).toFloat()
        vx = 8f * cos(angle) * serveDir; vy = 8f * sin(angle)
    }

    private fun movePaddle(i: Int, dir: Float, dt: Float, speed: Float = PADDLE_SPEED) {
        y[i] = (y[i] + dir * speed * dt).coerceIn(PADDLE_H / 2, H - PADDLE_H / 2)
    }

    override fun step(dt: Float) {
        for (i in 0..1) if (!(vsCpu && i == 1)) movePaddle(i, holdY[i], dt)

        if (vsCpu) { // computer: follows the ball when it's coming, with a little error so it can be beaten
            val target = if (vx > 0) by + cpuError else H / 2
            val diff = target - y[1]
            if (abs(diff) > 0.15f) movePaddle(1, sign(diff), dt, CPU_SPEED)
        }

        if (serveTimer > 0) { serveTimer -= dt; if (serveTimer <= 0) launch(); return }

        bx += vx * dt; by += vy * dt
        if (by < BALL / 2) { by = BALL / 2; vy = abs(vy); beep() }
        if (by > H - BALL / 2) { by = H - BALL / 2; vy = -abs(vy); beep() }

        // paddle hits
        val lx = PADDLE_X + PADDLE_W; val rx = W - PADDLE_X - PADDLE_W
        if (vx < 0 && bx - BALL / 2 <= lx && bx > PADDLE_X - BALL && abs(by - y[0]) <= PADDLE_H / 2 + BALL / 2) bounce(0, lx + BALL / 2)
        if (vx > 0 && bx + BALL / 2 >= rx && bx < W - PADDLE_X + BALL && abs(by - y[1]) <= PADDLE_H / 2 + BALL / 2) bounce(1, rx - BALL / 2)

        // points
        if (bx < -BALL) point(1) else if (bx > W + BALL) point(0)
    }

    private fun bounce(i: Int, x: Float) {
        val offset = ((by - y[i]) / (PADDLE_H / 2)).coerceIn(-1f, 1f)   // where on the paddle it hit
        val speed = min(Math.hypot(vx.toDouble(), vy.toDouble()).toFloat() * 1.06f, 19f)
        val angle = offset * Math.toRadians(55.0).toFloat()
        vx = speed * cos(angle) * (if (i == 0) 1 else -1); vy = speed * sin(angle); bx = x
        cpuError = ((Math.random() - 0.5) * PADDLE_H * 1.1).toFloat()
        hit()
    }

    private fun point(winner: Int) {
        score[winner]++
        lose()
        if (score[winner] >= WIN) { gameOver(); return }
        serveDir = if (winner == 0) 1 else -1   // next serve goes toward whoever lost the point
        serve()
    }

    override fun overTitle() =
        if (score[0] > score[1]) (if (vsCpu) "YOU WIN!" else "PLAYER 1 WINS!") else (if (vsCpu) "COMPUTER WINS" else "PLAYER 2 WINS!")
    override fun overLines() = listOf("${score[0]} – ${score[1]}")

    // ---------- drawing (deliberately retro: black court, white ball) ----------
    override fun drawGame(c: Canvas) {
        fill.color = 0x55FFFFFF
        var d = 0.2f
        while (d < H) { c.drawRect(X(W / 2 - 0.04f), Y(d), X(W / 2 + 0.04f), Y(d + 0.3f), fill); d += 0.6f }
        big.textSize = 1.6f * s
        if (state != State.MENU) {
            c.drawText("${score[0]}", X(W / 2 - 2f), Y(1.9f), big)
            c.drawText("${score[1]}", X(W / 2 + 2f), Y(1.9f), big)
        }
        fill.color = paddleColor(0)
        c.drawRoundRect(X(PADDLE_X), Y(y[0] - PADDLE_H / 2), X(PADDLE_X + PADDLE_W), Y(y[0] + PADDLE_H / 2), 0.08f * s, 0.08f * s, fill)
        fill.color = paddleColor(1)
        c.drawRoundRect(X(W - PADDLE_X - PADDLE_W), Y(y[1] - PADDLE_H / 2), X(W - PADDLE_X), Y(y[1] + PADDLE_H / 2), 0.08f * s, 0.08f * s, fill)
        fill.color = 0xFFFFFFFF.toInt()
        if (state == State.PLAY || state == State.PAUSED) c.drawRect(X(bx - BALL / 2), Y(by - BALL / 2), X(bx + BALL / 2), Y(by + BALL / 2), fill)
        text.textSize = 0.32f * s
        c.drawText(if (vsCpu) "YOU" else "PLAYER 1", X(2.4f), Y(0.6f), text)
        c.drawText(if (vsCpu) "COMPUTER" else "PLAYER 2", X(W - 2.4f), Y(0.6f), text)
    }
}
