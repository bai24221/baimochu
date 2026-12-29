package com.ylzy.autosign

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.concurrent.Executors

/** 把 dsh-go 原版 PetView / PetSprites / PetPack 接给 Java 服务。 */
class DshPetWidget(context: Context, private val id: String, private val cb: Callbacks) {
    interface Callbacks {
        fun onDrag(dx: Int, dy: Int)
        fun onDragEnd(velocityX: Float)
        fun onPoke(leftHalf: Boolean, x: Float, y: Float)
        fun onLongPress(rawX: Float, rawY: Float)
        fun onMenuMove(rawX: Float, rawY: Float)
        fun onMenuEnd(rawX: Float, rawY: Float, cancelled: Boolean)
        fun onSize(width: Int, height: Int)
    }
    interface Ready { fun onReady() }
    val view: PetView = PetView(context, object : PetView.Listener {
        override fun onDragStart() {}
        override fun onDrag(dx: Int, dy: Int) = cb.onDrag(dx, dy)
        override fun onDragEnd(velocityX: Float) = cb.onDragEnd(velocityX)
        override fun onDragCancel() {}
        override fun onPoke(leftHalf: Boolean, x: Float, y: Float) { cb.onPoke(leftHalf, x, y); react(leftHalf) }
        override fun onTap(leftHalf: Boolean) { /* 不跳转首页 */ }
        override fun onLongPress(rawX: Float?, rawY: Float?) { if (rawX != null && rawY != null) cb.onLongPress(rawX, rawY) }
        override fun onMenuMove(rawX: Float, rawY: Float) = cb.onMenuMove(rawX, rawY)
        override fun onMenuEnd(rawX: Float, rawY: Float, cancelled: Boolean) = cb.onMenuEnd(rawX, rawY, cancelled)
        override fun onShownChanged(shown: Boolean) {}
        override fun onBlendEnd() {}
    })
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var loaded: PetSprites.Loaded? = null
    private var anim: PetAnimation? = null
    private var index = 0
    private var reacting = false
    private val tick = object : Runnable {
        override fun run() {
            if (loaded == null || anim == null || reacting) return
            index++
            view.show(anim!!, index)
            main.postDelayed(this, 170)
        }
    }
    fun load(scale: Float, ready: Ready) {
        worker.execute {
            val sprites = PetSprites(view.context) { it.removePrefix("assets/") }
            val l = sprites.load(id, worker) { scale }
            try { l?.warmResident() } catch (_: Throwable) {}
            main.post {
                loaded = l
                if (l != null) {
                    view.setSprites(l)
                    anim = l.pack.primary(PetPack.IDLE, 0)
                    index = 0
                    l.request(anim!!) { view.show(anim!!, 0); main.postDelayed(tick, 170) }
                    cb.onSize(l.frames.rest.width, l.frames.rest.height)
                }
                ready.onReady()
            }
        }
    }
    private fun react(leftHalf: Boolean) {
        val l = loaded ?: return
        val name = when (id) {
            "deepy-whale" -> if (leftHalf) "react-left" else "react-right"
            "whale-girl" -> if (leftHalf) "poke-left" else "poke-right"
            "pink-fish" -> "poke"
            "fat-fish" -> "tap"
            "cursor-girl" -> "attention"
            else -> ""
        }
        val a = l.pack.animations[name] ?: return
        reacting = true
        main.removeCallbacks(tick)
        anim = a; index = 0
        l.request(a) {
            view.show(a, 0)
            val run = object : Runnable {
                override fun run() {
                    index++
                    if (index < a.frames.size) { view.show(a, index); main.postDelayed(this, 120) }
                    else {
                        reacting = false; anim = l.pack.primary(PetPack.IDLE, 0); index = 0
                        l.request(anim!!) { view.show(anim!!, 0); main.postDelayed(tick, 170) }
                    }
                }
            }
            main.postDelayed(run, 120)
        }
    }
    fun isLoaded(): Boolean = loaded != null
}
