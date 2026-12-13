package com.roadalert

import android.app.Activity
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.EditText
import android.widget.SeekBar
import org.maplibre.android.maps.MapView

/** The press effect for every button in the app */
object PressFx {
    private const val SCALE = 0.95f
    private const val DIM = 0.62f
    private const val MIN_SHOWN_MS = 110L

    private var view: View? = null
    private var alpha0 = 1f
    private var downAt = 0L

    /** Call from an activity's dispatchTouchEvent, before the normal handling */
    fun onTouch(a: Activity, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                release(0)
                val root = a.window.decorView as? ViewGroup ?: return
                val t = find(root, e.rawX.toInt(), e.rawY.toInt(), a.resources.displayMetrics.let { it.widthPixels.toLong() * it.heightPixels }) ?: return
                view = t; alpha0 = t.alpha; downAt = e.eventTime
                t.animate().cancel()
                t.animate().scaleX(SCALE).scaleY(SCALE).alpha(alpha0 * DIM).setDuration(90).setInterpolator(AccelerateDecelerateInterpolator()).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release((MIN_SHOWN_MS - (e.eventTime - downAt)).coerceAtLeast(0))
        }
    }

    private fun release(wait: Long) {
        val v = view ?: return
        view = null
        val a = alpha0
        v.animate().cancel()
        v.animate().scaleX(1f).scaleY(1f).alpha(a).setStartDelay(wait).setDuration(150).setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction { v.scaleX = 1f; v.scaleY = 1f; v.alpha = a }.start()
    }

    /** The deepest tappable view under the finger */
    private fun find(g: ViewGroup, x: Int, y: Int, screenArea: Long): View? {
        for (i in g.childCount - 1 downTo 0) {
            val c = g.getChildAt(i)
            if (c.visibility != View.VISIBLE || c.alpha <= 0.01f || c is MapView) continue
            if (!hit(c, x, y)) continue
            if (c is ViewGroup) find(c, x, y, screenArea)?.let { return it }
            if ((c.isClickable || c.hasOnClickListeners()) && c.isEnabled && c !is SeekBar && c !is EditText &&
                c.width.toLong() * c.height < screenArea * 0.3) return c
            if (c.isClickable && c.width.toLong() * c.height >= screenArea * 0.3) return null
        }
        return null
    }

    private val r = Rect()
    private fun hit(v: View, x: Int, y: Int): Boolean {
        if (!v.getGlobalVisibleRect(r)) return false
        return r.contains(x, y)
    }
}
