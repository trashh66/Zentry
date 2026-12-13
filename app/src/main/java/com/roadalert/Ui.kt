package com.roadalert

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.CompoundButton
import android.widget.Switch
import android.widget.Button
import android.widget.TextView
import kotlin.math.min
import kotlin.math.max
import kotlin.math.sin
import android.os.SystemClock

/** Small UI helpers shared by the screens */

fun Context.dpi(v: Float) = (v * resources.displayMetrics.density).toInt()

fun Context.label(text: String, size: Float, color: Int = Zen.text, bold: Boolean = false) = TextView(this).apply {
    this.text = text; textSize = size; setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

fun Context.rounded(color: Int, radiusDp: Float = 16f) = GradientDrawable().apply { setColor(color); cornerRadius = dpi(radiusDp).toFloat() }

fun Context.bigButton(text: String, color: Int, onClick: () -> Unit) = Button(this).apply {
    this.text = text; isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
    typeface = Typeface.DEFAULT_BOLD
    background = gradient(if (color == RED) Zen.hot else if (color == GREEN) Zen.cool else intArrayOf(color, Zen.lilac), 14f)
    setTextColor(Zen.onAccent)
    setOnClickListener { onClick() }
}

val BG get() = Zen.night
val CARD get() = Zen.sheet2
val MUTED get() = Zen.sub
val RED = Color.rgb(255, 61, 110)
val BLUE = Color.rgb(74, 157, 255)
val AMBER = Color.rgb(255, 168, 107)
val GREEN = Color.rgb(35, 229, 177)

private fun c(hex: String) = Color.parseColor(hex)

/** A look for the whole app */
class Theme(
    val id: String,
    val label: String,
    val blurb: String,
    val night: Int, val sheet: Int, val sheetTop: Int, val sheet2: Int,
    val panelTop: Int, val panelBottom: Int,
    val text: Int, val sub: Int,
    val onAccent: Int,
    val cyan: Int, val aqua: Int, val pink: Int, val magenta: Int, val sunset: Int, val lilac: Int, val police: Int,
    val hot: IntArray, val cool: IntArray, val dusk: IntArray, val edge: IntArray,
    val rings: IntArray,
    val route: IntArray, val routeCasing: Int,
    val alarmRim: IntArray, val alarmFill: IntArray,
    val map: String,
    val bold: Typeface,
    val light: Boolean = false,
)

object Themes {
    private val condensed: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    val VICE = Theme("vice", "Vice", "Indigo glass, teal and hot pink, soft sunset gradients",
        night = Color.rgb(15, 10, 36), sheet = Color.rgb(24, 16, 54), sheetTop = Color.rgb(34, 22, 74), sheet2 = Color.rgb(44, 31, 92),
        panelTop = Color.rgb(36, 23, 78), panelBottom = Color.rgb(18, 11, 42),
        text = Color.rgb(247, 242, 255), sub = Color.rgb(179, 168, 214), onAccent = Color.WHITE,
        cyan = Color.rgb(45, 226, 213), aqua = Color.rgb(89, 196, 255), pink = c("#ff6fb5"), magenta = c("#ff3d9a"),
        sunset = c("#ffa06b"), lilac = c("#a98bff"), police = Color.rgb(74, 110, 255),
        hot = intArrayOf(c("#ff3d9a"), c("#ff6a8a"), c("#ffa06b")), cool = intArrayOf(Color.rgb(45, 226, 213), Color.rgb(89, 196, 255)),
        dusk = intArrayOf(Color.rgb(74, 110, 255), c("#a98bff")), edge = intArrayOf(Color.rgb(45, 226, 213), c("#a98bff"), c("#ff3d9a")),
        rings = intArrayOf(c("#ff5c8a"), c("#ffd36b"), c("#3df0a4")),
        route = intArrayOf(c("#ff2d95"), c("#ff6fb5"), c("#b98cff")), routeCasing = c("#3a0e3e"),
        alarmRim = intArrayOf(c("#ff3d9a"), c("#ff6a8a"), c("#ffa06b")), alarmFill = intArrayOf(Color.argb(244, 92, 22, 70), Color.argb(244, 48, 12, 52)),
        map = "auto", bold = condensed)

    val DARK = Theme("dark", "Dark", "Charcoal panels, white text, a calm blue accent",
        night = c("#0f1114"), sheet = c("#16191d"), sheetTop = c("#1d2126"), sheet2 = c("#262b31"),
        panelTop = c("#22262b"), panelBottom = c("#16191d"),
        text = c("#f3f5f7"), sub = c("#9aa3ad"), onAccent = Color.WHITE,
        cyan = c("#5aa9ff"), aqua = c("#7cc4ff"), pink = c("#ff7a7a"), magenta = c("#ff5252"), sunset = c("#ffb454"), lilac = c("#9aa3ad"), police = c("#4f7dff"),
        hot = intArrayOf(c("#2f6fe4"), c("#3d82f5")), cool = intArrayOf(c("#2a3038"), c("#343b44")),
        dusk = intArrayOf(c("#3a55d9"), c("#5a6cf0")), edge = intArrayOf(c("#3a4048"), c("#3a4048")),
        rings = intArrayOf(c("#ff6b6b"), c("#ffc145"), c("#4cd98a")),
        route = intArrayOf(c("#3d8bff"), c("#5aa9ff"), c("#8fc3ff")), routeCasing = c("#0c2246"),
        alarmRim = intArrayOf(c("#ff5252")), alarmFill = intArrayOf(Color.argb(244, 70, 20, 24), Color.argb(244, 44, 14, 18)),
        map = "dark", bold = condensed)

    val LIGHT = Theme("light", "Light", "White panels, dark text, a calm blue accent",
        night = c("#eef0f3"), sheet = c("#f7f8fa"), sheetTop = Color.WHITE, sheet2 = c("#e6e9ee"),
        panelTop = Color.WHITE, panelBottom = c("#f3f5f8"),
        text = c("#14171c"), sub = c("#5d6673"), onAccent = Color.WHITE,
        cyan = c("#1f6fe0"), aqua = c("#3b8cf0"), pink = c("#e5484d"), magenta = c("#d92d3a"), sunset = c("#e08a1e"), lilac = c("#6b7480"), police = c("#2f5be0"),
        hot = intArrayOf(c("#1f6fe0"), c("#3b8cf0")), cool = intArrayOf(c("#5d6673"), c("#76808c")),
        dusk = intArrayOf(c("#2f5be0"), c("#4b6ff0")), edge = intArrayOf(c("#cfd5dd"), c("#cfd5dd")),
        rings = intArrayOf(c("#e5484d"), c("#e09b1e"), c("#2fa868")),
        route = intArrayOf(c("#1f6fe0"), c("#3b8cf0"), c("#7fb2f5")), routeCasing = c("#0d3a80"),
        alarmRim = intArrayOf(c("#d92d3a")), alarmFill = intArrayOf(Color.argb(246, 255, 232, 232), Color.argb(246, 255, 214, 214)),
        map = "light", bold = condensed, light = true)

    val SCANNER = Theme("scanner", "Scanner", "80s dashboard: black, glowing red, amber read-outs, a sweeping scanner light",
        night = c("#050303"), sheet = c("#0d0808"), sheetTop = c("#160c0b"), sheet2 = c("#22110f"),
        panelTop = c("#1a0d0c"), panelBottom = c("#070404"),
        text = c("#ffe7df"), sub = c("#c98f7f"), onAccent = Color.WHITE,
        cyan = c("#ff2a1a"), aqua = c("#ffb000"), pink = c("#ff6a3d"), magenta = c("#ff1e12"), sunset = c("#ffb000"), lilac = c("#ff7a1a"), police = c("#ff2a1a"),
        hot = intArrayOf(c("#7a0000"), c("#ff1e12"), c("#7a0000")), cool = intArrayOf(c("#b36b00"), c("#ffb000")),
        dusk = intArrayOf(c("#5a0000"), c("#d41a10")), edge = intArrayOf(c("#3a0000"), c("#ff2a1a"), c("#3a0000")),
        rings = intArrayOf(c("#ff1e12"), c("#ff7a1a"), c("#ffb000")),
        route = intArrayOf(c("#ff1e12"), c("#ff5a1a"), c("#ffb000")), routeCasing = c("#2a0000"),
        alarmRim = intArrayOf(c("#ff1e12")), alarmFill = intArrayOf(Color.argb(246, 90, 0, 0), Color.argb(246, 40, 0, 0)),
        map = "scanner", bold = condensed)

    val CODE = Theme("code", "Code Rain", "Black terminal, phosphor-green code, monospace type",
        night = c("#000000"), sheet = c("#020803"), sheetTop = c("#041006"), sheet2 = c("#071a0a"),
        panelTop = c("#04120a"), panelBottom = c("#000402"),
        text = c("#c8ffc8"), sub = c("#4fbf63"), onAccent = c("#001a05"),
        cyan = c("#00ff41"), aqua = c("#7dff9a"), pink = c("#9dff6a"), magenta = c("#00ff41"), sunset = c("#b8ff3d"), lilac = c("#3dbb55"), police = c("#00cc33"),
        hot = intArrayOf(c("#00c832"), c("#00ff41")), cool = intArrayOf(c("#00702a"), c("#00a83a")),
        dusk = intArrayOf(c("#005c1c"), c("#00b33a")), edge = intArrayOf(c("#003b0f"), c("#00ff41"), c("#003b0f")),
        rings = intArrayOf(c("#00ff41"), c("#00b33a"), c("#006b22")),
        route = intArrayOf(c("#00ff41"), c("#00cc36"), c("#00802a")), routeCasing = c("#001a06"),
        alarmRim = intArrayOf(c("#ff3b3b")), alarmFill = intArrayOf(Color.argb(246, 50, 0, 0), Color.argb(246, 20, 0, 0)),
        map = "code", bold = mono)

    val ALL = listOf(VICE, DARK, LIGHT, SCANNER, CODE)

    @Volatile var current: Theme = VICE
        private set

    /** Reads the saved theme (call before building any screen) */
    fun load(ctx: Context) { current = byId(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("theme", "vice")) }
    fun set(ctx: Context, id: String) { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("theme", id).apply(); current = byId(id) }
    fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: VICE
}

/** The current theme's colours by job (see [Theme]) */
object Zen {
    private val t get() = Themes.current
    val night get() = t.night
    val sheet get() = t.sheet
    val sheetTop get() = t.sheetTop
    val sheet2 get() = t.sheet2
    val glass get() = Color.argb(236, Color.red(t.panelBottom), Color.green(t.panelBottom), Color.blue(t.panelBottom))
    val text get() = t.text
    val sub get() = t.sub
    val onAccent get() = t.onAccent
    val cyan get() = t.cyan
    val aqua get() = t.aqua
    val pink get() = t.pink
    val magenta get() = t.magenta
    val sunset get() = t.sunset
    val lilac get() = t.lilac
    val police get() = t.police

    val hot get() = t.hot
    val cool get() = t.cool
    val dusk get() = t.dusk
    val edge get() = t.edge
    val light get() = t.light
    val halo get() = if (t.light) Color.argb(200, 255, 255, 255) else Color.argb(200, 10, 6, 26)
}

val CONDENSED: Typeface get() = Themes.current.bold

/** Gradients need at least two colours */
fun twoColours(colors: IntArray): IntArray = when (colors.size) {
    0 -> intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT)
    1 -> intArrayOf(colors[0], colors[0])
    else -> colors
}

