package com.ylzy.autosign

import android.content.Context
import android.util.TypedValue

data class SafeArea(val screenW: Int, val screenH: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)
enum class Side { LEFT, RIGHT }
data class ScreenRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    fun intersects(o: ScreenRect) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}
fun Context.dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
class OverlayPalette(
    val fill: Int, val stroke: Int, val ink: Int, val muted: Int, val pressed: Int,
    val accent: Int, val onAccent: Int, val tonal: Int, val onTonal: Int, val danger: Int,
    val surfaceTop: Int, val surfaceBottom: Int, val rim: Int, val hairline: Int, val shadow: Int, val field: Int,
) {
    companion object {
        private val light = OverlayPalette(
            fill = 0xFFFBFCFF.toInt(), stroke = 0xFFDCE0E8.toInt(), ink = 0xFF1E232E.toInt(),
            muted = 0xFF646974.toInt(), pressed = 0xFFE7EBF4.toInt(),
            accent = 0xFF4B67B4.toInt(), onAccent = 0xFFFFFFFF.toInt(), tonal = 0xFFDEE8FF.toInt(), onTonal = 0xFF213262.toInt(),
            danger = 0xFFB3261E.toInt(), surfaceTop = 0xFFFDFDFF.toInt(), surfaceBottom = 0xFFF5F7FC.toInt(), rim = 0xE6FFFFFF.toInt(),
            hairline = 0x1F0B152D, shadow = 0x330B152D, field = 0xFFEBEEF5.toInt())
        private val dark = OverlayPalette(
            fill = 0xFF232730.toInt(), stroke = 0xFF343841.toInt(), ink = 0xFFE6E9F0.toInt(),
            muted = 0xFF9A9EA9.toInt(), pressed = 0xFF2D323C.toInt(), accent = 0xFF97B1F0.toInt(), onAccent = 0xFF121C34.toInt(),
            tonal = 0xFF2E3C5F.toInt(), onTonal = 0xFFD8E1F6.toInt(), danger = 0xFFFFB4AB.toInt(),
            surfaceTop = 0xFF2C313C.toInt(), surfaceBottom = 0xFF262A34.toInt(), rim = 0x24FFFFFF,
            hairline = 0x1AFFFFFF, shadow = 0x8C000000.toInt(), field = 0xFF383D49.toInt())
        fun of(context: Context): OverlayPalette = if (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES) dark else light
    }
}

enum class PetMenuItem {
    ASK, NEW_CHAT, SCREENSHOT, STOP, SWITCH_HOST, SNOOZE, SETTINGS,
    ROOM, UNWATCH, WATCH, TUCK, HIDE_HOUR,
    HOME, SCHEDULE, LEARN, EXPRESS, ELECTRIC
}
data class WindowPos(val x: Int, val y: Int)
class CompanionFloatGeometry(val width: Int = 0, val height: Int = 0) {
    val whole: FramePx = FramePx(0, 0, width, height)
    fun frames(box: FramePx): PetFrames? = null
}
class PetTaps(private val timeoutMs: Long, private val slop: Float) {
    private var waiting = false
    private var at = 0L
    private var x = 0f
    private var y = 0f
    fun second(downMs: Long, upMs: Long, tapX: Float, tapY: Float): Boolean {
        val paired = waiting && downMs - at in 0..timeoutMs && kotlin.math.hypot(tapX - x, tapY - y) <= slop
        waiting = !paired
        at = upMs; x = tapX; y = tapY
        return paired
    }
    fun clear() { waiting = false }
}
