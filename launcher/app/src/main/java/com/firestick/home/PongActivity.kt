package com.firestick.home

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Pong. The start screen picks the mode from how many controllers are connected:
 *   0–1 controllers -> you vs the computer (the remote works too)
 *   2+ controllers  -> player vs player (first pad = left paddle, second = right)
 * Controls: stick or D-pad up/down. A = start, Start = pause, B/Back = quit.
 */
class PongActivity : Activity(), InputManager.InputDeviceListener {
    private lateinit var game: PongView
    private lateinit var im: InputManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = PongView(this)
        setContentView(game)
        game.isFocusable = true; game.requestFocus()
        im = getSystemService(Context.INPUT_SERVICE) as InputManager
    }

    override fun onResume() { super.onResume(); im.registerInputDeviceListener(this, null); game.refreshPads(); game.resume() }
    override fun onPause() { super.onPause(); im.unregisterInputDeviceListener(this); game.pause() }
    override fun onDestroy() { super.onDestroy(); game.release() }

    override fun onInputDeviceAdded(id: Int) = game.refreshPads()
    override fun onInputDeviceRemoved(id: Int) = game.refreshPads()
    override fun onInputDeviceChanged(id: Int) = game.refreshPads()

    override fun dispatchKeyEvent(e: KeyEvent): Boolean = game.onKey(e) || super.dispatchKeyEvent(e)
    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean = game.onMotion(e) || super.dispatchGenericMotionEvent(e)
}

class PongView(private val act: Activity) : View(act), Choreographer.FrameCallback {
    // World is 16 x 9 units; scaled to the screen when drawn.
    private val W = 16f; private val H = 9f
    private val PADDLE_H = 1.8f; private val PADDLE_W = 0.28f; private val PADDLE_X = 0.7f
    private val BALL = 0.28f; private val PADDLE_SPEED = 11f; private val WIN = 7

    private enum class State { MENU, SERVE, PLAY, PAUSED, OVER }
    private var state = State.MENU
    private var vsCpu = true
    private var pads: List<InputDevice> = emptyList()

    private val y = floatArrayOf(H / 2, H / 2)          // paddle centres
    private val score = intArrayOf(0, 0)
    private val digital = floatArrayOf(0f, 0f)          // -1/0/+1 from D-pad keys
    private val analog = floatArrayOf(0f, 0f)           // stick / hat value
    private var bx = W / 2; private var by = H / 2; private var vx = 0f; private var vy = 0f
    private var serveTimer = 0f; private var serveDir = 1
    private var cpuError = 0f
    private var lastFrame = 0L
    private var running = false

