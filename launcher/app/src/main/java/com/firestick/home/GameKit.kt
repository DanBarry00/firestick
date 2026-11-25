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
import kotlin.math.min

/*
 * Shared pieces for the built-in games: the frame loop, a fixed-size world scaled to the screen,
 * which controller is which player, D-pad/stick input, and the colour picker on each game's start screen.
 *
 * Buttons: A = start/confirm, Start = pause, B/Back = back. (Y is the "go home" button, see HomeRedirectService.)
 */

/** Colours players can pick on a game's start screen (Left/Right on their own controller). Remembered between games. */
object PlayerColors {
    val COLORS = intArrayOf(Color.WHITE, 0xFF4FC3F7.toInt(), 0xFF9CCC65.toInt(), 0xFFFFEE58.toInt(),
        0xFFFFA726.toInt(), 0xFFF06292.toInt(), 0xFFBA68C8.toInt(), 0xFFEF5350.toInt())
    val NAMES = listOf("White", "Blue", "Green", "Yellow", "Orange", "Pink", "Purple", "Red")
    private val DEFAULTS = intArrayOf(1, 7, 2, 3)   // player 1 blue, player 2 red, ...

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("games", Context.MODE_PRIVATE)

    fun index(ctx: Context, player: Int): Int = prefs(ctx).getInt("color$player", DEFAULTS[player % DEFAULTS.size])

    /** Next colour in [dir] that isn't [taken] by another player. */
    fun cycle(ctx: Context, player: Int, dir: Int, taken: Set<Int>) {
        var i = index(ctx, player)
        repeat(COLORS.size) {
            i = (i + dir + COLORS.size) % COLORS.size
            if (i !in taken) { prefs(ctx).edit().putInt("color$player", i).apply(); return }
        }
    }

    /** First colour not in [taken] (for the computer player). */
    fun free(taken: Set<Int>): Int = COLORS.indices.firstOrNull { it !in taken } ?: 0
}

/** Hosts a [GameView]: forwards input, pauses with the activity, tracks controllers coming and going. */
abstract class GameActivity : Activity(), InputManager.InputDeviceListener {
    protected lateinit var game: GameView
    private lateinit var im: InputManager

