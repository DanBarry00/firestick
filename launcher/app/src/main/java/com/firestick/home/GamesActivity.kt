package com.firestick.home

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.InputDevice
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Gamepads currently connected (ignores the Fire TV remote and Amazon's internal input devices). */
object Controllers {
    private val NOT_A_PAD = Regex("(?i)remote|woble|wow_input|kcmouse|hdmipower|amazon_touch|virtual")
    fun connected(): List<InputDevice> = InputDevice.getDeviceIds().toList().sorted()
        .mapNotNull { InputDevice.getDevice(it) }
        .filter { d ->
            !d.isVirtual && !NOT_A_PAD.containsMatchIn(d.name) &&
                (d.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
                 d.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
        }
        // one physical pad can show up as several devices sharing a descriptor
        .distinctBy { it.descriptor }
}

class GamesActivity : Activity() {
    data class Game(val name: String, val symbol: String, val color: Int, val cls: Class<*>)
    private val games = listOf(
        Game("Pong", "🏓", 0xFF283593.toInt(), PongActivity::class.java),
        Game("Snake", "🐍", 0xFF2E7D32.toInt(), SnakeActivity::class.java),
        Game("Duck Dash", "🦆", 0xFF00838F.toInt(), DuckDashActivity::class.java),
        Game("Light Trails", "⚡", 0xFF283593.toInt(), LightTrailsActivity::class.java),
        Game("Air Hockey", "🏒", 0xFF1565C0.toInt(), AirHockeyActivity::class.java),
        Game("Tank Duel", "💥", 0xFF4E5B31.toInt(), TankDuelActivity::class.java),
        Game("Paint Grab", "🎨", 0xFFAD1457.toInt(), PaintGrabActivity::class.java),
        Game("Brick Smash", "🧱", 0xFFBF360C.toInt(), BrickSmashActivity::class.java),
        Game("Balloon Drift", "🎈", 0xFF0277BD.toInt(), BalloonDriftActivity::class.java),
        Game("Gem Merge", "💎", 0xFF4A148C.toInt(), GemMergeActivity::class.java),
        Game("Sky Shoot", "🎯", 0xFF0288D1.toInt(), SkyShootActivity::class.java),
        Game("Squad Siege", "💣", 0xFF5D4037.toInt(), SquadSiegeActivity::class.java),
        Game("Conquest", "🗺️", 0xFF33691E.toInt(), ConquestActivity::class.java),
        Game("Boomtown", "🏙️", 0xFF00695C.toInt(), BoomtownActivity::class.java),
        Game("Chess", "♞", 0xFF424242.toInt(), ChessActivity::class.java),
        Game("Checkers", "⛀", 0xFF8B5A2B.toInt(), CheckersActivity::class.java),
        Game("Four in a Row", "🔴", 0xFF1565C0.toInt(), FourInARowActivity::class.java),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(60), dp(32), dp(60), dp(24)) }
        col.addView(TextView(this).apply { text = "Games"; textSize = 34f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
        val grid = GridLayout(this).apply { columnCount = 4; setPadding(0, dp(16), 0, 0); clipChildren = false; clipToPadding = false }
        val w = dp(176); val h = w * 9 / 16   // 4 columns fit across the screen with the tile margins
        games.forEach { g ->
            grid.addView(makeTile(g.name, g.color, null, false, g.symbol, false, w, h) { startActivity(Intent(this, g.cls)) })
        }
        col.addView(TextView(this).apply {   // under the heading, so it's never pushed off the bottom by more games
            text = "1 controller (or the remote): play solo or vs the computer  •  more controllers: play each other  •  ◀ ▶ on a start screen picks your colour"
            textSize = 15f; setTextColor(0xFF90A4AE.toInt()); setPadding(0, dp(4), 0, 0)
        })
        col.addView(grid)
        setContentView(android.widget.ScrollView(this).apply {   // more games than fit on one screen
            isVerticalScrollBarEnabled = false; clipChildren = false; background = screenBackground()
            addView(col)
        })
        grid.getChildAt(0)?.requestFocus()
    }
}
