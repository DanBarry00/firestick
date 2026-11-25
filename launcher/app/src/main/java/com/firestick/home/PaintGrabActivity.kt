package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Paint Grab: run around painting the floor your colour (painting over other people's paint too).
 * After 60 seconds, whoever covers the most floor wins. 1 human -> plays a computer painter.
 */
class PaintGrabActivity : GameActivity() { override fun createGame() = PaintGrabView(this) }

class PaintGrabView(act: Activity) : ArcadeView(act, COLS.toFloat(), ROWS.toFloat()) {
    companion object {
        const val COLS = 32; const val ROWS = 18
        const val SPEED = 7f            // cells per second
        const val CPU_SPEED = 6f
        const val ROUND_TIME = 60f
        const val BRUSH = 0.75f         // paint radius in cells
    }
    override val maxPlayers = 4
    override val gameName = "Paint Grab"

    private val floor = IntArray(COLS * ROWS) { -1 }
    private var n = 2
    private val x = FloatArray(4); private val y = FloatArray(4)
    private val targetX = FloatArray(4); private val targetY = FloatArray(4); private val targetT = FloatArray(4)
    private var timeLeft = ROUND_TIME

    override fun menuLines() = listOf(
        if (humans == 1) "You vs a computer painter" else "$humans painters",
        "Cover the most floor in your colour in ${ROUND_TIME.toInt()} seconds  •  move with the stick or D-pad")

    override fun startGame() {
        n = maxOf(2, humans)
        floor.fill(-1)
        val starts = listOf(3f to 3f, COLS - 4f to ROWS - 4f, COLS - 4f to 3f, 3f to ROWS - 4f)
        for (i in 0 until n) { x[i] = starts[i].first; y[i] = starts[i].second; targetT[i] = 0f }
        timeLeft = ROUND_TIME
    }

    private fun paint(i: Int) {
        val r = BRUSH.toInt() + 1
        for (cy in (y[i] - r).toInt()..(y[i] + r).toInt()) for (cx in (x[i] - r).toInt()..(x[i] + r).toInt()) {
            if (cx !in 0 until COLS || cy !in 0 until ROWS) continue
            if (hypot(cx + 0.5f - x[i], cy + 0.5f - y[i]) <= BRUSH + 0.2f) floor[cy * COLS + cx] = i
        }
    }

    /** Computer: picks a nearby patch that isn't its colour yet and heads there. */
    private fun cpu(i: Int, dt: Float) {
        targetT[i] -= dt
        if (targetT[i] <= 0 || hypot(targetX[i] - x[i], targetY[i] - y[i]) < 0.5f) {
            var best = x[i] to y[i]; var bestScore = -1f
            repeat(12) {
                val tx = Random.nextInt(COLS) + 0.5f; val ty = Random.nextInt(ROWS) + 0.5f
                val owner = floor[ty.toInt() * COLS + tx.toInt()]
                val sc = (if (owner == i) 0f else if (owner < 0) 1f else 1.5f) * 10f / (1f + hypot(tx - x[i], ty - y[i]))
                if (sc > bestScore) { bestScore = sc; best = tx to ty }
            }
            targetX[i] = best.first; targetY[i] = best.second; targetT[i] = 1.5f
        }
        val dx = targetX[i] - x[i]; val dy = targetY[i] - y[i]; val d = hypot(dx, dy)
        if (d > 0.01f) { x[i] += dx / d * CPU_SPEED * dt; y[i] += dy / d * CPU_SPEED * dt }
    }

    override fun step(dt: Float) {
        for (i in 0 until n) {
            if (i >= humans) cpu(i, dt) else {
                val mx = holdX[i]; val my = holdY[i]; val m = hypot(mx, my)
                if (m > 0) { val k = minOf(1f, m) / m; x[i] += mx * k * SPEED * dt; y[i] += my * k * SPEED * dt }
            }
            x[i] = x[i].coerceIn(0.3f, COLS - 0.3f); y[i] = y[i].coerceIn(0.3f, ROWS - 0.3f)
            paint(i)
        }
        val before = timeLeft.toInt()
        timeLeft -= dt
        if (timeLeft.toInt() != before && timeLeft < 5) beep()
        if (timeLeft <= 0) { timeLeft = 0f; hit(); gameOver() }
    }

    private fun counts() = IntArray(n).also { c -> floor.forEach { if (it >= 0) c[it]++ } }
    private fun name(i: Int) = when { i >= humans -> "COMPUTER"; humans == 1 -> "YOU"; else -> "PLAYER ${i + 1}" }
    private fun pct(cnt: Int) = cnt * 100 / floor.size

    override fun overTitle(): String {
        val c = counts(); val top = c.maxOrNull() ?: 0
        val winners = c.indices.filter { c[it] == top }
        return if (winners.size > 1) "DRAW!" else name(winners[0]).let { if (it == "YOU") "YOU WIN!" else "$it WINS!" }
    }
    override fun overLines() = counts().let { c -> listOf((0 until n).joinToString("   ") { "${name(it)}: ${pct(c[it])}%" }) }

    override fun drawGame(c: Canvas) {
        for (cy in 0 until ROWS) for (cx in 0 until COLS) {
            val owner = floor[cy * COLS + cx]
            fill.color = if ((cx + cy) % 2 == 0) 0xFF2B2E33.toInt() else 0xFF31353B.toInt()
            c.drawRect(X(cx.toFloat()), Y(cy.toFloat()), X(cx + 1f), Y(cy + 1f), fill)
            if (owner >= 0) { fill.color = slotColor(owner); c.drawRoundRect(X(cx + 0.06f), Y(cy + 0.06f), X(cx + 0.94f), Y(cy + 0.94f), 0.25f * s, 0.25f * s, fill) }
        }
        if (state == State.MENU) return
        for (i in 0 until n) {
            fill.color = 0x66000000; c.drawCircle(X(x[i] + 0.1f), Y(y[i] + 0.15f), 0.6f * s, fill)
            fill.color = 0xFFFFFFFF.toInt(); c.drawCircle(X(x[i]), Y(y[i]), 0.62f * s, fill)
            glossyCircle(c, X(x[i]), Y(y[i]), 0.52f * s, slotColor(i))
        }
        // scores + clock
        val cnt = counts()
        text.textSize = 0.6f * s
        for (i in 0 until n) { text.color = slotColor(i); c.drawText("${name(i)} ${pct(cnt[i])}%", X((i + 0.5f) * COLS / (n + 1)), Y(1f), text) }
        text.color = 0xFFFFFFFF.toInt()
        c.drawText("${timeLeft.toInt()}s", X(COLS * (n + 0.5f) / (n + 1)), Y(1f), text)
        text.color = 0xFFCFD8DC.toInt()
    }
}