    abstract fun createGame(): GameView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = createGame()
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

enum class Dir(val dx: Int, val dy: Int) {
    UP(0, -1), DOWN(0, 1), LEFT(-1, 0), RIGHT(1, 0);
    fun opposite() = when (this) { UP -> DOWN; DOWN -> UP; LEFT -> RIGHT; RIGHT -> LEFT }
}

/**
 * A game drawn in a [worldW] × [worldH] world (letterboxed to the screen). Subclasses implement
 * [update], [drawWorld] and the input callbacks; this class runs the loop and turns raw input into
 * per-player events.
 */
abstract class GameView(protected val act: Activity, private val worldW: Float, private val worldH: Float) :
    View(act), Choreographer.FrameCallback {

    /** How many people can play (one controller each). */
    open val maxPlayers = 2
    protected var pads: List<InputDevice> = emptyList(); private set
    /** Humans playing this round: one per controller, at least one (the remote counts when there are no pads). */
    val humans: Int get() = pads.size.coerceIn(1, maxPlayers)

    /** Held vertical/horizontal input per player, -1..1 (stick, hat or D-pad). */
    protected val holdX = FloatArray(4); protected val holdY = FloatArray(4)
    /** A (or the remote's select button) currently held down, per player. */
    protected val aHeld = BooleanArray(4)
    private val keyX = FloatArray(4); private val keyY = FloatArray(4)
    private val stickX = FloatArray(4); private val stickY = FloatArray(4)
    private val lastStickDir = arrayOfNulls<Dir>(4)

    private var running = false
    private var lastFrame = 0L
    private val tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 50) } catch (e: Exception) { null }

    // world -> screen
    protected var s = 1f; private var ox = 0f; private var oy = 0f
    protected fun X(v: Float) = ox + v * s
    protected fun Y(v: Float) = oy + v * s

    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4FC3F7.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    protected val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCFD8DC.toInt(); textAlign = Paint.Align.CENTER }
    protected val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }

    init { setBackgroundColor(Color.BLACK) }

    // ---------- subclass hooks ----------
    abstract fun update(dt: Float)
    abstract fun drawWorld(c: Canvas)
    /** True while the start screen is showing (Left/Right then pick colours). */
    abstract fun inMenu(): Boolean
    open fun onDirection(player: Int, d: Dir) {}
    abstract fun onConfirm(player: Int)
    abstract fun onPauseKey()
    abstract fun onBackKey()
    open fun onPadsChanged() {}
    /** Shoulder buttons / X (or ⏪ ⏩ on the remote): e.g. switch weapon. */
    open fun onCycle(player: Int, dir: Int) {}

    // ---------- lifecycle ----------
    fun refreshPads() { pads = Controllers.connected(); onPadsChanged(); invalidate() }
    fun resume() { running = true; lastFrame = 0; Choreographer.getInstance().postFrameCallback(this) }
    fun pause() { running = false; Choreographer.getInstance().removeFrameCallback(this); onPauseKeyIfPlaying() }
    open fun onPauseKeyIfPlaying() {}
    fun release() { tone?.release() }

    override fun doFrame(now: Long) {
        if (!running) return
        val dt = if (lastFrame == 0L) 0f else min((now - lastFrame) / 1e9f, 0.05f)
        lastFrame = now
        for (p in 0 until 4) {
            holdX[p] = if (keyX[p] != 0f) keyX[p] else stickX[p]
            holdY[p] = if (keyY[p] != 0f) keyY[p] else stickY[p]
        }
        update(dt)
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(c: Canvas) {
        s = min(width / worldW, height / worldH)
        ox = (width - worldW * s) / 2; oy = (height - worldH * s) / 2
        drawWorld(c)
    }

    // ---------- input ----------
    /** Which player a device belongs to. With one human, every device (remote included) is player 1. */
    fun playerFor(deviceId: Int): Int {
        if (humans == 1) return 0
        val idx = pads.indexOfFirst { it.id == deviceId }
        if (idx >= 0) return min(idx, humans - 1)
        // one pad can show up as several devices sharing a descriptor
        val d = InputDevice.getDevice(deviceId) ?: return 0
        return pads.indexOfFirst { it.descriptor == d.descriptor }.let { if (it < 0) 0 else min(it, humans - 1) }
    }

    fun onKey(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        val p = playerFor(e.deviceId)
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Dir.UP; KeyEvent.KEYCODE_DPAD_DOWN -> Dir.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> Dir.LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> Dir.RIGHT
            else -> null
        }
        if (dir != null) {
            if (dir.dx != 0) keyX[p] = if (down) dir.dx.toFloat() else if (keyX[p] == dir.dx.toFloat()) 0f else keyX[p]
            if (dir.dy != 0) keyY[p] = if (down) dir.dy.toFloat() else if (keyY[p] == dir.dy.toFloat()) 0f else keyY[p]
            if (first) direction(p, dir)
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                aHeld[p] = down
                if (first) onConfirm(p)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (first) onPauseKey(); return true }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> { if (first) onBackKey(); return true }
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (first) onCycle(p, 1); return true }
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_MEDIA_REWIND -> { if (first) onCycle(p, -1); return true }
        }
        return false
    }

    fun onMotion(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        val p = playerFor(e.deviceId)
        fun axis(a: Int) = e.getAxisValue(a).let { if (abs(it) < 0.25f) 0f else it }
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        stickX[p] = if (hx != 0f) hx else axis(MotionEvent.AXIS_X)
        stickY[p] = if (hy != 0f) hy else axis(MotionEvent.AXIS_Y)
        // A stick/hat push past halfway counts as one direction press (until it returns to the middle).
        val d = when {
            abs(stickX[p]) < 0.5f && abs(stickY[p]) < 0.5f -> null
            abs(stickX[p]) > abs(stickY[p]) -> if (stickX[p] > 0) Dir.RIGHT else Dir.LEFT
            else -> if (stickY[p] > 0) Dir.DOWN else Dir.UP
        }
        if (d != null && d != lastStickDir[p]) direction(p, d)
        lastStickDir[p] = d
        return true
    }

    private fun direction(p: Int, d: Dir) {
        if (inMenu()) menuDirection(p, d) else onDirection(p, d)
    }

    /** D-pad on the start screen. Default: Left/Right picks colour; Up/Down goes to the game. */
    protected open fun menuDirection(p: Int, d: Dir) { if (d.dx != 0) pickColor(p, d.dx) else onDirection(p, d) }

    // ---------- colours ----------
    fun colorIndex(player: Int) = PlayerColors.index(act, player)
    fun color(player: Int) = PlayerColors.COLORS[colorIndex(player)]
    /** Colour for any player slot: humans' picks, then computer players get colours nobody picked. */
    fun slotColor(slot: Int): Int {
        if (slot < humans) return color(slot)
        val taken = (0 until humans).map { colorIndex(it) }.toSet()
        val free = PlayerColors.COLORS.indices.filter { it !in taken }
        return PlayerColors.COLORS[free[(slot - humans) % free.size]]
    }
    protected open fun pickColor(p: Int, dir: Int) {
        if (p >= humans) return
        PlayerColors.cycle(act, p, dir, (0 until humans).filter { it != p }.map { colorIndex(it) }.toSet())
        beep(); invalidate()
    }

    // Menus and messages use a fixed 16 × 9 "screen" space so text is the same size in every game,
    // whatever the size of the game's own world.
    protected val UI_W = 16f; protected val UI_H = 9f
    protected val us get() = min(width / UI_W, height / UI_H)
    protected fun UX(v: Float) = (width - UI_W * us) / 2 + v * us
    protected fun UY(v: Float) = (height - UI_H * us) / 2 + v * us

    /** One card per human on the start screen: name, colour swatch and "◀ colour ▶". [cy] is in 16 × 9 screen units. */
    protected fun drawColorPicker(c: Canvas, names: List<String>, cy: Float = 5.6f) {
        val n = names.size
        val w = 3.2f; val gap = 0.5f
        var x = UI_W / 2 - (n * w + (n - 1) * gap) / 2
        for (i in 0 until n) {
            val col = if (i < humans) color(i) else 0
            fill.color = 0xFF2A3338.toInt()   // solid, so the game behind doesn't show through
            c.drawRoundRect(UX(x), UY(cy), UX(x + w), UY(cy + 1.5f), 0.15f * us, 0.15f * us, fill)
            text.textSize = 0.3f * us
            c.drawText(names[i], UX(x + w / 2), UY(cy + 0.45f), text)
            if (i < humans) {
                fill.color = col
                c.drawRoundRect(UX(x + 0.3f), UY(cy + 0.65f), UX(x + w - 0.3f), UY(cy + 1.25f), 0.1f * us, 0.1f * us, fill)
                text.color = if (col == Color.WHITE || col == PlayerColors.COLORS[3]) Color.BLACK else Color.WHITE
                c.drawText("◀  ${PlayerColors.NAMES[colorIndex(i)]}  ▶", UX(x + w / 2), UY(cy + 1.07f), text)
                text.color = 0xFFCFD8DC.toInt()
            }
            x += w + gap
        }
    }

    // ---------- shared drawing / sound ----------
    /** Dimmed screen with a heading and lines of text. [cy] is in 16 × 9 screen units (start screens use 3.2 to leave room for the colour cards). */
    protected fun overlay(c: Canvas, heading: String, lines: List<String>, cy: Float = UI_H / 2) {
        c.drawColor(0xB0000000.toInt())
        title.textSize = 1.1f * us
        val top = cy - (lines.size * 0.5f) / 2 - 0.4f
        c.drawText(heading, UX(UI_W / 2), UY(top), title)
        text.textSize = 0.36f * us
        lines.forEachIndexed { i, l -> c.drawText(l, UX(UI_W / 2), UY(top + 0.9f + i * 0.5f), text) }
    }

    protected fun beep() = tone?.startTone(ToneGenerator.TONE_CDMA_PIP, 30)
    protected fun hit() = tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 30)
    protected fun lose() = tone?.startTone(ToneGenerator.TONE_PROP_NACK, 150)
}