/** A rounded gradient, top-left to bottom-right unless told otherwise */
fun Context.gradient(colors: IntArray, radiusDp: Float = 16f, orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) =
    GradientDrawable(orientation, twoColours(colors)).apply { cornerRadius = dpi(radiusDp).toFloat() }

/** A round gradient (for icon buttons) */
fun Context.gradientDisc(colors: IntArray) = GradientDrawable(GradientDrawable.Orientation.TL_BR, twoColours(colors)).apply { shape = GradientDrawable.OVAL }

/** Dark indigo glass with a thin neon rim (teal into lilac into pink) */
fun Context.neonPanel(radiusDp: Float = 18f, rim: IntArray = Zen.edge, rimDp: Float = 1.5f,
                      fill: IntArray = glassFill(240),
                      radii: FloatArray? = null): Drawable {
    val d = resources.displayMetrics.density
    val r = radii?.map { it * d }?.toFloatArray() ?: FloatArray(8) { radiusDp * d }
    return NeonDrawable(r, rim, rimDp * d, fill)
}

/** Fill colours for see-through HUD glass, [alpha] 0..255 */
fun glassFill(alpha: Int): IntArray {
    val t = Themes.current
    return intArrayOf(withAlpha(t.panelTop, alpha), withAlpha(t.panelBottom, alpha))
}

