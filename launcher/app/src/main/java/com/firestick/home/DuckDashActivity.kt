package com.firestick.home

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Duck Dash: get the duckling home to the pond. Hop across the road (don't get hit), then over the
 * river on logs and lily pads (don't fall in; pads sink for a moment now and then).
 * Each trip home is a new level with faster traffic. 3 lives; best score is remembered.
 * Start screen: Left/Right picks the duck's colour. D-pad/stick hops. A = start, Start = pause, B = back.
 */
class DuckDashActivity : GameActivity() {
    override fun createGame() = DuckDashView(this)
}

class DuckDashView(act: Activity) : GameView(act, COLS.toFloat(), ROWS.toFloat()) {
    companion object {
        const val COLS = 22; const val ROWS = 12
        const val POND_ROW = 0; const val MEDIAN_ROW = 5; const val START_ROW = 11
        val RIVER_ROWS = 1..4; val ROAD_ROWS = 6..10
        const val HOP_TIME = 0.12f
        const val TRIP_TIME = 35f        // seconds to get home before you lose a life
        const val LIVES = 3
        const val LEVEL_SPEEDUP = 0.12f  // +12% lane speed per level
    }

    override val maxPlayers = 1

    /** Things moving along a row: cars/trucks on the road, logs/lily pads on the river. */
    private class Thing(var x: Float, val len: Float, val color: Int, val pad: Boolean = false, val sinkPhase: Float = 0f)
    private class Lane(val row: Int, val speed: Float, val things: List<Thing>)

    private enum class State { MENU, PLAY, DYING, PAUSED, OVER }
    private var state = State.MENU
    private var lanes = listOf<Lane>()
    private var level = 1; private var lives = LIVES; private var score = 0
    private var duckX = 0f; private var duckRow = START_ROW; private var facing = Dir.UP
    private var hopFrom = 0f to 0f; private var hopT = 1f; private var queued: Dir? = null
    private var furthest = START_ROW
    private var tripLeft = TRIP_TIME
    private var dyingT = 0f; private var deathMsg = ""
    private var clock = 0f

    private val prefs = act.getSharedPreferences("games", Context.MODE_PRIVATE)
    private var best: Int
        get() = prefs.getInt("duckBest", 0)
        set(v) { prefs.edit().putInt("duckBest", v).apply() }

    init { buildLevel() }   // so the start screen shows the road and river behind it

    override fun inMenu() = state == State.MENU

    // ---------- input ----------
    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY) return
        if (hopT < 1f) { queued = d; return }
        hop(d)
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
            State.PLAY, State.DYING -> state = State.PAUSED
            else -> state = State.MENU
        }
    }

    // ---------- setup ----------
    private fun newGame() { level = 1; lives = LIVES; score = 0; buildLevel(); state = State.PLAY }

    private fun buildLevel() {
        val k = 1f + (level - 1) * LEVEL_SPEEDUP
        val carColors = intArrayOf(0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFFFDD835.toInt(), 0xFF8E24AA.toInt(), 0xFFFB8C00.toInt())
        val rnd = Random(level)
        // road lanes: (speed, vehicle length, how many)
        val road = listOf(Triple(-2.2f, 1.6f, 4), Triple(3.0f, 1.4f, 3), Triple(-1.6f, 3.2f, 2), Triple(4.2f, 1.5f, 3), Triple(-2.8f, 1.7f, 3))
        // river lanes: (speed, length, how many, lily pads?)
        val river = listOf(listOf(1.6f, 4f, 3f, 0f), listOf(-2.2f, 2.6f, 3f, 1f), listOf(2.6f, 5f, 2f, 0f), listOf(-1.8f, 3f, 3f, 1f))
        lanes = ROAD_ROWS.mapIndexed { i, row ->
            val (sp, len, n) = road[i]
            Lane(row, sp * k, List(n) { j -> Thing(j * COLS.toFloat() / n + rnd.nextFloat() * 2, len, carColors[(i + j) % carColors.size]) })
        } + RIVER_ROWS.mapIndexed { i, row ->
            val (sp, len, n, pads) = river[i]
            val count = n.toInt()
            Lane(row, sp * k, List(count) { j ->
                Thing(j * COLS.toFloat() / count + rnd.nextFloat() * 2, len, if (pads > 0) 0xFF43A047.toInt() else 0xFF795548.toInt(),
                    pad = pads > 0, sinkPhase = rnd.nextFloat() * 10f)
            })
        }
        respawn()
    }

    private fun respawn() {
        duckX = COLS / 2f - 0.5f; duckRow = START_ROW; facing = Dir.UP; hopT = 1f; queued = null
        furthest = START_ROW; tripLeft = TRIP_TIME
    }

    // ---------- rules ----------
    private fun hop(d: Dir) {
        val nx = duckX + d.dx; val nr = duckRow + d.dy
        facing = d
        if (nr > START_ROW || nx < -0.2f || nx > COLS - 0.8f) return   // edges of the world
        hopFrom = duckX to duckRow.toFloat(); hopT = 0f
        duckX = nx; duckRow = nr
        beep()
        if (nr < furthest) { furthest = nr; score += 10 }
    }

    /** Lily pads go under for 1.5 s every 8 s, with a 1 s warning (they shrink). */
    private fun padSunk(t: Thing) = t.pad && ((clock + t.sinkPhase) % 8f) > 6.5f
    private fun padSinking(t: Thing) = t.pad && ((clock + t.sinkPhase) % 8f).let { it > 5.5f && it <= 6.5f }

    private fun covers(t: Thing, x: Float, margin: Float): Boolean {
        // things wrap around the screen, so check the duck against the thing and its wrapped copy
        val period = COLS + t.len + 2f
        for (shift in floatArrayOf(0f, -period, period)) {
            val a = t.x + shift
            if (x + 1 - margin > a && x + margin < a + t.len) return true
        }
        return false
    }

    override fun update(dt: Float) {
        if (state != State.PLAY && state != State.DYING) return
        clock += dt
        for (lane in lanes) for (t in lane.things) {
            t.x += lane.speed * dt
            val period = COLS + t.len + 2f
            if (t.x > COLS + 1) t.x -= period
            if (t.x < -t.len - 1) t.x += period
        }
        if (state == State.DYING) {
            dyingT -= dt
            if (dyingT <= 0) { if (lives <= 0) { if (score > best) best = score; state = State.OVER } else { respawn(); state = State.PLAY } }
            return
        }
        if (hopT < 1f) {
            hopT = min(1f, hopT + dt / HOP_TIME)
            if (hopT >= 1f) queued?.let { queued = null; hop(it) }
            if (hopT < 1f) return   // mid-air: can't be hit or drown
        }
        tripLeft -= dt
        if (tripLeft <= 0) { die("Too slow!"); return }

        val lane = lanes.firstOrNull { it.row == duckRow }
        when (duckRow) {
            in ROAD_ROWS -> if (lane!!.things.any { covers(it, duckX, 0.2f) }) die("Splat!")
            in RIVER_ROWS -> {
                val ride = lane!!.things.firstOrNull { covers(it, duckX, 0.35f) && !padSunk(it) }
                if (ride == null) die("Splash!")
                else {
                    duckX += lane.speed * dt
                    if (duckX < -0.6f || duckX > COLS - 0.4f) die("Swept away!")
                }
            }
            POND_ROW -> {   // home!
                score += 50 + (tripLeft * 2).toInt() + level * 10
                hit(); level++; buildLevel()
            }
        }
    }

    private fun die(why: String) {
        lives--; deathMsg = why; dyingT = 1.2f; state = State.DYING; lose()
    }

    // ---------- drawing ----------
    override fun drawWorld(c: Canvas) {
        // ground: pond, river, median, road, start
        for (r in 0 until ROWS) {
            fill.color = when (r) {
                POND_ROW -> 0xFF26A69A.toInt()
                in RIVER_ROWS -> 0xFF1565C0.toInt()
                MEDIAN_ROW, START_ROW -> 0xFF558B2F.toInt()
                else -> 0xFF37474F.toInt()
            }
            c.drawRect(X(0f), Y(r.toFloat()), X(COLS.toFloat()), Y(r + 1f), fill)
        }
        // reeds along the pond, lane markings on the road
        fill.color = 0xFF2E7D32.toInt()
        for (x in 0 until COLS step 2) c.drawRect(X(x + 0.3f), Y(0.1f), X(x + 0.45f), Y(0.9f), fill)
        fill.color = 0x88FFFFFF.toInt()
        for (r in ROAD_ROWS.first until ROAD_ROWS.last) {
            var x = 0.3f
            while (x < COLS) { c.drawRect(X(x), Y(r + 0.97f), X(x + 0.8f), Y(r + 1.03f), fill); x += 1.6f }
        }

        for (lane in lanes) for (t in lane.things) drawThing(c, lane, t)
        if (state != State.MENU) drawDuck(c)

        // HUD
        text.textSize = 0.45f * s
        text.textAlign = android.graphics.Paint.Align.LEFT
        c.drawText("Level $level   Score $score   Best $best", X(0.4f), Y(START_ROW + 0.68f), text)
        text.textAlign = android.graphics.Paint.Align.RIGHT
        c.drawText("♥".repeat(max(lives, 0)) + "   Time ${tripLeft.toInt()}", X(COLS - 0.4f), Y(START_ROW + 0.68f), text)
        text.textAlign = android.graphics.Paint.Align.CENTER

        when (state) {
            State.MENU -> {
                overlay(c, "DUCK DASH", listOf(
                    "Get the duckling home to the pond at the top",
                    "Dodge the traffic, then hop across logs and lily pads (they sink now and then!)",
                    "Hop with the D-pad or stick  •  ◀ ▶ pick your duck's colour",
                    "Press A to start  •  B to go back"), cy = 3.2f)
                drawColorPicker(c, listOf("DUCK"))
            }
            State.DYING -> { title.textSize = 0.9f * s; c.drawText(deathMsg, X(COLS / 2f), Y(MEDIAN_ROW + 0.8f), title) }
            State.PAUSED -> overlay(c, "PAUSED", listOf("A or Start: resume  •  B: quit to menu"))
            State.OVER -> overlay(c, "GAME OVER", listOf("Score $score  •  Level $level  •  Best $best", "", "A: play again  •  B: menu"))
            else -> {}
        }
    }

    private fun drawThing(c: Canvas, lane: Lane, t: Thing) {
        val period = COLS + t.len + 2f
        for (shift in floatArrayOf(0f, -period)) {
            val x = t.x + shift
            if (x > COLS || x + t.len < 0) continue
            val top = lane.row + 0.12f; val bot = lane.row + 0.88f
            when {
                lane.row in ROAD_ROWS -> {
                    fill.color = t.color
                    c.drawRoundRect(X(x), Y(top), X(x + t.len), Y(bot), 0.2f * s, 0.2f * s, fill)
                    fill.color = 0xAA0D1B2A.toInt()   // windscreen at the front
                    val front = if (lane.speed > 0) x + t.len - 0.55f else x + 0.2f
                    c.drawRoundRect(X(front), Y(top + 0.12f), X(front + 0.35f), Y(bot - 0.12f), 0.08f * s, 0.08f * s, fill)
                }
                t.pad -> {
                    if (padSunk(t)) continue
                    val shrink = if (padSinking(t)) 0.12f else 0f
                    fill.color = t.color
                    var px = x
                    while (px < x + t.len - 0.01f) {   // a row of round pads
                        c.drawCircle(X(px + 0.5f), Y(lane.row + 0.5f), (0.42f - shrink) * s, fill)
                        px += 1f
                    }
                }
                else -> {
                    fill.color = t.color
                    c.drawRoundRect(X(x), Y(top), X(x + t.len), Y(bot), 0.35f * s, 0.35f * s, fill)
                    fill.color = 0xFF5D4037.toInt()
                    c.drawCircle(X(x + t.len - 0.3f), Y(lane.row + 0.5f), 0.22f * s, fill)   // cut end
                }
            }
        }
    }

    private fun drawDuck(c: Canvas) {
        // position (smoothly between cells while hopping, with a little jump arc)
        val e = hopT
        val x = if (e < 1f) hopFrom.first + (duckX - hopFrom.first) * e else duckX
        val r = if (e < 1f) hopFrom.second + (duckRow - hopFrom.second) * e else duckRow.toFloat()
        val lift = if (e < 1f) 0.25f * (1 - (2 * e - 1) * (2 * e - 1)) else 0f
        val scale = 1f + lift
        val cx = x + 0.5f; val cy = r + 0.5f
        if (state == State.DYING && (dyingT * 8).toInt() % 2 == 0) return   // blink while dying

        c.save()
        c.translate(X(cx), Y(cy))
        c.rotate(when (facing) { Dir.UP -> 0f; Dir.RIGHT -> 90f; Dir.DOWN -> 180f; Dir.LEFT -> 270f })
        c.scale(scale * s, scale * s)
        fill.color = color(0)
        c.drawOval(-0.32f, -0.2f, 0.32f, 0.42f, fill)          // body
        c.drawCircle(0f, -0.2f, 0.2f, fill)                     // head
        fill.color = 0xFFFF9800.toInt()
        c.drawPath(Path().apply { moveTo(-0.08f, -0.36f); lineTo(0.08f, -0.36f); lineTo(0f, -0.5f); close() }, fill)   // beak
        fill.color = 0xFF111111.toInt()
        c.drawCircle(-0.09f, -0.24f, 0.04f, fill); c.drawCircle(0.09f, -0.24f, 0.04f, fill)
        c.restore()
    }
}