/**
 * The usual flow for a game: start screen (with colour picker) -> play -> pause -> game over.
 * Subclasses fill in the game itself; A while playing calls [onAction].
 */
abstract class ArcadeView(act: Activity, w: Float, h: Float) : GameView(act, w, h) {
    enum class State { MENU, PLAY, PAUSED, OVER }
    var state = State.MENU

    abstract val gameName: String

    // ---- pass-the-controller games (board games, Conquest, Squad Siege...) ----
    /** If set, the start screen picks the number of players (Up/Down) and how many are the computer (Left/Right)
     *  instead of per-controller colours. Any controller plays for whoever's turn it is. */
    open val seatRange: IntRange? = null
    open val allowComputers = false
    var seats = 2; protected set
    var computers = 0; protected set
    /** Seats count from player 1; the last [computers] seats are computer players. */
    fun isComputer(seat: Int) = seat >= seats - computers
    fun seatName(seat: Int) = if (isComputer(seat)) "CPU ${seat + 1}" else "PLAYER ${seat + 1}"
    /** Distinct colour per seat, starting from player 1's picked colour. */
    fun seatColor(seat: Int) = PlayerColors.COLORS[(colorIndex(0) + seat) % PlayerColors.COLORS.size]

    override fun menuDirection(p: Int, d: Dir) {
        val range = seatRange ?: return super.menuDirection(p, d)
        if (d.dy != 0) seats = (seats - d.dy).coerceIn(range)
        if (d.dx != 0 && allowComputers) computers = (computers + d.dx)
        computers = computers.coerceIn(0, seats - 1)
        beep(); invalidate()
    }