fun withAlpha(color: Int, alpha: Int) = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

/** A rounded panel with a filled body and an outline */
class NeonDrawable(private val radii: FloatArray, private val rim: IntArray, private val rimPx: Float, private val fill: IntArray) : Drawable() {
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = rimPx }
    private val path = Path()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val h = rimPx / 2
        val box = RectF(b.left + h, b.top + h, b.right - h, b.bottom - h)
        path.reset()
        path.addRoundRect(box, radii.map { (it - h).coerceAtLeast(0f) }.toFloatArray(), Path.Direction.CW)
        fillP.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), twoColours(fill), null, Shader.TileMode.CLAMP)
        rimP.shader = if (rim.size > 1) LinearGradient(b.left.toFloat(), 0f, b.right.toFloat(), 0f, rim, null, Shader.TileMode.CLAMP) else null
        if (rim.size == 1) rimP.color = rim[0]
    }

    override fun draw(c: Canvas) {
        c.drawPath(path, fillP)
        if (rimPx > 0) c.drawPath(path, rimP)
    }

    override fun setAlpha(alpha: Int) { fillP.alpha = alpha; rimP.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { fillP.colorFilter = cf; rimP.colorFilter = cf; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    override fun getOutline(outline: android.graphics.Outline) {
        val b = bounds
        if (radii.toSet().size == 1) outline.setRoundRect(b, radii[0]) else outline.setRect(b)
        outline.alpha = 0.6f
    }
}

/** Plain glass (no rim) for small things like chips */
fun Context.glass(radiusDp: Float = 16f, color: Int = Zen.sheet2) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
    intArrayOf(Color.argb(Color.alpha(color), (Color.red(color) * 1.12).toInt().coerceAtMost(255), (Color.green(color) * 1.12).toInt().coerceAtMost(255), (Color.blue(color) * 1.08).toInt().coerceAtMost(255)), color)
).apply { cornerRadius = dpi(radiusDp).toFloat() }

