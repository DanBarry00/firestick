package com.firestick.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = Color.TRANSPARENT) =
    GradientDrawable().apply { setColor(color); cornerRadius = radius; if (stroke > 0) setStroke(stroke, strokeColor) }

/** Background for full-screen pages (Settings, Games): a deep blue-grey gradient. */
fun screenBackground() = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B2433.toInt(), 0xFF0E1116.toInt()))

/** A pill-shaped TV button: soft grey normally, white with dark text when the cursor is on it, faded when disabled. */
fun Context.pillButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
    text = label; textSize = 16f; isFocusable = true; isClickable = true
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    gravity = Gravity.CENTER; setPadding(dp(20), dp(10), dp(20), dp(10))
    background = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.WHITE, dpf(24f)))
        addState(intArrayOf(-android.R.attr.state_enabled), rounded(0x0FFFFFFF, dpf(24f)))
        addState(intArrayOf(), rounded(0x22FFFFFF, dpf(24f)))
    }
    setTextColor(android.content.res.ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(0xFF0E1116.toInt(), 0x55FFFFFF, Color.WHITE)))
    setOnClickListener { onClick() }
    setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(100).start() }
}

/**
 * A big focusable tile. If [art] is a banner it fills the tile; if it's an icon it sits centred
 * above the label on the tile's colour. Grows and gets a white outline when focused.
 */
fun Context.makeTile(
    label: String, color: Int, art: Drawable?, isBanner: Boolean, symbol: String?,
    dimmed: Boolean, w: Int, h: Int, labelSize: Float = 20f, margin: Int = 12, onClick: () -> Unit,
): View {
    val r = dpf(14f)
    val frame = FrameLayout(this).apply {
        isFocusable = true; isClickable = true
        background = rounded(color, r)
        clipToOutline = true
        elevation = dpf(2f)
        setOnClickListener { onClick() }
    }
    if (art != null && isBanner) {
        frame.addView(ImageView(this).apply { setImageDrawable(art); scaleType = ImageView.ScaleType.CENTER_CROP },
            FrameLayout.LayoutParams(-1, -1))
    } else {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        if (art != null) col.addView(ImageView(this).apply { setImageDrawable(art) }, LinearLayout.LayoutParams(h / 2, h / 2))
        else if (symbol != null) col.addView(TextView(this).apply {
            text = symbol; textSize = 34f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = label; textSize = labelSize; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(dp(6), dp(4), dp(6), 0); maxLines = 1
        })
        frame.addView(col, FrameLayout.LayoutParams(-1, -1))
    }
    if (dimmed) {
        frame.addView(TextView(this).apply {
            text = if (labelSize < 16f) "Not installed" else "Not installed: select to get it"; textSize = 12f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; setBackgroundColor(0xCC000000.toInt()); setPadding(0, dp(3), 0, dp(3))
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        frame.alpha = 0.75f
    }
    // Focus ring drawn on top so banners don't hide it.
    val ring = View(this).apply { background = rounded(Color.TRANSPARENT, r, dp(4), Color.WHITE); visibility = View.INVISIBLE }
    frame.addView(ring, FrameLayout.LayoutParams(-1, -1))
    val baseAlpha = frame.alpha
    frame.setOnFocusChangeListener { v, has ->
        ring.visibility = if (has) View.VISIBLE else View.INVISIBLE
        v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(120).start()
        v.alpha = if (has) 1f else baseAlpha
        v.elevation = dpf(if (has) 12f else 2f)
    }
    frame.layoutParams = android.widget.GridLayout.LayoutParams().apply {
        width = w; height = h; setMargins(dp(margin), dp(margin), dp(margin), dp(margin))
    }
    return frame
}
