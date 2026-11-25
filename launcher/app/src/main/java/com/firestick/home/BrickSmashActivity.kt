package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Brick Smash: keep the ball in play with your paddle and clear every brick. A launches the ball.
 * Each level has a new layout and a faster ball; top-row bricks need two hits from level 2. 3 lives.
 */
class BrickSmashActivity : GameActivity() { override fun createGame() = BrickSmashView(this) }

class BrickSmashView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val PADDLE_W = 2.2f; const val PADDLE_H = 0.25f; const val PADDLE_Y = 8.4f; const val PADDLE_SPEED = 13f
        const val BALL_R = 0.15f; const val BASE_SPEED = 7f; const val SPEED_PER_LEVEL = 0.6f
        const val BRICK_COLS = 10; const val BRICK_W = 1.4f; const val BRICK_H = 0.45f
        const val BRICKS_LEFT = 1f; const val BRICKS_TOP = 1.2f
        const val LIVES = 3
        val ROW_COLORS = intArrayOf(0xFFEF5350.toInt(), 0xFFFFA726.toInt(), 0xFFFFEE58.toInt(), 0xFF66BB6A.toInt(), 0xFF42A5F5.toInt(), 0xFFAB47BC.toInt(), 0xFF26C6DA.toInt())
    }
    override val maxPlayers = 1
    override val gameName = "Brick Smash"

    private class Brick(val col: Int, val row: Int, var hits: Int)
    private val bricks = mutableListOf<Brick>()
    private var paddleX = W / 2
    private var bx = 0f; private var by = 0f; private var vx = 0f; private var vy = 0f
    private var stuck = true
    private var level = 1; private var lives = LIVES; private var score = 0

    override fun menuLines() = listOf("Clear all the bricks  •  move with the stick or D-pad  •  A launches the ball")

    override fun startGame() { level = 1; lives = LIVES; score = 0; buildLevel() }

    private fun buildLevel() {
        bricks.clear()
        val rows = 5 + (level - 1) % 3
        for (r in 0 until rows) for (c in 0 until BRICK_COLS) {
            val keep = when ((level - 1) % 4) {
                0 -> true
                1 -> (r + c) % 2 == 0 || r == 0                                // checkerboard
                2 -> c >= r / 2 && c < BRICK_COLS - r / 2                       // upside-down pyramid
                else -> c != 4 && c != 5                                        // two towers
            }
            if (keep) bricks.add(Brick(c, r, if (r == 0 && level >= 2) 2 else 1))
        }
        resetBall()
    }

    private fun resetBall() { paddleX = W / 2; stuck = true }

    override fun onAction(player: Int) {
        if (!stuck) return
        stuck = false
        val sp = BASE_SPEED + (level - 1) * SPEED_PER_LEVEL
        val a = Math.toRadians(-90.0 + (Math.random() * 40 - 20)).toFloat()
        vx = cos(a) * sp; vy = sin(a) * sp
    }

    override fun step(dt: Float) {
        paddleX = (paddleX + holdX[0] * PADDLE_SPEED * dt).coerceIn(PADDLE_W / 2, W - PADDLE_W / 2)
        if (stuck) { bx = paddleX; by = PADDLE_Y - BALL_R - 0.02f; return }

        bx += vx * dt; by += vy * dt
        if (bx < BALL_R) { bx = BALL_R; vx = abs(vx); beep() }
        if (bx > W - BALL_R) { bx = W - BALL_R; vx = -abs(vx); beep() }
        if (by < BALL_R) { by = BALL_R; vy = abs(vy); beep() }

        // paddle: bounce angle depends on where it hits
        if (vy > 0 && by + BALL_R >= PADDLE_Y && by < PADDLE_Y + PADDLE_H && abs(bx - paddleX) <= PADDLE_W / 2 + BALL_R) {
            val off = ((bx - paddleX) / (PADDLE_W / 2)).coerceIn(-1f, 1f)
            val sp = hypot(vx, vy)
            val a = Math.toRadians(-90.0 + off * 60).toFloat()
            vx = cos(a) * sp; vy = sin(a) * sp; by = PADDLE_Y - BALL_R
            hit()
        }

        // bricks: bounce off the side that was hit
        val hitBrick = bricks.firstOrNull { b ->
            val l = BRICKS_LEFT + b.col * BRICK_W; val t = BRICKS_TOP + b.row * BRICK_H
            bx + BALL_R > l && bx - BALL_R < l + BRICK_W && by + BALL_R > t && by - BALL_R < t + BRICK_H
        }
        if (hitBrick != null) {
            val l = BRICKS_LEFT + hitBrick.col * BRICK_W; val t = BRICKS_TOP + hitBrick.row * BRICK_H
            val overlapX = minOf(bx + BALL_R - l, l + BRICK_W - (bx - BALL_R))
            val overlapY = minOf(by + BALL_R - t, t + BRICK_H - (by - BALL_R))
            if (overlapX < overlapY) vx = -vx else vy = -vy
            if (--hitBrick.hits <= 0) { bricks.remove(hitBrick); score += 10 * level } else score += 5
            beep()
            if (bricks.isEmpty()) { hit(); level++; buildLevel() }
        }

        if (by > H + BALL_R) {
            lives--; lose()
            if (lives <= 0) { record(score); gameOver() } else resetBall()
        }
    }

    override fun overTitle() = "GAME OVER"
    override fun overLines() = listOf("Score $score  •  Level $level  •  Best $best")

    override fun drawGame(c: Canvas) {
        gradientRect(c, X(0f), Y(0f), X(W), Y(H), 0xFF1A2340.toInt(), 0xFF070B16.toInt())
        for (b in bricks) {
            val l = BRICKS_LEFT + b.col * BRICK_W; val t = BRICKS_TOP + b.row * BRICK_H
            val col = if (b.hits > 1) 0xFFB0BEC5.toInt() else ROW_COLORS[b.row % ROW_COLORS.size]
            grad.shader = android.graphics.LinearGradient(0f, Y(t), 0f, Y(t + BRICK_H), GameStyle.lighten(col, 0.3f), GameStyle.darken(col, 0.2f), android.graphics.Shader.TileMode.CLAMP)
            c.drawRoundRect(X(l + 0.04f), Y(t + 0.04f), X(l + BRICK_W - 0.04f), Y(t + BRICK_H - 0.04f), 0.08f * s, 0.08f * s, grad)
            fill.color = 0x55FFFFFF; c.drawRoundRect(X(l + 0.1f), Y(t + 0.07f), X(l + BRICK_W - 0.1f), Y(t + 0.14f), 0.03f * s, 0.03f * s, fill)
        }
        grad.shader = android.graphics.LinearGradient(0f, Y(PADDLE_Y), 0f, Y(PADDLE_Y + PADDLE_H), GameStyle.lighten(color(0), 0.4f), GameStyle.darken(color(0), 0.3f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(X(paddleX - PADDLE_W / 2), Y(PADDLE_Y), X(paddleX + PADDLE_W / 2), Y(PADDLE_Y + PADDLE_H), 0.12f * s, 0.12f * s, grad)
        if (state != State.MENU) {
            fill.color = 0x40FFFFFF; c.drawCircle(X(bx), Y(by), BALL_R * 2.2f * s, fill)
            glossyCircle(c, X(bx), Y(by), BALL_R * s, 0xFFF5F5F5.toInt())
        }
        text.textSize = 0.38f * s
        c.drawText("Level $level    Score $score    Best $best    ${"♥".repeat(lives.coerceAtLeast(0))}", X(W / 2), Y(0.7f), text)
        if (state == State.PLAY && stuck) { text.textSize = 0.45f * s; c.drawText("Press A to launch", X(W / 2), Y(6.5f), text) }
    }
}