/** Paints a TextView's letters with a horizontal gradient */
fun TextView.gradientText(colors: IntArray) {
    val w = paint.measureText(text.toString()).coerceAtLeast(1f)
    paint.shader = LinearGradient(0f, 0f, w, 0f, twoColours(colors), null, Shader.TileMode.CLAMP)
    invalidate()
}

@Suppress("DEPRECATION")
fun CompoundButton.vice() {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    if (this is Switch) {
        thumbTintList = ColorStateList(states, intArrayOf(Zen.magenta, Zen.sub))
        trackTintList = ColorStateList(states, intArrayOf(withAlpha(Zen.magenta, 150), withAlpha(Zen.sub, 90)))
    } else buttonTintList = ColorStateList(states, intArrayOf(Zen.magenta, Zen.sub))
    setTextColor(Zen.text)
}

/** The speedometer: a dark disc with a ring that fills teal-to-pink with your speed */
class SpeedGauge(ctx: Context) : View(ctx) {
    var kmh = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var limit: Int? = null; set(v) { field = v; invalidate() }
    var fill = -1f; set(v) { if (field != v) { field = v; invalidate() } }
    private var shown = 0f
    var over = false; set(v) { if (field != v) { field = v; invalidate() } }

    private val d = ctx.resources.displayMetrics.density
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = CONDENSED; textAlign = Paint.Align.CENTER }
    private val unit = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        val r = s / 2f * 0.80f
        if (over) {
            val t = (android.os.SystemClock.uptimeMillis() % 1100L) / 1100.0
            val pulse = (0.5 + 0.5 * kotlin.math.sin(t * 2 * Math.PI)).toFloat()
            val red = Color.rgb(255, 40, 70)
            val outer = s / 2f
            glow.shader = RadialGradient(cx, cy, outer, intArrayOf(withAlpha(red, (120 + 120 * pulse).toInt()), withAlpha(red, (60 + 80 * pulse).toInt()), Color.TRANSPARENT),
                floatArrayOf(r / outer * 0.9f, r / outer, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, outer, glow)
            disc.shader = RadialGradient(cx, cy - r * 0.4f, r * 1.4f, intArrayOf(Color.rgb(255, 70, 90), Color.rgb(200, 10, 40)), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, disc)
            rim.shader = null; rim.color = Color.WHITE; rim.strokeWidth = 5f * d
            c.drawCircle(cx, cy, r - rim.strokeWidth / 2, rim)
            num.color = Color.WHITE; unit.color = withAlpha(Color.WHITE, 220)
            postInvalidateOnAnimation()
        } else {
            disc.shader = RadialGradient(cx, cy * 0.8f, r, intArrayOf(Themes.current.panelTop, Themes.current.panelBottom), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, disc)
            rim.strokeWidth = 5f * d
            rim.strokeCap = Paint.Cap.ROUND
            val rr = r - rim.strokeWidth / 2
            val oval = RectF(cx - rr, cy - rr, cx + rr, cy + rr)
            rim.shader = null; rim.color = withAlpha(Zen.text, 38)
            c.drawCircle(cx, cy, rr, rim)
            val target = fill.coerceIn(0f, 1f).let { if (fill < 0f) 0f else it }
            shown += (target - shown) * 0.3f
            if (kotlin.math.abs(target - shown) < 0.004f) shown = target else postInvalidateOnAnimation()
            if (shown > 0.005f) {
                val sweep = SweepGradient(cx, cy, intArrayOf(Zen.cyan, Zen.lilac, Zen.magenta, Zen.cyan), floatArrayOf(0f, 0.4f, 0.8f, 1f))
                sweep.setLocalMatrix(android.graphics.Matrix().apply { setRotate(90f, cx, cy) })
                rim.shader = sweep
                c.drawArc(oval, 90f, 360f * shown, false, rim)
            }
            rim.strokeCap = Paint.Cap.BUTT
            num.color = Zen.text; unit.color = Zen.sub
        }
        num.textSize = r * 0.92f
        c.drawText(kmh.toString(), cx, cy + r * 0.24f, num)
        unit.textSize = r * 0.30f
        c.drawText(if (Units.now) "mph" else "km/h", cx, cy + r * 0.66f, unit)
    }
}

