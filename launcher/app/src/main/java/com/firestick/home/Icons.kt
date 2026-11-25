package com.firestick.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Simple line icons for the menu bar, drawn on a 24×24 grid and scaled to the view. */
class IconView(ctx: Context, private val kind: String) : View(ctx) {
    var tint: Int = Color.WHITE
        set(v) { field = v; invalidate() }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) / 24f
        c.save()
        c.translate((width - 24 * s) / 2, (height - 24 * s) / 2)
        c.scale(s, s)
        stroke.color = tint; fill.color = tint
        when (kind) {
            "home" -> house(c)
            "settings" -> gear(c)
            "games" -> gamepad(c)
            "mirror" -> cast(c)
            "firehome" -> fireHouse(c)
        }
        c.restore()
    }

    private fun house(c: Canvas, top: Float = 3.5f) {
        val p = Path().apply {
            moveTo(3f, 11.5f); lineTo(12f, top); lineTo(21f, 11.5f)   // roof
            moveTo(5.5f, 9.5f); lineTo(5.5f, 20.5f); lineTo(18.5f, 20.5f); lineTo(18.5f, 9.5f)  // walls
            moveTo(10f, 20.5f); lineTo(10f, 15f); lineTo(14f, 15f); lineTo(14f, 20.5f)          // door
        }
        c.drawPath(p, stroke)
    }

    private fun gear(c: Canvas) {
        for (i in 0 until 8) {
            c.save(); c.rotate(i * 45f, 12f, 12f)
            c.drawRoundRect(RectF(10.3f, 2f, 13.7f, 6f), 0.8f, 0.8f, fill)
            c.restore()
        }
        c.drawCircle(12f, 12f, 6.8f, stroke.apply { strokeWidth = 2.4f })
        stroke.strokeWidth = 2f
        c.drawCircle(12f, 12f, 2.6f, stroke)
    }

    private fun gamepad(c: Canvas) {
        val body = Path().apply {
            moveTo(7f, 7f); lineTo(17f, 7f)
            cubicTo(20.5f, 7f, 22f, 11f, 22.3f, 15.5f)
            cubicTo(22.6f, 19f, 19.5f, 20f, 17.8f, 17.5f)
            lineTo(16f, 15f); lineTo(8f, 15f); lineTo(6.2f, 17.5f)
            cubicTo(4.5f, 20f, 1.4f, 19f, 1.7f, 15.5f)
            cubicTo(2f, 11f, 3.5f, 7f, 7f, 7f); close()
        }
        c.drawPath(body, stroke)
        c.drawLine(5.5f, 11f, 9.5f, 11f, stroke); c.drawLine(7.5f, 9f, 7.5f, 13f, stroke)   // d-pad
        c.drawCircle(15.5f, 10.2f, 1.1f, fill); c.drawCircle(17.8f, 12.4f, 1.1f, fill)      // buttons
    }

    private fun cast(c: Canvas) {
        val p = Path().apply {
            moveTo(2.5f, 8f); lineTo(2.5f, 5.5f); quadTo(2.5f, 4f, 4f, 4f); lineTo(20f, 4f)
            quadTo(21.5f, 4f, 21.5f, 5.5f); lineTo(21.5f, 18.5f); quadTo(21.5f, 20f, 20f, 20f); lineTo(14f, 20f)
        }
        c.drawPath(p, stroke)
        c.drawArc(RectF(2.5f - 10f, 20f - 10f, 2.5f + 10f, 20f + 10f), 270f, 90f, false, stroke)
        c.drawArc(RectF(2.5f - 6f, 20f - 6f, 2.5f + 6f, 20f + 6f), 270f, 90f, false, stroke)
        c.drawCircle(3.2f, 19.3f, 1.4f, fill)
    }

    /** A little house with flames coming out of the roof ("exit to Fire TV home"). */
    private fun fireHouse(c: Canvas) {
        // flames, drawn first so the roof line sits in front
        fun flame(cx: Float, base: Float, h: Float, w: Float, color: Int) {
            fill.color = color
            c.drawPath(Path().apply {
                moveTo(cx, base - h)
                cubicTo(cx + w * 0.3f, base - h * 0.6f, cx + w, base - h * 0.45f, cx + w * 0.7f, base - h * 0.08f)
                quadTo(cx, base + h * 0.1f, cx - w * 0.7f, base - h * 0.08f)
                cubicTo(cx - w, base - h * 0.45f, cx - w * 0.3f, base - h * 0.6f, cx, base - h)
                close()
            }, fill)
        }
        flame(12f, 10f, 9.5f, 4.6f, 0xFFFF5722.toInt())
        flame(8.2f, 11.5f, 6.5f, 3.2f, 0xFFFF7043.toInt())
        flame(15.8f, 11.5f, 6.5f, 3.2f, 0xFFFF7043.toInt())
        flame(12f, 10.3f, 5.6f, 2.6f, 0xFFFFC107.toInt())
        // house body
        fill.color = 0x33000000
        c.drawRect(5.5f, 11f, 18.5f, 20.5f, fill)
        stroke.color = tint
        c.drawPath(Path().apply {
            moveTo(3f, 12.5f); lineTo(12f, 6.5f); lineTo(21f, 12.5f)
            moveTo(5.5f, 11f); lineTo(5.5f, 20.5f); lineTo(18.5f, 20.5f); lineTo(18.5f, 11f)
            moveTo(10f, 20.5f); lineTo(10f, 16f); lineTo(14f, 16f); lineTo(14f, 20.5f)
        }, stroke)
        fill.color = tint
    }
}
