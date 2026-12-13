package com.roadalert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import java.io.File

/** You on the map: the theme's arrow */
object MeArrow {
    /** The car picture, as the user chose it (kept as is; turned and sized when drawn) */
    fun carFile(ctx: Context) = File(ctx.filesDir, "vehicle.png")

    fun usingCar(ctx: Context) = Prefs.meIcon(ctx) == "car" && carFile(ctx).exists()

    /** Changes when anything about the icon changes, so the map knows to redraw it */
    fun signature(ctx: Context) = listOf(Prefs.meIcon(ctx), Prefs.meGlow(ctx), Prefs.carFacing(ctx), Prefs.carSize(ctx),
        carFile(ctx).lastModified(), Themes.current.id).joinToString("|")

    fun bitmap(ctx: Context): Bitmap {
        if (usingCar(ctx)) runCatching { car(ctx) }.onSuccess { if (it != null) return it }
            .onFailure { Logs.w("Vehicle", "couldn't draw the car picture; using the arrow", it) }
        return arrow(ctx)
    }

    private fun arrow(ctx: Context): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val glow = Prefs.meGlow(ctx)
        val icon = (36 * d).toInt()
        val pad = if (glow) (10 * d).toInt() else 0
        val s = icon + 2 * pad
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = s / 2f
        val ir = icon / 2f
        if (glow) {
            p.color = withAlpha(Zen.cyan, 150)
            p.maskFilter = BlurMaskFilter(8 * d, BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(r, r, ir - 1 * d, p)
            p.maskFilter = null
        }
        p.color = Themes.current.sheet2; c.drawCircle(r, r, ir - 2 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f * d
        p.shader = android.graphics.SweepGradient(r, r, intArrayOf(Zen.cyan, Zen.lilac, Zen.magenta, Zen.cyan), null)
        c.drawCircle(r, r, ir - 3f * d, p)
        p.shader = null; p.color = Zen.text
        p.style = Paint.Style.FILL
        val o = pad.toFloat()
        val a = Path().apply {
            moveTo(o + ir, o + icon * 0.20f); lineTo(o + icon * 0.71f, o + icon * 0.73f); lineTo(o + ir, o + icon * 0.61f); lineTo(o + icon * 0.29f, o + icon * 0.73f); close()
        }
        c.drawPath(a, p)
        return b
    }

    /** Your car picture, sized and glowing as set */
    private fun car(ctx: Context): Bitmap? {
        val src = BitmapFactory.decodeFile(carFile(ctx).absolutePath) ?: return null
        val d = ctx.resources.displayMetrics.density
        val turn = (360 - Prefs.carFacing(ctx)) % 360
        val upright = if (turn == 0) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
        val lengthPx = Prefs.carSize(ctx) * d
        val k = lengthPx / upright.height
        val w = (upright.width * k).toInt().coerceAtLeast(1); val h = lengthPx.toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(upright, w, h, true)
        val glow = Prefs.meGlow(ctx)
        val pad = if (glow) (12 * d).toInt() else (2 * d).toInt()
        val side = maxOf(w, h) + 2 * pad
        val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val x = (side - w) / 2f; val y = (side - h) / 2f
        if (glow) {
            val shape = scaled.extractAlpha()
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(9 * d, BlurMaskFilter.Blur.OUTER) }
            p.color = withAlpha(Zen.cyan, 230); c.drawBitmap(shape, x, y, p)
            p.maskFilter = BlurMaskFilter(4 * d, BlurMaskFilter.Blur.OUTER)
            p.color = withAlpha(Zen.magenta, 200); c.drawBitmap(shape, x, y, p)
        } else {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(2.5f * d, BlurMaskFilter.Blur.OUTER); color = Color.argb(120, 0, 0, 0) }
            c.drawBitmap(scaled.extractAlpha(), x, y, p)
        }
        c.drawBitmap(scaled, x, y, null)
        return b
    }

    /** Saves the picture the user picked */
    fun saveCar(ctx: Context, uri: Uri): String? {
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return "That file isn't a picture Zentry can read"
        val trimmed = trim(bmp)
        val k = minOf(1f, 640f / maxOf(trimmed.width, trimmed.height))
        val out = if (k < 1f) Bitmap.createScaledBitmap(trimmed, (trimmed.width * k).toInt(), (trimmed.height * k).toInt(), true) else trimmed
        carFile(ctx).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Prefs.set(ctx, "carFacing", if (out.width > out.height) 270 else 0)
        Prefs.set(ctx, "meIcon", "car")
        if (!out.hasAlpha() || cornerOpaque(out)) return "Saved. It looks like the picture has a background: a PNG with a see-through background looks best."
        return null
    }

    /** Cuts away fully transparent edges */
    private fun trim(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        var l = w; var t = h; var r = -1; var bt = -1
        for (y in 0 until h) for (x in 0 until w) if (Color.alpha(px[y * w + x]) > 8) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y }
        if (r < l || bt < t) return b
        return Bitmap.createBitmap(b, l, t, r - l + 1, bt - t + 1)
    }

    private fun cornerOpaque(b: Bitmap) = listOf(b.getPixel(0, 0), b.getPixel(b.width - 1, 0), b.getPixel(0, b.height - 1), b.getPixel(b.width - 1, b.height - 1))
        .all { Color.alpha(it) > 240 }
}