/** The speed limit sign */
class LimitSign(ctx: Context) : View(ctx) {
    var kmh = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var tag: String? = null; set(v) { if (field != v) { field = v; invalidate() } }
    private val d = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.rgb(226, 30, 60) }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = CONDENSED; textAlign = Paint.Align.CENTER; color = Color.BLACK }
    private val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 200, 0) }
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; color = Color.BLACK }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f; val r = s / 2f - d
        c.drawCircle(cx, cy, r, fill)
        ring.strokeWidth = r * 0.2f
        c.drawCircle(cx, cy, r - ring.strokeWidth / 2, ring)
        num.textSize = r * (if (kmh >= 100) 0.78f else 0.95f)
        c.drawText(kmh.toString(), cx, cy + num.textSize * 0.36f, num)
        val t = tag ?: return
        tagText.textSize = 9f * d
        val w = tagText.measureText(t) + 8 * d
        val box = RectF(cx - w / 2, cy + r - 7 * d, cx + w / 2, cy + r + 5 * d)
        c.drawRoundRect(box, 4 * d, 4 * d, tagBg)
        c.drawText(t, cx, box.bottom - 3 * d, tagText)
    }
}

/** A turn arrow (or the arrival flag), like a road sign */
class TurnIcon(ctx: Context) : View(ctx) {
    var turn: Turn = Turn.STRAIGHT
        set(v) { field = v; invalidate() }
    var color: Int = Zen.onAccent
        set(v) { field = v; stroke.color = v; fill.color = v; invalidate() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Zen.onAccent; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Zen.onAccent; style = Paint.Style.FILL }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        c.save()
        c.translate((width - s) / 2, (height - s) / 2)
        c.scale(s / 100f, s / 100f)
        stroke.strokeWidth = 11f
        if (turn == Turn.ARRIVE) {
            c.drawLine(32f, 90f, 32f, 12f, stroke)
            val flag = Path().apply { moveTo(36f, 14f); lineTo(80f, 26f); lineTo(36f, 40f); close() }
            c.drawPath(flag, fill)
            c.restore(); return
        }
        if (turn == Turn.STOP) { FuelGlyph.draw(c, fill, stroke); c.restore(); return }
        val mirror = turn in setOf(Turn.SLIGHT_LEFT, Turn.LEFT, Turn.SHARP_LEFT, Turn.UTURN)
        if (mirror) { c.translate(100f, 0f); c.scale(-1f, 1f) }
        val angle = when (turn) {
            Turn.STRAIGHT -> 0f
            Turn.SLIGHT_LEFT, Turn.SLIGHT_RIGHT -> 40f
            Turn.LEFT, Turn.RIGHT -> 90f
            Turn.SHARP_LEFT, Turn.SHARP_RIGHT -> 135f
            Turn.UTURN -> 180f
            Turn.ARRIVE, Turn.STOP -> 0f
        }
        val p = Path()
        if (turn == Turn.UTURN) {
            p.moveTo(64f, 92f); p.lineTo(64f, 44f)
            p.arcTo(RectF(30f, 22f, 64f, 56f), 0f, -180f)
            p.lineTo(30f, 60f)
            c.drawPath(p, stroke)
            head(c, 30f, 74f, 180f)
        } else {
            val bendY = if (angle == 0f) 50f else 54f
            p.moveTo(42f, 94f); p.lineTo(42f, bendY)
            val len = if (angle == 0f) 34f else 30f
            val rad = Math.toRadians(angle.toDouble())
            val ex = 42f + (len * kotlin.math.sin(rad)).toFloat()
            val ey = bendY - (len * kotlin.math.cos(rad)).toFloat()
            p.lineTo(ex, ey)
            c.drawPath(p, stroke)
            head(c, ex + (8 * kotlin.math.sin(rad)).toFloat(), ey - (8 * kotlin.math.cos(rad)).toFloat(), angle)
        }
        c.restore()
    }

    /** A filled triangle with its tip at (x, y), pointing [deg] clockwise from up */
    private fun head(c: Canvas, x: Float, y: Float, deg: Float) {
        c.save(); c.translate(x, y); c.rotate(deg)
        c.drawPath(Path().apply { moveTo(0f, -6f); lineTo(17f, 18f); lineTo(-17f, 18f); close() }, fill)
        c.restore()
    }
}

