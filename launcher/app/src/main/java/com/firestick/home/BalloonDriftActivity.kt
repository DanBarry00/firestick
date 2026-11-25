package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Balloon Drift: an endless flight through a cave. Hold A (or Up) to fire the burner and rise; let go to
 * sink. Don't touch the rock or the birds. The cave narrows and speeds up the further you get.
 */
class BalloonDriftActivity : GameActivity() { override fun createGame() = BalloonDriftView(this) }

class BalloonDriftView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val BALLOON_X = 4f; const val BALLOON_R = 0.38f
        const val GRAVITY = 5f; const val LIFT = 11f; const val MAX_VY = 4.5f
        const val SEG = 0.5f                 // cave is built from strips this wide
        const val START_SPEED = 3.5f; const val SPEED_GAIN = 0.04f   // per metre
        const val START_GAP = 6.5f; const val MIN_GAP = 3.2f
    }
    override val maxPlayers = 1
    override val gameName = "Balloon Drift"

    private class Strip(val top: Float, val bottom: Float)
    private class Bird(var x: Float, val y: Float, val speed: Float, val phase: Float)

    private val cave = ArrayDeque<Strip>()
    private var scroll = 0f            // how far the first strip has moved off the left edge
    private var caveMid = H / 2
    private val birds = mutableListOf<Bird>()
    private var by = H / 2; private var vy = 0f
    private var distance = 0f; private var speed = START_SPEED
    private var nextBird = 4f
    private var clock = 0f

    init { resetWorld() }   // so the start screen has a cave behind it

    override fun menuLines() = listOf("Hold A (or Up) to heat the balloon and rise  •  let go to sink",
        "Don't touch the rocks or the birds")

    override fun startGame() { resetWorld() }

    private fun resetWorld() {
        cave.clear(); scroll = 0f; caveMid = H / 2; birds.clear()
        by = H / 2; vy = 0f; distance = 0f; speed = START_SPEED; nextBird = 6f
        while (cave.size * SEG < W + 2 * SEG) addStrip()
    }

    private fun gap() = (START_GAP - distance * 0.02f).coerceAtLeast(MIN_GAP)

    private fun addStrip() {
        caveMid = (caveMid + (Random.nextFloat() - 0.5f) * 0.6f).coerceIn(gap() / 2 + 0.3f, H - gap() / 2 - 0.3f)
        cave.addLast(Strip(caveMid - gap() / 2, caveMid + gap() / 2))
    }

    private fun stripAt(x: Float): Strip? = cave.getOrNull(((x + scroll) / SEG).toInt())

    override fun step(dt: Float) {
        clock += dt
        val burning = aHeld[0] || holdY[0] < -0.3f
        vy = (vy + (if (burning) -LIFT else GRAVITY) * dt).coerceIn(-MAX_VY, MAX_VY)
        by += vy * dt

        val move = speed * dt
        distance += move; speed = START_SPEED + distance * SPEED_GAIN
        scroll += move
        while (scroll >= SEG) { scroll -= SEG; cave.removeFirst(); addStrip() }

        nextBird -= move
        if (nextBird <= 0) {
            val s = stripAt(W) ?: cave.last()
            birds.add(Bird(W + 1, s.top + 0.6f + Random.nextFloat() * (s.bottom - s.top - 1.2f), 1.5f + Random.nextFloat() * 2, Random.nextFloat() * 6))
            nextBird = (9f - distance * 0.02f).coerceAtLeast(3.5f) + Random.nextFloat() * 3
        }
        birds.forEach { it.x -= (speed + it.speed) * dt }
        birds.removeAll { it.x < -1 }

        // crash checks: the rock under the balloon's width, then birds
        val crashed = listOf(-BALLOON_R * 0.8f, 0f, BALLOON_R * 0.8f).any { dx ->
            val st = stripAt(BALLOON_X + dx) ?: return@any false
            by - BALLOON_R < st.top || by + BALLOON_R * 1.4f > st.bottom   // the basket hangs below
        } || birds.any { hypot(it.x - BALLOON_X, birdY(it) - by) < BALLOON_R + 0.25f }
        if (crashed) { lose(); record(distance.toInt()); gameOver() }
    }

    private fun birdY(b: Bird) = b.y + sin(clock * 3 + b.phase) * 0.35f

    override fun overTitle() = "POP!"
    override fun overLines() = listOf("You drifted ${distance.toInt()} m  •  Best ${best} m")

    override fun drawGame(c: Canvas) {
        gradientRect(c, X(0f), Y(0f), X(W), Y(H), 0xFF6EC6F5.toInt(), 0xFFFCE4C4.toInt())   // sky
        // rock: smooth curves through the middle of each strip, shaded towards the opening
        val top = Path(); val bottom = Path()
        top.moveTo(X(-1f), Y(0f)); bottom.moveTo(X(-1f), Y(H))
        cave.forEachIndexed { i, st ->
            val x = i * SEG - scroll + SEG / 2
            if (i == 0) { top.lineTo(X(x), Y(st.top)); bottom.lineTo(X(x), Y(st.bottom)) }
            else {
                val p = cave[i - 1]; val px = x - SEG
                top.quadTo(X(px), Y(p.top), X((px + x) / 2), Y((p.top + st.top) / 2))
                bottom.quadTo(X(px), Y(p.bottom), X((px + x) / 2), Y((p.bottom + st.bottom) / 2))
            }
        }
        top.lineTo(X(W + 1), Y(0f)); top.close(); bottom.lineTo(X(W + 1), Y(H)); bottom.close()
        grad.shader = android.graphics.LinearGradient(0f, Y(0f), 0f, Y(H / 2), 0xFF3E2723.toInt(), 0xFF795548.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawPath(top, grad)
        grad.shader = android.graphics.LinearGradient(0f, Y(H / 2), 0f, Y(H), 0xFF795548.toInt(), 0xFF3E2723.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawPath(bottom, grad)

        for (b in birds) {   // little "v" birds flapping
            val yy = birdY(b); val flap = abs(sin(clock * 8 + b.phase)) * 0.25f
            fill.color = 0xFF263238.toInt()
            c.drawPath(Path().apply {
                moveTo(X(b.x - 0.35f), Y(yy - flap)); lineTo(X(b.x), Y(yy + 0.1f)); lineTo(X(b.x + 0.35f), Y(yy - flap))
                lineTo(X(b.x), Y(yy - 0.05f)); close()
            }, fill)
        }

        // balloon: envelope, ropes, basket, and a flame while burning
        val bx = BALLOON_X
        glossyCircle(c, X(bx), Y(by), BALLOON_R * s, color(0))
        fill.color = 0x55FFFFFF   // stripes
        c.drawOval(X(bx - BALLOON_R * 0.35f), Y(by - BALLOON_R), X(bx + BALLOON_R * 0.35f), Y(by + BALLOON_R), fill)
        fill.color = 0xFF5D4037.toInt()   // ropes
        c.drawLine(X(bx - BALLOON_R * 0.7f), Y(by + BALLOON_R * 0.6f), X(bx - 0.12f), Y(by + BALLOON_R * 1.05f), fill.apply { strokeWidth = 0.025f * s })
        c.drawLine(X(bx + BALLOON_R * 0.7f), Y(by + BALLOON_R * 0.6f), X(bx + 0.12f), Y(by + BALLOON_R * 1.05f), fill)
        fill.color = 0xFF6D4C41.toInt()
        c.drawRect(X(bx - 0.14f), Y(by + BALLOON_R * 1.05f), X(bx + 0.14f), Y(by + BALLOON_R * 1.4f), fill)
        if (state == State.PLAY && (aHeld[0] || holdY[0] < -0.3f)) {
            fill.color = 0xFFFFA000.toInt()
            c.drawCircle(X(bx), Y(by + BALLOON_R * 0.95f), 0.08f * s, fill)
        }

        // distance on a dark pill so it reads over sky or rock
        fill.color = 0x99000000.toInt()
        c.drawRoundRect(X(W / 2 - 2.4f), Y(0.15f), X(W / 2 + 2.4f), Y(0.8f), 0.3f * s, 0.3f * s, fill)
        text.color = 0xFFFFFFFF.toInt(); text.textSize = 0.42f * s
        c.drawText("${distance.toInt()} m    Best ${best} m", X(W / 2), Y(0.62f), text)
        text.color = 0xFFCFD8DC.toInt()
    }
}