    private val tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 50) } catch (e: Exception) { null }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCFD8DC.toInt(); textAlign = Paint.Align.CENTER }
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4FC3F7.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    init { setBackgroundColor(Color.BLACK) }

    fun refreshPads() {
        pads = Controllers.connected()
        if (state == State.MENU) vsCpu = pads.size < 2
        invalidate()
    }

    fun resume() { running = true; lastFrame = 0; Choreographer.getInstance().postFrameCallback(this) }
    fun pause() { running = false; Choreographer.getInstance().removeFrameCallback(this); if (state == State.PLAY || state == State.SERVE) state = State.PAUSED }
    fun release() { tone?.release() }

    // ---------- input ----------
    /** Which paddle a device controls: in 1-player mode everything drives the left paddle. */
    private fun playerFor(deviceId: Int): Int {
        if (vsCpu) return 0
        val idx = pads.indexOfFirst { it.id == deviceId }
        if (idx >= 0) return min(idx, 1)
        // Device not in our list (e.g. one pad exposed as two devices): match by descriptor.
        val d = InputDevice.getDevice(deviceId) ?: return 0
        return pads.indexOfFirst { it.descriptor == d.descriptor }.let { if (it < 0) 0 else min(it, 1) }
    }

    fun onKey(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val p = playerFor(e.deviceId)
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { digital[p] = if (down) -1f else if (digital[p] < 0) 0f else digital[p]; return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { digital[p] = if (down) 1f else if (digital[p] > 0) 0f else digital[p]; return true }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (down && e.repeatCount == 0) when (state) {
                    State.MENU, State.OVER -> newGame()
                    State.PAUSED -> state = State.PLAY
                    else -> {}
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (down && e.repeatCount == 0) state = when (state) { State.PLAY, State.SERVE -> State.PAUSED; State.PAUSED -> State.PLAY; else -> state }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                if (down && e.repeatCount == 0) when (state) {
                    State.MENU -> act.finish()
                    State.PLAY, State.SERVE -> state = State.PAUSED
                    else -> { state = State.MENU; refreshPads() }
                }
                return true
            }
        }
        return false
    }

    fun onMotion(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        val p = playerFor(e.deviceId)
        val stick = e.getAxisValue(MotionEvent.AXIS_Y).let { if (abs(it) < 0.2f) 0f else it }
        val hat = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        analog[p] = if (hat != 0f) hat else stick
        return true
    }

    // ---------- game ----------
    private fun newGame() {
        score[0] = 0; score[1] = 0; y[0] = H / 2; y[1] = H / 2
        vsCpu = pads.size < 2
        serveDir = if (Math.random() < 0.5) 1 else -1
        serve()
    }

    private fun serve() {
        bx = W / 2; by = H / 2; vx = 0f; vy = 0f; serveTimer = 1.0f; state = State.SERVE
    }

    private fun launch() {
        val angle = Math.toRadians((Math.random() * 50 - 25)).toFloat()
        vx = 8f * cos(angle) * serveDir; vy = 8f * sin(angle)
        state = State.PLAY
    }

    override fun doFrame(now: Long) {
        if (!running) return
        val dt = if (lastFrame == 0L) 0f else min((now - lastFrame) / 1e9f, 0.05f)
        lastFrame = now
        update(dt)
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun movePaddle(i: Int, dir: Float, dt: Float, speed: Float = PADDLE_SPEED) {
        y[i] = (y[i] + dir * speed * dt).coerceIn(PADDLE_H / 2, H - PADDLE_H / 2)
    }

    private fun update(dt: Float) {
        if (state != State.PLAY && state != State.SERVE) return
        for (i in 0..1) if (!(vsCpu && i == 1)) movePaddle(i, if (digital[i] != 0f) digital[i] else analog[i], dt)

        if (vsCpu) { // computer: follows the ball when it's coming, with a little error so it can be beaten
            val target = if (vx > 0) by + cpuError else H / 2
            val diff = target - y[1]
            if (abs(diff) > 0.15f) movePaddle(1, sign(diff), dt, 7.2f)
        }

        if (state == State.SERVE) { serveTimer -= dt; if (serveTimer <= 0) launch(); return }

        bx += vx * dt; by += vy * dt
        if (by < BALL / 2) { by = BALL / 2; vy = abs(vy); beep(false) }
        if (by > H - BALL / 2) { by = H - BALL / 2; vy = -abs(vy); beep(false) }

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
        beep(true)
    }

    private fun point(winner: Int) {
        score[winner]++
        tone?.startTone(ToneGenerator.TONE_PROP_NACK, 150)
        if (score[winner] >= WIN) { state = State.OVER; return }
        serveDir = if (winner == 0) 1 else -1   // next serve goes toward whoever lost the point
        serve()
    }

    private fun beep(paddle: Boolean) = tone?.startTone(if (paddle) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_CDMA_PIP, 30)

    // ---------- drawing ----------
    override fun onDraw(c: Canvas) {
        val s = min(width / W, height / H)
        val ox = (width - W * s) / 2; val oy = (height - H * s) / 2
        fun X(v: Float) = ox + v * s
        fun Y(v: Float) = oy + v * s

        // centre line + scores
        var d = 0.2f
        while (d < H) { c.drawRect(X(W / 2 - 0.04f), Y(d), X(W / 2 + 0.04f), Y(d + 0.3f), dim); d += 0.6f }
        big.textSize = 1.6f * s
        if (state != State.MENU) {
            c.drawText("${score[0]}", X(W / 2 - 2f), Y(1.9f), big)
            c.drawText("${score[1]}", X(W / 2 + 2f), Y(1.9f), big)
        }

        // paddles + ball
        c.drawRoundRect(X(PADDLE_X), Y(y[0] - PADDLE_H / 2), X(PADDLE_X + PADDLE_W), Y(y[0] + PADDLE_H / 2), 0.08f * s, 0.08f * s, white)
        c.drawRoundRect(X(W - PADDLE_X - PADDLE_W), Y(y[1] - PADDLE_H / 2), X(W - PADDLE_X), Y(y[1] + PADDLE_H / 2), 0.08f * s, 0.08f * s, white)
        if (state == State.PLAY || state == State.SERVE) c.drawRect(X(bx - BALL / 2), Y(by - BALL / 2), X(bx + BALL / 2), Y(by + BALL / 2), white)

        text.textSize = 0.32f * s
        c.drawText(if (vsCpu) "YOU" else "PLAYER 1", X(2.4f), Y(0.6f), text)
        c.drawText(if (vsCpu) "COMPUTER" else "PLAYER 2", X(W - 2.4f), Y(0.6f), text)

        when (state) {
            State.MENU -> overlay(c, s, X(W / 2), Y(H / 2), "PONG", when (pads.size) {
                0 -> listOf("No controller connected: you'll play the computer with the remote", "Connect a second controller to play each other")
                1 -> listOf("1 controller: you vs the computer", "Connect a second controller to play each other")
                else -> listOf("2 controllers: Player 1 vs Player 2", "Left paddle: ${pads[0].name}", "Right paddle: ${pads[1].name}")
            } + listOf("", "First to $WIN wins", "Press A to start  •  B to go back"))
            State.PAUSED -> overlay(c, s, X(W / 2), Y(H / 2), "PAUSED", listOf("A or Start: resume  •  B: quit to menu"))
            State.OVER -> {
                val who = if (score[0] > score[1]) (if (vsCpu) "YOU WIN!" else "PLAYER 1 WINS!") else (if (vsCpu) "COMPUTER WINS" else "PLAYER 2 WINS!")
                overlay(c, s, X(W / 2), Y(H / 2), who, listOf("${score[0]} – ${score[1]}", "", "A: play again  •  B: menu"))
            }
            else -> {}
        }
    }

    private fun overlay(c: Canvas, s: Float, cx: Float, cy: Float, title: String, lines: List<String>) {
        c.drawColor(0xB0000000.toInt())
        accent.textSize = 1.1f * s
        val top = cy - (lines.size * 0.5f * s) / 2 - 0.4f * s
        c.drawText(title, cx, top, accent)
        text.textSize = 0.36f * s
        lines.forEachIndexed { i, l -> c.drawText(l, cx, top + 0.9f * s + i * 0.5f * s, text) }
    }
}