/** Two arrows on one spot */
class PoliceArrows(ctx: Context) : View(ctx) {
    var toward = 0.0
        set(v) { field = v; invalidate() }
    var facing = Double.NaN
        set(v) { field = v; invalidate() }

    var arrowColor = Zen.text
        set(v) { field = v; white.color = v; invalidate() }

    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Zen.text }
    private val magenta = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Zen.magenta }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }

    private val shape = Path().apply {
        moveTo(0f, -1f); lineTo(0.62f, 0.78f); lineTo(0f, 0.42f); lineTo(-0.62f, 0.78f); close()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f
        if (!facing.isNaN()) draw(c, cx, cy, r * 0.98f, facing, magenta)
        draw(c, cx + 1.5f, cy + 2f, r * 0.7f, toward, shadow)
        draw(c, cx, cy, r * 0.7f, toward, white)
    }

    private fun draw(c: Canvas, cx: Float, cy: Float, size: Float, deg: Double, p: Paint) {
        c.save(); c.translate(cx, cy); c.rotate(deg.toFloat()); c.scale(size, size)
        c.drawPath(shape, p)
        c.restore()
    }
}

@SuppressLint("SetTextI18n")
fun Context.routeBubble(minutes: String, tag: String?, selected: Boolean): Bitmap {
    val best = tag != null
    val d = resources.displayMetrics.density
    val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * d; typeface = Typeface.DEFAULT_BOLD; color = if (selected) Zen.onAccent else Zen.text }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d; typeface = Typeface.DEFAULT_BOLD; color = if (selected) withAlpha(Zen.onAccent, 230) else Zen.sub }
    val w = (maxOf(big.measureText(minutes), if (tag != null) small.measureText(tag) else 0f) + 22 * d).toInt()
    val h = ((if (best) 42 else 30) * d).toInt()
    val tail = 8 * d
    val bmp = Bitmap.createBitmap(w, (h + tail).toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        if (selected) shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), twoColours(Zen.hot), null, Shader.TileMode.CLAMP) else color = Zen.sheet2
    }
    val sh = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    c.drawRoundRect(RectF(1f, 2f, w - 1f, h.toFloat()), 10 * d, 10 * d, sh)
    c.drawRoundRect(RectF(0f, 0f, w - 1f, h - 2f), 10 * d, 10 * d, bg)
    c.drawPath(Path().apply { moveTo(w / 2f - tail, h - 3f); lineTo(w / 2f, h + tail - 1); lineTo(w / 2f + tail, h - 3f); close() }, bg)
    val x = 11 * d
    c.drawText(minutes, x, (if (best) 19 else 20) * d, big)
    if (tag != null) c.drawText(tag, x, 34 * d, small)
    return bmp
}

