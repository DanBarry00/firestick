package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sky Shoot: birds burst out of the grass and zig-zag away. Each player steers their own crosshair
 * (stick/D-pad) and fires with A; 3 shots each per wave, 10 waves. Most points wins.
 * Solo with one controller or the remote; 2 controllers = head to head.
 */
class SkyShootActivity : GameActivity() { override fun createGame() = SkyShootView(this) }

class SkyShootView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val GRASS = 7f
        const val WAVES = 10; const val SHOTS = 3
        const val AIM_SPEED = 9f
        const val BIRD_R = 0.42f
        const val ESCAPE_TIME = 6f
    }
    override val gameName = "Sky Shoot"

    private class Bird(var x: Float, var y: Float, var vx: Float, var vy: Float, val color: Int, val points: Int) {
        var hitBy = -1; var t = 0f; var escaping = false
    }

    private val aimX = floatArrayOf(5f, 11f); private val aimY = floatArrayOf(3.5f, 3.5f)
    private val score = IntArray(2); private val shots = IntArray(2)
    private val flash = FloatArray(2)
    private val birds = mutableListOf<Bird>()
    private var wave = 0; private var waveT = 0f; private var betweenT = 0f
    private var message = ""

    override fun menuLines() = listOf(
        if (humans == 1) "Shoot the birds before they fly away  •  3 shots per wave" else "Player 1 vs Player 2: most birds wins  •  3 shots each per wave",
        "Aim with the stick or D-pad  •  A fires")

    override fun startGame() { score.fill(0); wave = 0; birds.clear(); nextWave() }

    private fun nextWave() {
        wave++; waveT = 0f; betweenT = 0f; message = "Wave $wave"
        shots.fill(SHOTS)
        val speed = 2.6f + wave * 0.35f
        repeat(if (wave > 6) 3 else 2) {
            val kind = Random.nextInt(3)
            birds.add(Bird(1.5f + Random.nextFloat() * (W - 3), GRASS, (if (Random.nextBoolean()) 1 else -1) * speed * (0.6f + Random.nextFloat() * 0.4f),
                -speed * (0.7f + Random.nextFloat() * 0.3f),
                intArrayOf(0xFF6D4C41.toInt(), 0xFF1E88E5.toInt(), 0xFFD81B60.toInt())[kind], intArrayOf(100, 150, 250)[kind]))
        }
    }

    override fun onAction(player: Int) {
        if (betweenT > 0 || shots[player] <= 0) return
        shots[player]--; flash[player] = 0.08f
        val target = birds.filter { it.hitBy < 0 && !it.escaping }.minByOrNull { hypot(it.x - aimX[player], it.y - aimY[player]) }
        if (target != null && hypot(target.x - aimX[player], target.y - aimY[player]) < BIRD_R + 0.12f) {
            target.hitBy = player; target.vx = 0f; target.vy = 0f; score[player] += target.points; hit()
        } else beep()
    }

    override fun step(dt: Float) {
        for (p in 0 until humans) {
            aimX[p] = (aimX[p] + holdX[p] * AIM_SPEED * dt).coerceIn(0f, W)
            aimY[p] = (aimY[p] + holdY[p] * AIM_SPEED * dt).coerceIn(0f, GRASS)
            if (flash[p] > 0) flash[p] -= dt
        }
        if (betweenT > 0) {
            betweenT -= dt
            if (betweenT <= 0) { if (wave >= WAVES) { if (humans == 1) record(score[0]); gameOver() } else nextWave() }
            return
        }
        waveT += dt
        if (waveT > 1.2f) message = ""
        for (b in birds) {
            b.t += dt
            if (b.hitBy >= 0) { b.vy += 9f * dt; b.y += b.vy * dt; continue }   // falling
            if (b.t > ESCAPE_TIME || (shots.take(humans).all { it == 0 } && b.t > 1f)) { b.escaping = true; b.vy = -6f }
            b.x += b.vx * dt; b.y += b.vy * dt + sin(b.t * 5) * 0.03f
            if (!b.escaping) {   // bounce around the sky, change direction now and then
                // each edge pushes the bird back inside (birds start on the grass line heading up)
                if (b.x < 0.6f) b.vx = abs(b.vx); if (b.x > W - 0.6f) b.vx = -abs(b.vx)
                if (b.y < 0.6f) b.vy = abs(b.vy); if (b.y > GRASS - 0.5f && b.t > 0.5f) b.vy = -abs(b.vy)
                if (b.t > 0.8f && Random.nextFloat() < dt * 0.6f) b.vy = -b.vy
            }
        }
        birds.removeAll { it.y > H + 1 || it.y < -1.5f }
        if (birds.isEmpty()) { betweenT = 1.5f; message = if (wave >= WAVES) "Last wave done!" else "Get ready…" }
    }

    override fun overTitle() = when {
        humans == 1 -> "FINAL SCORE: ${score[0]}"
        score[0] == score[1] -> "DRAW!"
        else -> "PLAYER ${if (score[0] > score[1]) 1 else 2} WINS!"
    }
    override fun overLines() = if (humans == 1) listOf("Best $best") else listOf("${score[0]} – ${score[1]}")

    override fun drawGame(c: Canvas) {
        gradientRect(c, X(0f), Y(0f), X(W), Y(GRASS), 0xFF4FA3E0.toInt(), 0xFFE1F2FB.toInt())
        fill.color = 0x55FFF59D; c.drawCircle(X(13.5f), Y(1.3f), 1.4f * s, fill)   // sun glow
        fill.color = 0xFFFFF8E1.toInt(); c.drawCircle(X(13.5f), Y(1.3f), 0.8f * s, fill)
        fill.color = 0xDDFFFFFF.toInt()
        val drift = System.nanoTime() / 1e9f * 0.25f
        for (k in 0 until 4) {   // slow clouds
            val cx = ((k * 5.3f + drift) % 20f) - 3f; val cy = 1.2f + (k % 2) * 1.3f
            c.drawOval(X(cx), Y(cy), X(cx + 2.4f), Y(cy + 0.7f), fill); c.drawOval(X(cx + 0.6f), Y(cy - 0.35f), X(cx + 1.8f), Y(cy + 0.45f), fill)
        }
        fill.color = 0xFF2E7D32.toInt()   // trees on the horizon
        for (x in listOf(1.2f, 3.4f, 9.8f, 14.6f)) { c.drawRect(X(x - 0.1f), Y(5.4f), X(x + 0.1f), Y(GRASS), fill); c.drawCircle(X(x), Y(5.2f), 0.75f * s, fill) }

        for (b in birds) drawBird(c, b)

        fill.color = 0xFF558B2F.toInt(); c.drawRect(X(0f), Y(GRASS), X(W), Y(H), fill)   // grass in front
        fill.color = 0xFF33691E.toInt()
        var gx = 0.1f
        while (gx < W) { c.drawPath(Path().apply { moveTo(X(gx), Y(GRASS + 0.3f)); lineTo(X(gx + 0.15f), Y(GRASS - 0.25f)); lineTo(X(gx + 0.3f), Y(GRASS + 0.3f)); close() }, fill); gx += 0.35f }

        if (state != State.MENU) for (p in 0 until humans) {   // crosshairs
            val col = color(p); val x = X(aimX[p]); val y = Y(aimY[p])
            fill.color = col
            val r = 0.4f * s; val t = 0.05f * s
            c.drawRect(x - r, y - t, x - r * 0.35f, y + t, fill); c.drawRect(x + r * 0.35f, y - t, x + r, y + t, fill)
            c.drawRect(x - t, y - r, x + t, y - r * 0.35f, fill); c.drawRect(x - t, y + r * 0.35f, x + t, y + r, fill)
            if (flash[p] > 0) { fill.color = 0xAAFFFFFF.toInt(); c.drawCircle(x, y, r * 0.6f, fill) }
        }

        // scoreboard on the grass
        text.textSize = 0.42f * s
        for (p in 0 until humans) {
            text.color = color(p)
            val label = if (humans == 1) "SCORE ${score[p]}" else "P${p + 1}  ${score[p]}"
            c.drawText("$label    " + "● ".repeat(shots[p]) + "○ ".repeat(SHOTS - shots[p]), X(if (humans == 1) W / 2 else if (p == 0) W / 4 else 3 * W / 4), Y(8.2f), text)
        }
        text.color = 0xFFFFFFFF.toInt()
        if (state == State.PLAY) c.drawText("Wave ${wave.coerceAtLeast(1)} / $WAVES", X(W / 2), Y(7.6f), text)
        if (message.isNotEmpty() && state == State.PLAY) { title.textSize = 0.9f * s; c.drawText(message, X(W / 2), Y(3.5f), title) }
        text.color = 0xFFCFD8DC.toInt()
    }

    private fun drawBird(c: Canvas, b: Bird) {
        val x = X(b.x); val y = Y(b.y)
        val flap = if (b.hitBy >= 0) 0f else abs(sin(b.t * 12)) * 0.35f
        val dir = if (b.vx >= 0) 1 else -1
        fill.color = b.color
        c.drawOval(x - 0.42f * s, y - 0.22f * s, x + 0.42f * s, y + 0.22f * s, fill)                       // body
        c.drawCircle(x + dir * 0.4f * s, y - 0.18f * s, 0.18f * s, fill)                                      // head
        c.drawPath(Path().apply {                                                                              // wing
            moveTo(x - 0.15f * s, y); lineTo(x + 0.15f * s, y); lineTo(x - dir * 0.1f * s, y - (0.25f + flap) * s * (if (b.hitBy >= 0) -1 else 1)); close()
        }, fill)
        fill.color = 0xFFFFA000.toInt()
        c.drawPath(Path().apply { moveTo(x + dir * 0.55f * s, y - 0.22f * s); lineTo(x + dir * 0.75f * s, y - 0.16f * s); lineTo(x + dir * 0.55f * s, y - 0.1f * s); close() }, fill)
        fill.color = 0xFF000000.toInt()
        if (b.hitBy >= 0) {   // little x eyes when hit
            text.textSize = 0.25f * s; text.color = 0xFF000000.toInt(); c.drawText("x", x + dir * 0.42f * s, y - 0.12f * s, text); text.color = 0xFFCFD8DC.toInt()
        } else c.drawCircle(x + dir * 0.45f * s, y - 0.22f * s, 0.04f * s, fill)
    }
}
