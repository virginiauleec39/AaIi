package io.entisgls.launcher.sdl

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray

/** Thin host for the Rust client: runs its draw commands and forwards touches. */
object RustClient {
    init {
        runCatching { System.loadLibrary("aaii_client") }
    }

    external fun nativeSetGames(data: String)
    external fun nativeRender(width: Int, height: Int, insetBottom: Int): String
    external fun nativeBack(): Boolean
    external fun nativeTouch(x: Float, y: Float): String
}

class RustClientView(
    context: Context,
    private val onAction: (String) -> Unit,
) : View(context) {
    private var insetBottom = 0

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        insetBottom = if (android.os.Build.VERSION.SDK_INT >= 30) {
            insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
        } else {
            @Suppress("DEPRECATION") insets.systemWindowInsetBottom
        }
        invalidate()
        return super.onApplyWindowInsets(insets)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val json = runCatching { RustClient.nativeRender(width, height, insetBottom) }.getOrNull() ?: return
        val commands = runCatching { JSONArray(json) }.getOrNull() ?: return
        for (i in 0 until commands.length()) {
            val cmd = commands.optJSONObject(i) ?: continue
            when (cmd.optString("t")) {
                "bg" -> {
                    val dark = cmd.optBoolean("dark")
                    paint.shader = LinearGradient(
                        0f, 0f, 0f, height.toFloat(),
                        if (dark) intArrayOf(Color.rgb(18, 18, 24), Color.rgb(8, 8, 12))
                        else intArrayOf(Color.rgb(250, 250, 252), Color.rgb(238, 240, 246)),
                        null, Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                    paint.shader = null
                    // Soft glow behind the glass.
                    paint.color = if (cmd.optBoolean("dark")) Color.argb(60, 90, 140, 255) else Color.argb(45, 140, 180, 255)
                    canvas.drawCircle(width * 0.85f, height * 0.12f, width * 0.45f, paint)
                    paint.color = if (cmd.optBoolean("dark")) Color.argb(45, 255, 120, 190) else Color.argb(35, 255, 170, 210)
                    canvas.drawCircle(width * 0.1f, height * 0.75f, width * 0.4f, paint)
                }
                "glass" -> drawGlass(
                    canvas, cmd.optBoolean("dark"),
                    cmd.optDouble("x").toFloat(),
                    cmd.optDouble("y").toFloat(),
                    cmd.optDouble("w").toFloat(),
                    cmd.optDouble("h").toFloat(),
                    cmd.optDouble("r").toFloat(),
                )
                "text" -> {
                    paint.shader = null
                    paint.color = runCatching { Color.parseColor(cmd.optString("color")) }
                        .getOrDefault(Color.WHITE)
                    paint.textSize = cmd.optDouble("size").toFloat()
                    paint.isFakeBoldText = cmd.optBoolean("bold")
                    canvas.drawText(
                        cmd.optString("s"),
                        cmd.optDouble("x").toFloat(),
                        cmd.optDouble("y").toFloat(),
                        paint,
                    )
                    paint.isFakeBoldText = false
                }
            }
        }
    }

    /** Liquid glass card: translucent fill, top highlight, inner shadow, outline. */
    private fun drawGlass(canvas: Canvas, dark: Boolean, x: Float, y: Float, w: Float, h: Float, r: Float) {
        val rect = RectF(x, y, x + w, y + h)
        // Drop shadow.
        paint.shader = null
        paint.color = if (dark) Color.argb(80, 0, 0, 0) else Color.argb(28, 30, 40, 80)
        canvas.drawRoundRect(RectF(x, y + 10f, x + w, y + h + 10f), r, r, paint)
        // Surface gradient.
        paint.shader = LinearGradient(
            x, y, x, y + h,
            if (dark) intArrayOf(Color.argb(70, 255, 255, 255), Color.argb(30, 255, 255, 255)) else intArrayOf(Color.argb(200, 255, 255, 255), Color.argb(150, 255, 255, 255)),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(rect, r, r, paint)
        paint.shader = null
        // Inner bright ring stands in for the glass edge thickness.
        paint.color = if (dark) Color.argb(50, 180, 210, 255) else Color.argb(90, 255, 255, 255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 6f
        canvas.drawRoundRect(RectF(x + 3f, y + 3f, x + w - 3f, y + h - 3f), r, r, paint)
        paint.style = Paint.Style.FILL
        // Top highlight.
        paint.color = if (dark) Color.argb(200, 255, 255, 255) else Color.argb(255, 255, 255, 255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        canvas.drawArc(rect, 180f, 180f, false, paint)
        // Outline.
        paint.color = if (dark) Color.argb(90, 255, 255, 255) else Color.argb(70, 120, 130, 160)
        paint.strokeWidth = 1.5f
        canvas.drawRoundRect(rect, r, r, paint)
        paint.style = Paint.Style.FILL
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val action = runCatching { RustClient.nativeTouch(event.x, event.y) }.getOrNull()
            if (!action.isNullOrEmpty() && action != "none") onAction(action)
            invalidate()
        }
        return true
    }
}
