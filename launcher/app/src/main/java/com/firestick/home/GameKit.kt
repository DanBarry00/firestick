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

/** Shared colours for game menus, panels and text. */
object GameStyle {
    const val PANEL = 0xF0161C27.toInt()
    const val CARD = 0xFF222B38.toInt()
    const val PANEL_EDGE = 0x26FFFFFF
    const val ACCENT = 0xFF4FC3F7.toInt()
    const val TEXT = 0xFFE8EDF2.toInt()
    const val TEXT_DIM = 0xFF9AA8B6.toInt()
    fun keyColor(key: String) = when (key) {
        "A" -> 0xFF66BB6A.toInt(); "B" -> 0xFFEF5350.toInt(); "X" -> 0xFF42A5F5.toInt(); else -> 0xFFCFD8DC.toInt()
    }
    fun lighten(c: Int, f: Float) = mix(c, 0xFFFFFFFF.toInt(), f)
    fun darken(c: Int, f: Float) = mix(c, 0xFF000000.toInt(), f)
    fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(sh: Int) = (((a shr sh) and 255) * (1 - f) + ((b shr sh) and 255) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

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
    /** Right stick per player, -1..1 (used for looking around big maps). */
    protected val rightX = FloatArray(4); protected val rightY = FloatArray(4)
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
    protected val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    protected val grad = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GameStyle.ACCENT; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        letterSpacing = 0.06f; setShadowLayer(6f, 0f, 3f, 0x99000000.toInt())
    }
    protected val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GameStyle.TEXT_DIM; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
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
    /** X button. Default: same as R1. */
    open fun onButtonX(player: Int) = onCycle(player, 1)
    /** The remote's ≡ button. Return true to use it for something else; otherwise it pauses. */
    open fun onMenuKey(): Boolean = false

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
            KeyEvent.KEYCODE_MENU -> { if (first && !onMenuKey()) onPauseKey(); return true }
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (first) onPauseKey(); return true }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> { if (first) onBackKey(); return true }
            KeyEvent.KEYCODE_BUTTON_X -> { if (first) onButtonX(p); return true }
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (first) onCycle(p, 1); return true }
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
        rightX[p] = axis(MotionEvent.AXIS_Z); rightY[p] = axis(MotionEvent.AXIS_RZ)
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

    // ---------- shared look (menus, panels, cursors) ----------
    /** A rounded panel with a soft drop shadow and a faint edge. Coordinates in screen pixels. */
    protected fun panel(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int = GameStyle.PANEL) {
        val sh = radius * 0.35f
        fill.color = 0x55000000
        c.drawRoundRect(l + sh * 0.3f, t + sh, r + sh * 0.3f, b + sh, radius, radius, fill)
        fill.color = color
        c.drawRoundRect(l, t, r, b, radius, radius, fill)
        edge.strokeWidth = radius * 0.06f; edge.color = GameStyle.PANEL_EDGE
        c.drawRoundRect(l, t, r, b, radius, radius, edge)
    }

    /** Board-game table: dark wood background plus a raised wooden frame around an 8 × 8 board at (l, t), 1 unit squares (world units). */
    protected fun woodBoard(c: Canvas, l: Float, t: Float, light: Int = 0xFFF0D9B5.toInt(), dark: Int = 0xFFB58863.toInt(), square: (Int) -> Int? = { null }) {
        gradientRect(c, X(-20f), Y(-20f), X(40f), Y(40f), 0xFF3B2A20.toInt(), 0xFF1E1410.toInt())
        fill.color = 0x77000000; c.drawRoundRect(X(l - 0.3f + 0.08f), Y(t - 0.3f + 0.14f), X(l + 8.3f + 0.08f), Y(t + 8.3f + 0.14f), 0.2f * s, 0.2f * s, fill)
        gradientRect(c, X(l - 0.3f), Y(t - 0.3f), X(l + 8.3f), Y(t + 8.3f), 0xFF8D5A3B.toInt(), 0xFF5D3A26.toInt())
        for (r in 0 until 8) for (col in 0 until 8) {
            fill.color = square(r * 8 + col) ?: if ((r + col) % 2 == 0) light else dark
            c.drawRect(X(l + col), Y(t + r), X(l + col + 1), Y(t + r + 1), fill)
        }
        text.textSize = 0.2f * s; text.color = 0xCCF3E5D8.toInt()   // coordinates on the frame
        for (k in 0 until 8) { c.drawText("${'a' + k}", X(l + k + 0.5f), Y(t + 8.22f), text); c.drawText("${8 - k}", X(l - 0.15f), Y(t + k + 0.57f), text) }
        text.color = GameStyle.TEXT_DIM
    }

    /** A glowing rounded outline, used as the selection cursor in board games. Screen pixels. */
    protected fun cursorBox(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, radius: Float = min(r - l, b - t) * 0.12f) {
        val size = min(min(r - l, b - t), 2.2f * us)   // thickness from the short side, so wide boxes don't get slabs
        edge.color = (color and 0x00FFFFFF) or 0x55000000; edge.strokeWidth = size * 0.14f
        c.drawRoundRect(l, t, r, b, radius, radius, edge)
        edge.color = color; edge.strokeWidth = size * 0.05f
        c.drawRoundRect(l, t, r, b, radius, radius, edge)
    }

    /** Vertical gradient fill. Screen pixels. */
    protected fun gradientRect(c: Canvas, l: Float, t: Float, r: Float, b: Float, top: Int, bottom: Int) {
        grad.shader = android.graphics.LinearGradient(0f, t, 0f, b, top, bottom, android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(l, t, r, b, grad)
    }

    /** A circle shaded like a glossy ball/disc: darker rim, light highlight top-left. Screen pixels. */
    protected fun glossyCircle(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        grad.shader = android.graphics.RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.4f,
            intArrayOf(GameStyle.lighten(color, 0.45f), color, GameStyle.darken(color, 0.45f)), floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, grad)
    }

    /** Row of button hints, e.g. (A, "Start"), (B, "Back"), centred at [y] in 16 × 9 units. */
    protected fun drawHints(c: Canvas, y: Float, hints: List<Pair<String, String>>) {
        if (hints.isEmpty()) return
        text.textSize = 0.28f * us
        val chipR = 0.2f * us; val gap = 0.35f * us
        val widths = hints.map { (_, label) -> chipR * 2 + 0.12f * us + text.measureText(label) }
        var x = UX(UI_W / 2) - (widths.sum() + gap * (hints.size - 1)) / 2
        val cy = UY(y)
        val prevAlign = text.textAlign
        hints.forEachIndexed { i, (key, label) ->
            fill.color = GameStyle.keyColor(key)
            c.drawCircle(x + chipR, cy, chipR, fill)
            text.textAlign = Paint.Align.CENTER; text.color = 0xFF111111.toInt(); text.isFakeBoldText = true
            text.textSize = (if (key.length > 1) 0.17f else 0.24f) * us
            c.drawText(key, x + chipR, cy + text.textSize * 0.36f, text)
            text.isFakeBoldText = false; text.textSize = 0.28f * us
            text.textAlign = Paint.Align.LEFT; text.color = GameStyle.TEXT
            c.drawText(label, x + chipR * 2 + 0.12f * us, cy + text.textSize * 0.35f, text)
            x += widths[i] + gap
        }
        text.textAlign = prevAlign; text.color = GameStyle.TEXT_DIM
    }

    /** One card per human on the start screen: name, colour swatch and "◀ colour ▶". [cy] is in 16 × 9 screen units. */
    protected fun drawColorPicker(c: Canvas, names: List<String>, cy: Float = 4.7f) {
        val n = names.size
        val w = 2.8f; val h = 1.75f; val gap = 0.4f
        var x = UI_W / 2 - (n * w + (n - 1) * gap) / 2
        for (i in 0 until n) {
            panel(c, UX(x), UY(cy), UX(x + w), UY(cy + h), 0.2f * us, GameStyle.CARD)
            text.textSize = 0.26f * us; text.color = GameStyle.TEXT_DIM
            c.drawText(names[i], UX(x + w / 2), UY(cy + 0.42f), text)
            if (i < humans) {
                glossyCircle(c, UX(x + w / 2), UY(cy + 0.9f), 0.28f * us, color(i))
                text.color = GameStyle.TEXT; text.textSize = 0.27f * us
                c.drawText("◀  ${PlayerColors.NAMES[colorIndex(i)]}  ▶", UX(x + w / 2), UY(cy + 1.55f), text)
            }
            x += w + gap
        }
        text.color = GameStyle.TEXT_DIM
    }

    /** A dimmed screen with a centred card: heading, lines of text, button hints. [cy] = card centre in 16 × 9 units. */
    protected fun overlay(c: Canvas, heading: String, lines: List<String>, hints: List<Pair<String, String>> = emptyList(), cy: Float = UI_H / 2) {
        c.drawColor(0x88000000.toInt())
        val h = 1.5f + lines.size * 0.45f + (if (hints.isEmpty()) 0f else 0.8f)
        val longest = lines.maxOfOrNull { it.length } ?: 0
        val w = (5.5f + longest * 0.13f).coerceIn(6f, 14f)
        val top = cy - h / 2
        panel(c, UX(UI_W / 2 - w / 2), UY(top), UX(UI_W / 2 + w / 2), UY(top + h), 0.3f * us)
        title.textSize = 0.75f * us
        c.drawText(heading, UX(UI_W / 2), UY(top + 1.0f), title)
        text.textSize = 0.32f * us; text.color = GameStyle.TEXT
        lines.forEachIndexed { i, l -> c.drawText(l, UX(UI_W / 2), UY(top + 1.6f + i * 0.45f), text) }
        text.color = GameStyle.TEXT_DIM
        drawHints(c, top + h - 0.5f, hints)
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

    private fun drawSeats(c: Canvas, cy: Float = 4.7f) {
        val w = 1.7f; val h = 1.35f; val gap = 0.22f
        var x = UI_W / 2 - (seats * w + (seats - 1) * gap) / 2
        for (i in 0 until seats) {
            panel(c, UX(x), UY(cy), UX(x + w), UY(cy + h), 0.18f * us, GameStyle.CARD)
            glossyCircle(c, UX(x + w / 2), UY(cy + 0.5f), 0.26f * us, seatColor(i))
            text.textSize = 0.22f * us; text.color = if (isComputer(i)) GameStyle.TEXT_DIM else GameStyle.TEXT
            c.drawText(seatName(i), UX(x + w / 2), UY(cy + 1.12f), text)
            x += w + gap
        }
        text.color = GameStyle.TEXT_DIM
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
    /** Where the best score is saved (some games keep the key they had before this class existed). */
    protected open val bestKey get() = "best_$gameName"
    protected val best get() = prefs.getInt(bestKey, 0)
    protected fun record(score: Int): Boolean =
        (score > best).also { if (it) prefs.edit().putInt(bestKey, score).apply() }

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
            State.MENU -> drawMenu(c)
            State.PAUSED -> overlay(c, "PAUSED", emptyList(), listOf("A" to "Resume", "B" to "Quit to menu"))
            State.OVER -> overlay(c, overTitle(), overLines(), listOf("A" to "Play again", "B" to "Menu"))
            else -> {}
        }
    }

    /** Start screen: one big card with the title, how to play, colour cards (or player setup) and button hints. */
    private fun drawMenu(c: Canvas) {
        c.drawColor(0x99000000.toInt())
        panel(c, UX(1.6f), UY(0.6f), UX(UI_W - 1.6f), UY(UI_H - 0.6f), 0.4f * us)
        title.textSize = 0.95f * us
        c.drawText(gameName.uppercase(), UX(UI_W / 2), UY(1.85f), title)
        text.textSize = 0.31f * us; text.color = GameStyle.TEXT
        menuLines().forEachIndexed { i, l -> c.drawText(l, UX(UI_W / 2), UY(2.55f + i * 0.44f), text) }
        text.color = GameStyle.TEXT_DIM
        val hints = mutableListOf("A" to "Start", "B" to "Back")
        if (seatRange != null) {
            drawSeats(c)
            hints.add(0, "▲▼" to "Players: $seats")
            if (allowComputers) hints.add(1, "◀▶" to "Computer: $computers")
        } else {
            val names = pickerNames()
            drawColorPicker(c, names)
            if (names.isNotEmpty()) hints.add(0, "◀▶" to "Colour")
        }
        drawHints(c, 7.55f, hints)
    }

}
