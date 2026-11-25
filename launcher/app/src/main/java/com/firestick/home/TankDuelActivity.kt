package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.RectF
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Tank Duel: drive around a small maze (stick/D-pad), A fires. Shots bounce off walls a few times, so
 * watch out for your own. First to 5 hits wins. 1 human -> plays a computer tank.
 */
class TankDuelActivity : GameActivity() { override fun createGame() = TankDuelView(this) }

class TankDuelView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val TANK_R = 0.32f; const val TANK_SPEED = 3.2f; const val TURN_SPEED = 5f
        const val SHOT_SPEED = 6.5f; const val SHOT_R = 0.08f; const val SHOT_LIFE = 4f; const val BOUNCES = 3
        const val MAX_SHOTS = 3; const val WIN = 5
        /** A few maze layouts (wall rectangles in world units); one is picked each round. */
        val MAZES = listOf(
            listOf(RectF(3.5f, 2f, 4f, 7f), RectF(12f, 2f, 12.5f, 7f), RectF(6.5f, 4.25f, 9.5f, 4.75f), RectF(7.75f, 0f, 8.25f, 2f), RectF(7.75f, 7f, 8.25f, 9f)),
            listOf(RectF(2.5f, 2.5f, 6f, 3f), RectF(10f, 6f, 13.5f, 6.5f), RectF(7.75f, 2.5f, 8.25f, 6.5f), RectF(2.5f, 6f, 3f, 9f), RectF(13f, 0f, 13.5f, 3f)),
            listOf(RectF(4f, 1.5f, 4.5f, 4f), RectF(4f, 5f, 4.5f, 7.5f), RectF(11.5f, 1.5f, 12f, 4f), RectF(11.5f, 5f, 12f, 7.5f), RectF(6.5f, 3.5f, 9.5f, 5.5f)),
            // pillars
            listOf(RectF(4f, 2f, 5f, 3f), RectF(4f, 6f, 5f, 7f), RectF(7.5f, 4f, 8.5f, 5f), RectF(11f, 2f, 12f, 3f), RectF(11f, 6f, 12f, 7f), RectF(7.5f, 0.8f, 8.5f, 1.8f), RectF(7.5f, 7.2f, 8.5f, 8.2f)),
            // cross in the middle with corner bunkers
            listOf(RectF(5f, 4.25f, 11f, 4.75f), RectF(7.75f, 1.5f, 8.25f, 7.5f), RectF(2f, 1.5f, 3.5f, 2f), RectF(12.5f, 7f, 14f, 7.5f), RectF(12.5f, 1.5f, 14f, 2f), RectF(2f, 7f, 3.5f, 7.5f)),
            // zig-zag corridors
            listOf(RectF(3f, 0f, 3.5f, 5.5f), RectF(6f, 3.5f, 6.5f, 9f), RectF(9.5f, 0f, 10f, 5.5f), RectF(12.5f, 3.5f, 13f, 9f)),
            // diamond ring
            listOf(RectF(6f, 2f, 10f, 2.5f), RectF(6f, 6.5f, 10f, 7f), RectF(5f, 3f, 5.5f, 6f), RectF(10.5f, 3f, 11f, 6f), RectF(2.5f, 4.25f, 3.5f, 4.75f), RectF(12.5f, 4.25f, 13.5f, 4.75f)),
            // open field with scattered crates
            listOf(RectF(3f, 1.2f, 3.8f, 2f), RectF(5.5f, 6.5f, 6.3f, 7.3f), RectF(7.6f, 3f, 8.4f, 3.8f), RectF(7.6f, 5.2f, 8.4f, 6f), RectF(9.7f, 1.7f, 10.5f, 2.5f), RectF(12.2f, 7f, 13f, 7.8f), RectF(12.5f, 3.5f, 13.3f, 4.3f), RectF(2.7f, 5f, 3.5f, 5.8f)),
        )
    }
    override val gameName = "Tank Duel"

    private class Tank(var x: Float, var y: Float, var angle: Float) { var cooldown = 0f }
    private class Shot(var x: Float, var y: Float, var vx: Float, var vy: Float, val owner: Int) { var life = SHOT_LIFE; var bounces = 0 }

    private var walls = MAZES[0]
    private val tanks = arrayOf(Tank(1.2f, H / 2, 0f), Tank(W - 1.2f, H / 2, Math.PI.toFloat()))
    private val shots = mutableListOf<Shot>()
    private val score = IntArray(2)
    private var roundT = 0f; private var lastHit = -1
    private var cpuWander = 0f to 0f; private var cpuWanderT = 0f
    private val vsCpu get() = humans == 1

    override fun menuLines() = listOf(
        if (vsCpu) "You vs a computer tank" else "Player 1 vs Player 2",
        "Drive with the stick or D-pad  •  A fires (shots bounce!)  •  first to $WIN hits")

    override fun startGame() { score.fill(0); newRound() }

    private fun newRound() {
        walls = MAZES[Random.nextInt(MAZES.size)]
        tanks[0].apply { x = 1.2f; y = H / 2; angle = 0f; cooldown = 0.5f }
        tanks[1].apply { x = W - 1.2f; y = H / 2; angle = Math.PI.toFloat(); cooldown = 0.5f }
        shots.clear(); roundT = 0f
    }

    private fun blocked(x: Float, y: Float, r: Float) =
        x < r || y < r || x > W - r || y > H - r || walls.any { x + r > it.left && x - r < it.right && y + r > it.top && y - r < it.bottom }

    private fun drive(t: Tank, dx: Float, dy: Float, dt: Float) {
        if (dx == 0f && dy == 0f) return
        // turn towards the stick direction, drive forward once roughly facing it
        val want = atan2(dy, dx)
        var diff = want - t.angle
        while (diff > Math.PI) diff -= (2 * Math.PI).toFloat()
        while (diff < -Math.PI) diff += (2 * Math.PI).toFloat()
        val turn = TURN_SPEED * dt
        t.angle += diff.coerceIn(-turn, turn)
        if (t.angle > Math.PI) t.angle -= (2 * Math.PI).toFloat()   // keep in -π..π so the computer's aim check works
        if (t.angle < -Math.PI) t.angle += (2 * Math.PI).toFloat()
        if (kotlin.math.abs(diff) < 0.8f) {
            val sp = TANK_SPEED * dt * minOf(1f, hypot(dx, dy))
            val nx = t.x + cos(t.angle) * sp; val ny = t.y + sin(t.angle) * sp
            if (!blocked(nx, t.y, TANK_R)) t.x = nx
            if (!blocked(t.x, ny, TANK_R)) t.y = ny
        }
    }

    private fun fire(i: Int) {
        val t = tanks[i]
        if (t.cooldown > 0 || shots.count { it.owner == i } >= MAX_SHOTS || roundT > 0) return
        val sx = t.x + cos(t.angle) * (TANK_R + 0.15f); val sy = t.y + sin(t.angle) * (TANK_R + 0.15f)
        if (blocked(sx, sy, SHOT_R)) return
        shots.add(Shot(sx, sy, cos(t.angle) * SHOT_SPEED, sin(t.angle) * SHOT_SPEED, i))
        t.cooldown = 0.35f; beep()
    }

    override fun onAction(player: Int) { if (!(vsCpu && player == 1)) fire(player) }

    /** Clear straight line between two points? (sampled; good enough for the computer's aim) */
    private fun lineOfSight(ax: Float, ay: Float, bx: Float, by: Float): Boolean {
        val n = (hypot(bx - ax, by - ay) / 0.15f).toInt().coerceAtLeast(1)
        return (1 until n).none { k -> val f = k.toFloat() / n; blocked(ax + (bx - ax) * f, ay + (by - ay) * f, 0.02f) }
    }

    private fun cpu(dt: Float) {
        val me = tanks[1]; val you = tanks[0]
        if (lineOfSight(me.x, me.y, you.x, you.y)) {
            drive(me, (you.x - me.x) * 0.01f, (you.y - me.y) * 0.01f, dt)   // turn to face, barely move
            val aim = atan2(you.y - me.y, you.x - me.x)
            var off = aim - me.angle
            if (off > Math.PI) off -= (2 * Math.PI).toFloat()
            if (off < -Math.PI) off += (2 * Math.PI).toFloat()
            if (kotlin.math.abs(off) < 0.15f && Random.nextFloat() < 0.04f) fire(1)
        } else {
            cpuWanderT -= dt
            if (cpuWanderT <= 0) {   // head roughly towards the player, with some randomness to get round walls
                cpuWander = (you.x - me.x + Random.nextFloat() * 6 - 3) to (you.y - me.y + Random.nextFloat() * 6 - 3)
                cpuWanderT = 1.2f
            }
            val before = me.x to me.y
            drive(me, cpuWander.first, cpuWander.second, dt)
            if (before == (me.x to me.y)) cpuWanderT = 0f   // stuck on a wall: pick a new heading
        }
    }

    override fun step(dt: Float) {
        if (roundT > 0) { roundT -= dt; if (roundT <= 0) { if (score.any { it >= WIN }) gameOver() else newRound() }; return }
        tanks.forEach { it.cooldown -= dt }
        drive(tanks[0], holdX[0], holdY[0], dt)
        if (vsCpu) cpu(dt) else drive(tanks[1], holdX[1], holdY[1], dt)

        val it = shots.iterator()
        while (it.hasNext()) {
            val b = it.next()
            b.life -= dt
            val nx = b.x + b.vx * dt; val ny = b.y + b.vy * dt
            if (blocked(nx, ny, SHOT_R)) {   // bounce: flip whichever direction made it hit
                if (blocked(nx, b.y, SHOT_R)) b.vx = -b.vx
                if (blocked(b.x, ny, SHOT_R)) b.vy = -b.vy
                b.bounces++
            } else { b.x = nx; b.y = ny }
            if (b.life <= 0 || b.bounces > BOUNCES) { it.remove(); continue }
            for (i in 0..1) if (hypot(b.x - tanks[i].x, b.y - tanks[i].y) < TANK_R + SHOT_R) {
                val scorer = 1 - i   // hitting yourself gives the point away
                score[scorer]++; lastHit = i; lose(); roundT = 1.3f; shots.clear(); return
            }
        }
    }

    private fun name(i: Int) = if (vsCpu) (if (i == 0) "YOU" else "COMPUTER") else "PLAYER ${i + 1}"
    override fun overTitle() = if (score[0] > score[1]) (if (vsCpu) "YOU WIN!" else "PLAYER 1 WINS!") else "${name(1)} WINS!"
    override fun overLines() = listOf("${score[0]} – ${score[1]}")

    override fun drawGame(c: Canvas) {
        gradientRect(c, X(0f), Y(0f), X(W), Y(H), 0xFF55693D.toInt(), 0xFF3A4A2A.toInt())
        fill.color = 0x14000000
        for (k in 0 until 40) { val gx = (k * 7.3f) % W; val gy = (k * 3.7f) % H; c.drawOval(X(gx), Y(gy), X(gx + 1.2f), Y(gy + 0.5f), fill) }   // dirt patches
        for (w in walls) {
            fill.color = 0x55000000; c.drawRoundRect(X(w.left + 0.06f), Y(w.top + 0.09f), X(w.right + 0.06f), Y(w.bottom + 0.09f), 0.08f * s, 0.08f * s, fill)
            gradientRect(c, X(w.left), Y(w.top), X(w.right), Y(w.bottom), 0xFFA1887F.toInt(), 0xFF6D4C41.toInt())
            edge.color = 0x55FFFFFF; edge.strokeWidth = 0.03f * s; c.drawRect(X(w.left), Y(w.top), X(w.right), Y(w.bottom), edge)
        }
        for (i in 0..1) {
            val t = tanks[i]
            if (roundT > 0 && lastHit == i && (roundT * 10).toInt() % 2 == 0) continue   // blink when hit
            c.save(); c.translate(X(t.x), Y(t.y)); c.rotate(Math.toDegrees(t.angle.toDouble()).toFloat())
            fill.color = 0xFF212121.toInt()   // tracks
            c.drawRoundRect(-TANK_R * 1.05f * s, -TANK_R * 0.95f * s, TANK_R * 1.05f * s, -TANK_R * 0.55f * s, 0.05f * s, 0.05f * s, fill)
            c.drawRoundRect(-TANK_R * 1.05f * s, TANK_R * 0.55f * s, TANK_R * 1.05f * s, TANK_R * 0.95f * s, 0.05f * s, 0.05f * s, fill)
            fill.color = slotColor(i)
            c.drawRoundRect(-TANK_R * s, -TANK_R * 0.65f * s, TANK_R * s, TANK_R * 0.65f * s, 0.08f * s, 0.08f * s, fill)
            fill.color = GameStyle.darken(slotColor(i), 0.45f)
            c.drawRoundRect(0f, -0.06f * s, (TANK_R + 0.22f) * s, 0.06f * s, 0.03f * s, 0.03f * s, fill)   // barrel
            glossyCircle(c, 0f, 0f, 0.17f * s, GameStyle.darken(slotColor(i), 0.2f))   // turret
            c.restore()
        }
        for (b in shots) { fill.color = 0x55FFEB3B; c.drawCircle(X(b.x), Y(b.y), SHOT_R * 3f * s, fill); fill.color = 0xFFFFF9C4.toInt(); c.drawCircle(X(b.x), Y(b.y), SHOT_R * 1.4f * s, fill) }
        text.textSize = 0.4f * s
        for (i in 0..1) { text.color = slotColor(i); c.drawText("${name(i)}  ${score[i]}", X(if (i == 0) W / 4 else 3 * W / 4), Y(0.55f), text) }
        text.color = 0xFFCFD8DC.toInt()
    }
}