/** "15 min", "1 h 5 min" */
fun minutesText(sec: Double): String {
    val m = Math.round(sec / 60).toInt().coerceAtLeast(1)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

/** Distance as the turn banner shows it: "150 m", "1.2 km" */
fun turnDistance(m: Double): String = when {
    Units.now -> when {
        m >= 16_093 -> "${Math.round(m / 1609.344)} mi"
        m >= 160 -> "%.1f mi".format(java.util.Locale.US, m / 1609.344)
        else -> "${(Math.round(m * 3.28084 / 10) * 10).coerceAtLeast(10)} ft"
    }
    m >= 10_000 -> "${Math.round(m / 1000)} km"
    m >= 1000 -> "%.1f km".format(java.util.Locale.US, m / 1000)
    m >= 300 -> "${(Math.round(m / 50) * 50)} m"
    else -> "${(Math.round(m / 10) * 10).coerceAtLeast(10)} m"
}

@Suppress("DEPRECATION")
fun android.app.Activity.themeBars() {
    val light = Zen.light
    val decor = window.decorView
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        runCatching { (decor.windowInsetsController ?: window.insetsController)?.setSystemBarsAppearance(if (light) mask else 0, mask) }
            .onFailure { Logs.w("Screen", "couldn't set the bar colours", it) }
    } else {
        var f = window.decorView.systemUiVisibility
        f = if (light) f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        window.decorView.systemUiVisibility = f
    }
}

/** The Scanner theme's sweeping red light */
class ScannerBar(ctx: Context) : View(ctx) {
    private val lamp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = System.nanoTime()

    override fun onDraw(c: Canvas) {
        val n = 12
        val w = width.toFloat(); val h = height.toFloat()
        val gap = h * 0.6f
        val lw = (w - gap * (n - 1)) / n
        val t = ((System.nanoTime() - start) / 1e9 % 1.8) / 1.8
        val pos = ((1 - kotlin.math.cos(t * 2 * Math.PI)) / 2 * (n - 1)).toFloat()
        val r = h / 2
        for (i in 0 until n) {
            val glow = (1f - kotlin.math.abs(i - pos) / 2.6f).coerceIn(0f, 1f)
            val a = 50 + (205 * glow).toInt()
            lamp.color = Color.argb(a, 255, (30 + 50 * glow).toInt(), (18 * glow).toInt())
            val x = i * (lw + gap)
            c.drawRoundRect(x, 0f, x + lw, h, r, r, lamp)
        }
        postInvalidateOnAnimation()
    }
}

