package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/**
 * Air Hockey: move your striker anywhere in your half (stick or D-pad) and knock the puck into the
 * other goal. First to 7. 1 human -> plays the computer.
 */
class AirHockeyActivity : GameActivity() { override fun createGame() = AirHockeyView(this) }

class AirHockeyView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val MALLET_R = 0.6f; const val PUCK_R = 0.35f
        const val GOAL_TOP = 3f; const val GOAL_BOTTOM = 6f
        const val MALLET_SPEED = 10f; const val CPU_SPEED = 6.5f
        const val MAX_PUCK = 18f; const val FRICTION = 0.35f   // per second
        const val WIN = 7
    }
    override val gameName = "Air Hockey"

    private val mx = floatArrayOf(2.5f, W - 2.5f); private val my = floatArrayOf(H / 2, H / 2)
    private val mvx = FloatArray(2); private val mvy = FloatArray(2)   // striker velocity (for hits)
    private var px = W / 2; private var py = H / 2; private var pvx = 0f; private var pvy = 0f
    private val score = IntArray(2)
    private var faceoffT = 0f
    private val vsCpu get() = humans == 1

    override fun menuLines() = listOf(
        if (vsCpu) "You vs the computer" else "Player 1 (left) vs Player 2 (right)",
        "Move your striker with the stick or D-pad  •  first to $WIN goals")

    override fun startGame() { score.fill(0); faceoff(if (Math.random() < 0.5) 0 else 1) }

    /** Puck back in the middle, nudged towards [toward]'s side after a short pause. */
    private fun faceoff(toward: Int) {
        mx[0] = 2.5f; mx[1] = W - 2.5f; my[0] = H / 2; my[1] = H / 2
        px = W / 2; py = H / 2; pvx = if (toward == 0) -1.5f else 1.5f; pvy = 0f
        faceoffT = 0.8f
    }

    override fun step(dt: Float) {
        // strikers
        for (i in 0..1) {
            val ox = mx[i]; val oy = my[i]
            if (vsCpu && i == 1) cpu(dt) else {
                mx[i] += holdX[i] * MALLET_SPEED * dt; my[i] += holdY[i] * MALLET_SPEED * dt
            }
            val (lo, hi) = if (i == 0) MALLET_R to W / 2 - MALLET_R else W / 2 + MALLET_R to W - MALLET_R
            mx[i] = mx[i].coerceIn(lo, hi); my[i] = my[i].coerceIn(MALLET_R, H - MALLET_R)
            if (dt > 0) { mvx[i] = (mx[i] - ox) / dt; mvy[i] = (my[i] - oy) / dt }
        }
        if (faceoffT > 0) { faceoffT -= dt; return }

        // puck
        px += pvx * dt; py += pvy * dt
        val f = exp(-FRICTION * dt); pvx *= f; pvy *= f
        if (py < PUCK_R) { py = PUCK_R; pvy = -pvy; beep() }
        if (py > H - PUCK_R) { py = H - PUCK_R; pvy = -pvy; beep() }
        val inGoalMouth = py in GOAL_TOP..GOAL_BOTTOM
        if (px < PUCK_R && !inGoalMouth) { px = PUCK_R; pvx = -pvx; beep() }
        if (px > W - PUCK_R && !inGoalMouth) { px = W - PUCK_R; pvx = -pvx; beep() }
        if (px < -PUCK_R) return goal(1)
        if (px > W + PUCK_R) return goal(0)

        // striker hits: push the puck out and send it off with the striker's speed added
        for (i in 0..1) {
            val dx = px - mx[i]; val dy = py - my[i]; val d = hypot(dx, dy)
            if (d < MALLET_R + PUCK_R && d > 0.001f) {
                val nx = dx / d; val ny = dy / d
                px = mx[i] + nx * (MALLET_R + PUCK_R); py = my[i] + ny * (MALLET_R + PUCK_R)
                val rel = (pvx - mvx[i]) * nx + (pvy - mvy[i]) * ny
                if (rel < 0) { pvx -= 2 * rel * nx; pvy -= 2 * rel * ny }
                pvx += mvx[i] * 0.4f; pvy += mvy[i] * 0.4f
                val sp = hypot(pvx, pvy)
                if (sp > MAX_PUCK) { pvx *= MAX_PUCK / sp; pvy *= MAX_PUCK / sp }
                hit()
            }
        }
    }

    /** Computer: chase the puck when it's on its side, otherwise guard the goal in line with the puck. */
    private fun cpu(dt: Float) {
        val (tx, ty) = if (px > W / 2) (px + 0.3f) to py else (W - 1.6f) to py.coerceIn(GOAL_TOP, GOAL_BOTTOM)
        val dx = tx - mx[1]; val dy = ty - my[1]; val d = hypot(dx, dy)
        if (d > 0.05f) { val sp = min(CPU_SPEED * dt, d); mx[1] += dx / d * sp; my[1] += dy / d * sp }
    }

    private fun goal(scorer: Int) {
        score[scorer]++; lose()
        if (score[scorer] >= WIN) gameOver() else faceoff(1 - scorer)
    }

    private fun name(i: Int) = if (vsCpu) (if (i == 0) "YOU" else "COMPUTER") else "PLAYER ${i + 1}"
    override fun overTitle() = if (score[0] > score[1]) (if (vsCpu) "YOU WIN!" else "PLAYER 1 WINS!") else "${name(1)} WINS!"
    override fun overLines() = listOf("${score[0]} – ${score[1]}")

    override fun drawGame(c: Canvas) {
        gradientRect(c, X(-1f), Y(-1f), X(W + 1), Y(H + 1), 0xFF263238.toInt(), 0xFF101418.toInt())   // room
        fill.color = 0xFF37474F.toInt(); c.drawRoundRect(X(-0.25f), Y(-0.25f), X(W + 0.25f), Y(H + 0.25f), 0.5f * s, 0.5f * s, fill)   // rail
        gradientRect(c, X(0f), Y(0f), X(W), Y(H), 0xFFF3F9FF.toInt(), 0xFFD6E9F8.toInt())   // ice
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.08f * s; color = 0xFFE57373.toInt() }
        c.drawLine(X(W / 2), Y(0f), X(W / 2), Y(H), line)
        c.drawCircle(X(W / 2), Y(H / 2), 1.2f * s, line)
        line.color = 0xFF90CAF9.toInt()
        c.drawCircle(X(0f), Y(H / 2), 2f * s, line); c.drawCircle(X(W), Y(H / 2), 2f * s, line)
        fill.color = 0xFF263238.toInt()   // goals
        c.drawRect(X(-0.2f), Y(GOAL_TOP), X(0.12f), Y(GOAL_BOTTOM), fill)
        c.drawRect(X(W - 0.12f), Y(GOAL_TOP), X(W + 0.2f), Y(GOAL_BOTTOM), fill)

        big.color = 0x33000000; big.textSize = 2.4f * s
        c.drawText("${score[0]}", X(W / 4), Y(H / 2 + 0.9f), big); c.drawText("${score[1]}", X(3 * W / 4), Y(H / 2 + 0.9f), big)
        big.color = 0xFFFFFFFF.toInt()

        fill.color = 0x33000000; c.drawCircle(X(px + 0.06f), Y(py + 0.08f), PUCK_R * s, fill)
        glossyCircle(c, X(px), Y(py), PUCK_R * s, 0xFF263238.toInt())
        for (i in 0..1) {
            val col = if (vsCpu && i == 1) slotColor(1) else color(i)
            fill.color = 0x33000000; c.drawCircle(X(mx[i] + 0.08f), Y(my[i] + 0.12f), MALLET_R * s, fill)
            glossyCircle(c, X(mx[i]), Y(my[i]), MALLET_R * s, col)
            glossyCircle(c, X(mx[i]), Y(my[i]), MALLET_R * 0.45f * s, GameStyle.darken(col, 0.15f))   // handle
        }
        text.color = 0xFF37474F.toInt(); text.textSize = 0.36f * s
        c.drawText(name(0), X(W / 4), Y(0.6f), text); c.drawText(name(1), X(3 * W / 4), Y(0.6f), text)
        text.color = 0xFFCFD8DC.toInt()
    }
}