    private fun drawSeats(c: Canvas) {
        val w = 1.9f; val gap = 0.25f
        var x = UI_W / 2 - (seats * w + (seats - 1) * gap) / 2
        for (i in 0 until seats) {
            fill.color = 0xFF2A3338.toInt()
            c.drawRoundRect(UX(x), UY(5.6f), UX(x + w), UY(6.9f), 0.12f * us, 0.12f * us, fill)
            fill.color = seatColor(i)
            c.drawCircle(UX(x + w / 2), UY(6.05f), 0.25f * us, fill)
            text.textSize = 0.24f * us
            c.drawText(seatName(i), UX(x + w / 2), UY(6.65f), text)
            x += w + gap
        }
        text.textSize = 0.3f * us
        c.drawText("▲ ▼ players: $seats" + (if (allowComputers) "   •   ◀ ▶ computer players: $computers" else ""), UX(UI_W / 2), UY(7.5f), text)
    }
    /** What the start screen says above the colour cards. */
    abstract fun menuLines(): List<String>
    open fun pickerNames(): List<String> = List(humans) { if (humans == 1) "YOU" else "PLAYER ${it + 1}" }
    abstract fun startGame()
    /** Runs every frame while playing. */
    abstract fun step(dt: Float)
    abstract fun drawGame(c: Canvas)
    abstract fun overTitle(): String
    open fun overLines(): List<String> = emptyList()
    open fun onAction(player: Int) {}

    protected fun gameOver() { state = State.OVER }

    private val prefs = act.getSharedPreferences("games", Context.MODE_PRIVATE)
    /** Best score for this game (saved). [record] updates it and returns true if it's a new best. */
    protected val best get() = prefs.getInt("best_$gameName", 0)
    protected fun record(score: Int): Boolean =
        (score > best).also { if (it) prefs.edit().putInt("best_$gameName", score).apply() }

    override fun inMenu() = state == State.MENU
    override fun onConfirm(player: Int) {
        when (state) {
            State.MENU, State.OVER -> { startGame(); state = State.PLAY }
            State.PAUSED -> state = State.PLAY
            State.PLAY -> onAction(player)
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

    override fun update(dt: Float) { if (state == State.PLAY) step(dt) }

    override fun drawWorld(c: Canvas) {
        drawGame(c)
        when (state) {
            State.MENU -> {
                if (seatRange != null) {
                    overlay(c, gameName.uppercase(), menuLines() + "A to start  •  B to go back", cy = 3.0f)
                    drawSeats(c)
                } else {
                    val names = pickerNames()
                    overlay(c, gameName.uppercase(), menuLines() + ((if (names.isEmpty()) "" else "◀ ▶ pick your colour  •  ") + "A to start  •  B to go back"), cy = 3.2f)
                    drawColorPicker(c, names)
                }
            }
            State.PAUSED -> overlay(c, "PAUSED", listOf("A or Start: resume  •  B: quit to menu"))
            State.OVER -> overlay(c, overTitle(), overLines() + listOf("", "A: play again  •  B: menu"))
            else -> {}
        }
    }
}