/** Code Rain theme: columns of green glyphs falling down a black panel */
class CodeRain(ctx: Context) : View(ctx) {
    private val glyphs = "01アイウエオカキクケコサシスセソタチツテト2345789ZXQ=+*<>".toCharArray()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val rnd = java.util.Random(7)
    private var heads = FloatArray(0)
    private var speeds = FloatArray(0)
    private var last = 0L

    override fun onDraw(c: Canvas) {
        val size = 12 * resources.displayMetrics.density
        p.textSize = size
        val cols = (width / size).toInt().coerceAtLeast(1)
        val rows = (height / size).toInt() + 1
        if (heads.size != cols) {
            heads = FloatArray(cols) { rnd.nextFloat() * rows * 2 - rows }
            speeds = FloatArray(cols) { 4f + rnd.nextFloat() * 8f }
        }
        val now = System.nanoTime()
        val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
        last = now
        for (i in 0 until cols) {
            heads[i] += speeds[i] * dt
            if (heads[i] - 14 > rows) heads[i] = -rnd.nextInt(rows + 1).toFloat()
            val head = heads[i].toInt()
            for (k in 0 until 14) {
                val row = head - k
                if (row < 0 || row >= rows) continue
                val a = if (k == 0) 255 else (190 * (1 - k / 14f)).toInt()
                p.color = if (k == 0) Color.argb(255, 200, 255, 200) else Color.argb(a, 0, 255, 65)
                val g = glyphs[((i * 31 + row * 17 + (now / 400_000_000L).toInt() * (if ((i + row) % 5 == 0) 1 else 0)) and 0x7fffffff) % glyphs.size]
                c.drawText(g.toString(), i * size, (row + 1) * size, p)
            }
        }
        postInvalidateOnAnimation()
    }
}

/** Every text box in the app */
fun android.widget.EditText.zenInput() {
    includeFontPadding = false
    gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
    if (background == null) setPadding(paddingLeft, 0, paddingRight, 0)
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val d = resources.displayMetrics.density
        textCursorDrawable = GradientDrawable().apply { setColor(Zen.cyan); setSize((2.2f * d).toInt().coerceAtLeast(2), 0) }
    }
    highlightColor = withAlpha(Zen.cyan, 90)
}

/** Equaliser bars for the music pill and player */
class MusicBars(ctx: Context) : View(ctx) {
    var delayMs = 0L
    private val n = 16
    private val shown = FloatArray(n)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val tick = Runnable { invalidate() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        paint.shader = LinearGradient(0f, h.toFloat(), 0f, 0f, intArrayOf(Zen.magenta, Zen.lilac, Zen.cyan), null, Shader.TileMode.CLAMP)
    }

    /** Something changed (playing or paused): make sure the bars are moving */
    fun wake() { removeCallbacks(tick); invalidate() }

    override fun onDraw(c: Canvas) {
        val src = Spectrum.levels(delayMs)
        val playing = Music.now?.playing == true
        val t = SystemClock.uptimeMillis() / 1000.0
        var moving = false
        for (i in 0 until n) {
            val target = when {
                src != null -> src[i]
                playing -> (0.30 + 0.22 * sin(t * 2.3 + i * 0.8) + 0.14 * sin(t * 3.9 + i * 1.7)).toFloat().coerceIn(0.05f, 0.9f)
                else -> 0f
            }
            shown[i] += (target - shown[i]) * if (target > shown[i]) 0.85f else 0.3f
            if (shown[i] > 0.01f || target > 0f) moving = true
        }
        val gap = context.dpi(2.5f).toFloat()
        val w = (width - gap * (n + 1)) / n
        val minH = context.dpi(2f).toFloat()
        val rad = w / 3
        for (i in 0 until n) {
            val h = max(minH, shown[i] * height)
            val x = gap + i * (w + gap)
            r.set(x, height - h, x + w, height.toFloat() + rad)
            c.drawRoundRect(r, rad, rad, paint)
        }
        if (moving && isShown) postOnAnimationDelayed(tick, 33)
    }

    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
}
