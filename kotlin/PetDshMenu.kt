package com.ylzy.autosign

import android.content.Context

/** Java 侧入口：直接使用 dsh-go 的 PetMenuView / PetWheelGeometry 原版实现。 */
class PetDshMenu(context: Context, labels: Array<String>, items: Array<PetMenuItem>, onAction: java.util.function.IntConsumer) {
    val view: PetMenuView = PetMenuView(
        context,
        labels.mapIndexed { i, label ->
            PetMenuView.Row(label, item = items.getOrNull(i), shortLabel = label, action = { onAction.accept(i) })
        },
        onOutside = { },
        motion = { true }
    )
    var geometry: PetWheelGeometry? = null
        private set

    fun place(anchorX: Float, anchorY: Float, screenW: Int, screenH: Int, density: Float, side: Side, fontScale: Float): PetWheelGeometry {
        val g = PetWheelGeometry.fit(labelsCount, side, anchorX, anchorY,
            SafeArea(screenW, screenH, 0, 0, 0, 0), density, fontScale, view.labelWidth())
        geometry = g
        view.place(g)
        return g
    }
    private val labelsCount: Int get() = view.rowCount

    fun beginPointer(x: Float, y: Float) = view.beginPointer(x, y)
    fun movePointer(x: Float, y: Float) = view.movePointer(x, y)
    fun endPointer(x: Float, y: Float, cancelled: Boolean) = view.endPointer(x, y, cancelled)
    fun close(then: () -> Unit) = view.close(then)
    fun setOutsideCallback(cb: () -> Unit) { /* lifecycle handled by service */ }
}
