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
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(60), dp(40), dp(60), dp(40)) }
        col.addView(TextView(this).apply { text = "Games"; textSize = 34f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
        val grid = GridLayout(this).apply { columnCount = 4; setPadding(0, dp(16), 0, 0); clipChildren = false; clipToPadding = false }
        val w = dp(200); val h = w * 9 / 16
        games.forEach { g ->
            grid.addView(makeTile(g.name, g.color, null, false, g.symbol, false, w, h) { startActivity(Intent(this, g.cls)) })
        }
        col.addView(grid)
        col.addView(TextView(this).apply { text = "More games coming soon."; textSize = 16f; setTextColor(0xFF90A4AE.toInt()); setPadding(dp(12), dp(24), 0, 0) })
        setContentView(col)
        grid.getChildAt(0)?.requestFocus()
    }
}
