package com.roadalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.RoundedCorner
import android.view.WindowInsets
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.heatmapDensity
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.lineProgress
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.HeatmapLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.circleBlur
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.heatmapColor
import org.maplibre.android.style.layers.PropertyFactory.heatmapIntensity
import org.maplibre.android.style.layers.PropertyFactory.heatmapOpacity
import org.maplibre.android.style.layers.PropertyFactory.heatmapRadius
import org.maplibre.android.style.layers.PropertyFactory.heatmapWeight
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineGradient
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.text.DateFormat
import java.text.NumberFormat
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

@SuppressLint("SetTextI18n")
class MapActivity : Activity() {
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        PressFx.onTouch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    companion object {
        private val HIDDEN_WHILE_PLANNING = setOf("heat", "cams", "fuel", "traffic", "traffic-lines", "rings", "explored")

        @Volatile var isOpen = false
            private set
        private const val CAR_AT = 0.70
        private const val MAX_ALERTS = 3
        @Volatile private var lastTravel = Double.NaN
        private const val REQ_VOICE = 7
        private const val REQ_PERMS = 1
        private const val REQ_BARS = 8
    }

    private enum class Screen { BROWSE, SEARCH, PLAN, NAV }
    private var screen = Screen.BROWSE

    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var look = MapLook.LIGHT
    private var heading = lastTravel
    private var follow = true
    private var lastSnap: LatLng? = null

    private var planTo: Place? = null
    private var planFrom: Place? = null
    private var sel = 0
    private var drawnRoute: RouteResult? = null

    private lateinit var root: FrameLayout
    private lateinit var topScrim: View
    private lateinit var fabRow: View
    private lateinit var topCol: LinearLayout
    private lateinit var menuRow: View
    private lateinit var planCard: View
    private lateinit var planFromText: TextView
    private lateinit var planToText: TextView
    private val avoidChips = ArrayList<Pair<String, TextView>>()
    private lateinit var navOptions: LinearLayout
    private lateinit var navOptionsNote: TextView
    private lateinit var turnCard: View
    private lateinit var turnIcon: TurnIcon
    private lateinit var turnDist: TextView
    private lateinit var turnRoad: TextView
    private lateinit var turnNotice: TextView
    private lateinit var thenBar: View
    private lateinit var thenIcon: TurnIcon
    private lateinit var alertCard: LinearLayout
    private lateinit var crowdBanner: TextView
    private var crowdHiddenUntil = 0L
    private lateinit var bottomCol: LinearLayout
    private lateinit var snack: LinearLayout
    private lateinit var snackText: TextView
    private lateinit var speedBox: LinearLayout
    private lateinit var fuelBtn: ImageView
    private var zoomShift = 0.0
    private var targetShown: Pair<Double, Double>? = null
    private var fuelShown: List<Station> = emptyList()
    private var fuelBusy = false
    private lateinit var speedGauge: SpeedGauge
    private lateinit var limitSign: LimitSign
    private lateinit var streetPill: TextView
    private lateinit var recentreBtn: ImageView
    private lateinit var voiceBtn: ImageView
    private lateinit var browseSheet: LinearLayout
    private lateinit var sheetMore: LinearLayout
    private lateinit var zoomPad: LinearLayout
    private var sheetOpen = true
    private var drivingMode = false
    private var stillSince = 0L
    private lateinit var driveBar: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var recentList: LinearLayout
    private lateinit var dbRow: View
    private lateinit var dbText: TextView
    private lateinit var planSheet: LinearLayout
    private lateinit var planBusy: LinearLayout
    private lateinit var planBusyText: TextView
    private lateinit var planBody: LinearLayout
    private lateinit var planTime: TextView
    private lateinit var planDist: TextView
    private lateinit var planVia: TextView
    private lateinit var planNote: TextView
    private lateinit var planTech: TextView
    private lateinit var saveBtn: TextView
    private lateinit var saveIcon: ImageView
    private lateinit var navBar: LinearLayout
    private lateinit var navEta: TextView
    private lateinit var navLeft: TextView
    private lateinit var overviewBtn: ImageView
    private lateinit var searchPanel: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var searchList: LinearLayout
    private lateinit var drawer: FrameLayout
    private lateinit var drawerBody: LinearLayout
    private var searchPurpose: String? = null
    private var undoId: Long? = null
    private var undoAction: (() -> Unit)? = null

    private var builtTheme: Theme = Themes.current

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        builtTheme = Themes.current
        isOpen = true
        goEdgeToEdge()
        MapLibre.getInstance(this)
        if (CameraDb.downloaded(this) && CameraDb.store == null) CameraDb.loadAsync(this) { runOnUiThread { if (!isDestroyed) refreshCams() } }

        mapView = MapView(this)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.apply {
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = true
                isCompassEnabled = false
                isLogoEnabled = false
                attributionGravity = Gravity.TOP or Gravity.END
                setAttributionMargins(0, insTop + dpi(8f), insRight + dpi(10f), 0)
            }
            val start = DriveService.state.fix?.let { LatLng(it.lat, it.lon) } ?: lastKnown()
            m.cameraPosition = CameraPosition.Builder()
                .target(start ?: regionCentre()).zoom(if (start != null) 15.0 else 7.0).build()
            loadStyle()
            m.addOnCameraIdleListener { refreshCams(); askCrowd(); refreshFuel(); refreshTraffic() }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE && follow) stopFollowing()
            }
            m.addOnCameraMoveListener { if (DriveService.state.result?.heading?.isNaN() != false) renderPolice() }
            m.addOnMapClickListener { onTap(it) }
            m.addOnMapLongClickListener { onLongPress(it); true }
        }

        buildUi()
        if (Trip.active) { Trip.plan?.let { planTo = Place(it.toName, "", it.toLat, it.toLon) }; setScreen(Screen.NAV) } else setScreen(Screen.BROWSE)
        askPermissions()
        offerCrashReport()
    }

    /** Choose the app's theme; the screen rebuilds in it straight away */
    private fun pickTheme() {
        val all = Themes.ALL
        AlertDialog.Builder(this).setTitle("Theme")
            .setSingleChoiceItems(all.map { "${it.label}  ·  ${it.blurb}" }.toTypedArray(), all.indexOf(Themes.current)) { d, i ->
                d.dismiss()
                if (all[i] !== Themes.current) applyTheme(all[i].id)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun applyTheme(id: String) {
        Themes.set(this, id)
        DriveService.refreshOverlay()
        closeDrawer()
        recreate()
    }

    /** If Zentry crashed last time, offer the report straight away */
    private fun offerCrashReport() {
        val name = Logs.unseenCrash(this) ?: return
        Logs.markSeen(this)
        AlertDialog.Builder(this).setTitle("Zentry crashed last time")
            .setMessage("A crash report was saved ($name). You can view or share it from Menu > Crash & error logs.")
            .setPositiveButton("Open logs") { _, _ -> startActivity(Intent(this, LogsActivity::class.java)) }
            .setNegativeButton("Later", null).show()
    }

    private fun card(color: Int = Zen.sheet, radius: Float = 18f) = GradientDrawable().apply { setColor(color); cornerRadius = dpi(radius).toFloat() }

    /** A drawn icon, tinted */
    private fun icon(res: Int, sizeDp: Float, tint: Int = Zen.text) = ImageView(this).apply {
        setImageResource(res); setColorFilter(tint)
        layoutParams = LinearLayout.LayoutParams(dpi(sizeDp), dpi(sizeDp))
    }

    /** A round button with an icon in the middle */
    private fun iconButton(res: Int, size: Float = 48f, colors: IntArray? = null, tint: Int = Zen.onAccent, iconDp: Float = 24f, onClick: () -> Unit) =
        ImageView(this).apply {
            setImageResource(res); setColorFilter(tint)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dpi((size - iconDp) / 2)
            setPadding(pad, pad, pad, pad)
            background = if (colors != null) gradientDisc(colors) else neonPanel(size / 2, rimDp = 0f, fill = glassFill(225))
            elevation = dpi(4f).toFloat()
            layoutParams = LinearLayout.LayoutParams(dpi(size), dpi(size))
            setOnClickListener { onClick() }
        }

    /** A flat icon you tap (no circle), with some room around it */
    private fun tapIcon(res: Int, sizeDp: Float = 24f, tint: Int = Zen.text, onClick: () -> Unit) = icon(res, sizeDp, tint).apply {
        val pad = dpi(12f)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(dpi(sizeDp + 24f), dpi(sizeDp + 24f))
        setOnClickListener { onClick() }
    }

    private fun dot(color: Int, ring: Int, sizeDp: Float) = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setStroke(dpi(2f), ring) }
        layoutParams = LinearLayout.LayoutParams(dpi(sizeDp), dpi(sizeDp)).apply { marginEnd = dpi(12f) }
    }

    private fun buildUi() {
        root = FrameLayout(this)
        root.addView(mapView)
        topScrim = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(withAlpha(Zen.night, 170), withAlpha(Zen.night, 0)))
        }
        root.addView(topScrim, FrameLayout.LayoutParams(-1, dpi(40f), Gravity.TOP))

        topCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        menuRow = LinearLayout(this).apply {
            addView(iconButton(R.drawable.ic_menu, 48f, tint = Zen.text) { openDrawer() })
        }
        topCol.addView(menuRow)
        topCol.addView(buildPlanCard())
        topCol.addView(buildTurnCard())
        alertCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dpi(6f).toFloat()
            setPadding(dpi(6f), dpi(4f), dpi(14f), dpi(4f))
            visibility = View.GONE
        }
        topCol.addView(alertCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(8f) })
        crowdBanner = label("", 13.5f, Zen.text, bold = true).apply {
            background = neonPanel(16f, rimDp = 1.4f, fill = glassFill(230))
            setPadding(dpi(14f), dpi(9f), dpi(14f), dpi(9f))
            compoundDrawablePadding = dpi(8f)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon(R.drawable.ic_police, 18f, Zen.sunset).drawable, null, null, null)
            visibility = View.GONE
            setOnClickListener { crowdProblemDialog() }
        }
        topCol.addView(crowdBanner, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dpi(8f) })
        root.addView(topCol, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dpi(10f), dpi(10f), dpi(10f), 0) })

        bottomCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        snack = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = neonPanel(16f)
            setPadding(dpi(14f), dpi(6f), dpi(6f), dpi(6f))
            snackText = label("", 14f)
            addView(snackText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("UNDO", 14f, Zen.cyan, bold = true).apply {
                setPadding(dpi(12f), dpi(8f), dpi(10f), dpi(8f))
                setOnClickListener {
                    val a = undoAction
                    undoAction = null; undoId = null; snack.visibility = View.GONE
                    a?.invoke()
                }
            })
            visibility = View.GONE
        }
        bottomCol.addView(snack, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dpi(10f), 0, dpi(10f), dpi(8f)) })
        fabRow = buildFabRow()
        bottomCol.addView(fabRow, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dpi(10f), 0, dpi(10f), dpi(10f)) })
        bottomCol.addView(buildBrowseSheet(), LinearLayout.LayoutParams(-1, -2))
        driveBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(20f), 0, dpi(20f), dpi(14f))
            addView(iconButton(R.drawable.ic_search, 50f, Zen.cool, Zen.onAccent, 22f) { openSearch(null) })
            visibility = View.GONE
        }
        bottomCol.addView(driveBar, LinearLayout.LayoutParams(-1, -2))
        bottomCol.addView(buildPlanSheet(), LinearLayout.LayoutParams(-1, -2))
        val bar = buildNavBar()
        bottomCol.addView(navOptions, LinearLayout.LayoutParams(-1, -2))
        bottomCol.addView(bar, LinearLayout.LayoutParams(-1, -2))
        root.addView(bottomCol, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        bottomCol.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop && screen == Screen.NAV && follow) mapView.post { followNav(0) }
        }

        buildMusicPill()
        root.addView(buildMusicPlayer(), FrameLayout.LayoutParams(-1, -1))
        root.addView(buildSearchPanel(), FrameLayout.LayoutParams(-1, -1))
        root.addView(buildDrawer(), FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins -> applyInsets(ins); ins }
        layoutForScreen()
    }

    private fun buildPlanCard(): View {
        planFromText = label("Your location", 15f, Zen.text).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        planToText = label("", 15f, Zen.text, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(dot(Zen.cyan, Color.WHITE, 11f))
                addView(planFromText)
                setPadding(0, dpi(8f), 0, dpi(8f))
            })
            addView(View(context).apply { setBackgroundColor(withAlpha(Zen.text, 40)) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dpi(22f) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(dot(Zen.magenta, Color.WHITE, 11f))
                addView(planToText)
                setPadding(0, dpi(8f), 0, dpi(8f))
            })
        }
        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = neonPanel(18f)
            elevation = dpi(4f).toFloat()
            setPadding(dpi(4f), dpi(4f), dpi(8f), dpi(4f))
            addView(tapIcon(R.drawable.ic_back) { closePlan() })
            addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            addView(tapIcon(R.drawable.ic_swap) { swapEnds() })
        }
        planCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(box)
            addView(avoidRow(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(8f) })
        }
        return planCard
    }

    /** Fun route plus the three "avoid" chips */
    private fun avoidRow(): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((key, name) in Nav.ROUTE_CHIPS) {
            val chip = label(name, 13.5f, Zen.text, bold = true).apply {
                setPadding(dpi(14f), dpi(8f), dpi(14f), dpi(8f))
                setShadowLayer(dpi(3f).toFloat(), 0f, 0f, Zen.halo)
                elevation = dpi(3f).toFloat()
                setOnClickListener { toggleAvoid(key) }
            }
            avoidChips += key to chip
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dpi(8f); topMargin = dpi(2f); bottomMargin = dpi(4f) })
        }
        styleAvoid()
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun styleAvoid() {
        for ((key, chip) in avoidChips) {
            val on = Nav.avoid(this, key)
            chip.background = if (on) gradient(Zen.hot, 18f, GradientDrawable.Orientation.LEFT_RIGHT)
                else neonPanel(18f, rimDp = 1.4f, fill = glassFill(225))
            chip.setTextColor(if (on) Zen.onAccent else Zen.text)
        }
    }

    private fun toggleAvoid(key: String) {
        Nav.setAvoid(this, key, !Nav.avoid(this, key))
        styleAvoid()
        when (screen) {
            Screen.PLAN -> replan()
            Screen.NAV -> { replanTrip(); showNavOptions(true) }
            else -> {}
        }
    }

    private fun buildTurnCard(): View {
        turnIcon = TurnIcon(this)
        turnDist = label("", 34f, Zen.text, bold = true).apply { typeface = CONDENSED; includeFontPadding = false }
        turnRoad = label("", 19f, Zen.cyan, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val tile = FrameLayout(this).apply {
            background = gradient(Zen.hot, 16f)
            val p = dpi(9f); setPadding(p, p, p, p)
            addView(turnIcon, FrameLayout.LayoutParams(-1, -1))
        }
        val main = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = neonPanel(22f, rimDp = 1.6f, fill = glassFill(160))
            setPadding(dpi(12f), dpi(12f), dpi(16f), dpi(12f))
            addView(tile, LinearLayout.LayoutParams(dpi(68f), dpi(68f)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpi(14f), 0, 0, 0)
                addView(turnDist); addView(turnRoad)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        turnNotice = label("", 16f, Zen.text, bold = true).apply {
            setPadding(dpi(16f), dpi(8f), dpi(16f), dpi(8f))
            visibility = View.GONE
        }
        thenIcon = TurnIcon(this).apply { color = Zen.text }
        thenBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = neonPanel(rimDp = 1.2f, radii = floatArrayOf(0f, 0f, 0f, 0f, 14f, 14f, 14f, 14f), fill = glassFill(160))
            setPadding(dpi(16f), dpi(5f), dpi(16f), dpi(7f))
            addView(label("then", 14f, Zen.sub))
            addView(thenIcon, LinearLayout.LayoutParams(dpi(24f), dpi(24f)).apply { marginStart = dpi(8f) })
        }
        turnCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dpi(6f).toFloat()
            addView(main, LinearLayout.LayoutParams(-1, -2))
            if (Themes.current === Themes.SCANNER) addView(ScannerBar(context), LinearLayout.LayoutParams(-1, dpi(5f)).apply { setMargins(dpi(22f), dpi(5f), dpi(22f), 0) })
            addView(turnNotice, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(6f) })
            addView(thenBar, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dpi(16f) })
        }
        return turnCard
    }

    private fun buildFabRow(): View {
        speedGauge = SpeedGauge(this).apply { elevation = dpi(4f).toFloat() }
        limitSign = LimitSign(this).apply { elevation = dpi(6f).toFloat(); visibility = View.GONE }
        val badge = FrameLayout(this).apply {
            clipChildren = false
            addView(speedGauge, FrameLayout.LayoutParams(dpi(84f), dpi(84f), Gravity.BOTTOM or Gravity.START))
            addView(limitSign, FrameLayout.LayoutParams(dpi(44f), dpi(44f), Gravity.TOP or Gravity.END))
        }
        speedBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            addView(badge, LinearLayout.LayoutParams(dpi(112f), dpi(100f)))
            visibility = View.INVISIBLE
        }
        fuelBtn = iconButton(R.drawable.ic_fuel, 54f, Zen.hot, Zen.onAccent, 28f) { refill() }.apply { visibility = View.GONE }
        zoomPad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = neonPanel(24f, rimDp = 0f, fill = glassFill(225))
            elevation = dpi(4f).toFloat()
            fun key(res: Int, by: Int) = icon(res, 22f, Zen.text).apply {
                val pad = dpi(13f); setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(dpi(48f), dpi(48f))
                setOnClickListener { zoomBy(by) }
            }
            addView(key(R.drawable.ic_add, 1))
            addView(View(context).apply { setBackgroundColor(withAlpha(Zen.text, 50)) }, LinearLayout.LayoutParams(dpi(28f), 1).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(key(R.drawable.ic_remove, -1))
        }
        streetPill = label("", 15f, Zen.text, bold = true).apply {
            background = neonPanel(20f, rimDp = 1.2f, fill = glassFill(175))
            setPadding(dpi(16f), dpi(8f), dpi(16f), dpi(8f))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            maxWidth = resources.displayMetrics.widthPixels - dpi(40f)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        recentreBtn = iconButton(R.drawable.ic_navigate, 48f, null, Zen.cyan, 22f) {
            follow = true; recentreBtn.visibility = View.GONE
            mapView.removeCallbacks(resumeFollow)
            if (screen == Screen.NAV) followNav(900) else {
                map?.cameraPosition?.zoom?.let { if (it < 15) map?.animateCamera(CameraUpdateFactory.zoomTo(15.0), 300) }
                orientCamera(700)
            }
        }.apply { visibility = View.GONE }
        voiceBtn = iconButton(R.drawable.ic_voice_full, 48f, null, Zen.cyan, 22f) { cycleVoice() }
        showVoiceMode()
        val police = iconButton(R.drawable.ic_police, 62f, Zen.dusk, Zen.onAccent, 30f) { markPolice() }
        val row = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            addView(speedBox)
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(voiceBtn, LinearLayout.LayoutParams(dpi(48f), dpi(48f)).apply { bottomMargin = dpi(10f) })
                addView(recentreBtn, LinearLayout.LayoutParams(dpi(48f), dpi(48f)).apply { bottomMargin = dpi(10f) })
                addView(zoomPad, LinearLayout.LayoutParams(dpi(48f), -2).apply { bottomMargin = dpi(12f) })
                addView(fuelBtn, LinearLayout.LayoutParams(dpi(54f), dpi(54f)).apply { bottomMargin = dpi(12f) })
                addView(police)
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row, LinearLayout.LayoutParams(-1, -2))
            addView(streetPill, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dpi(12f); bottomMargin = dpi(4f) })
        }
    }

    private fun sheetBg() = neonPanel(rimDp = 1.5f, radii = floatArrayOf(24f, 24f, 24f, 24f, 0f, 0f, 0f, 0f),
        fill = intArrayOf(Zen.sheetTop, Zen.sheet))

    private fun buildBrowseSheet(): View {
        val where = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(16f, if (Zen.light) Zen.sheet2 else Zen.night)
            setPadding(dpi(14f), 0, dpi(4f), 0)
            addView(icon(R.drawable.ic_search, 22f, Zen.cyan).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dpi(12f) })
            addView(label("Where to?", 17f, Zen.text, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tapIcon(R.drawable.ic_mic, 22f) { voiceSearch() })
            setOnClickListener { openSearch(null) }
        }
        chipRow = LinearLayout(this)
        recentList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dbText = label("", 13f, Zen.text)
        dbRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(12f, Zen.sheet2)
            setPadding(dpi(12f), dpi(8f), dpi(8f), dpi(8f))
            addView(dbText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("Get", 14f, Zen.cyan, bold = true).apply { setPadding(dpi(12f), dpi(6f), dpi(8f), dpi(6f)); setOnClickListener { downloadDb() } })
            visibility = View.GONE
        }
        sheetMore = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(10f) })
            addView(dbRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(10f) })
            addView(recentList)
        }
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop * 2
        browseSheet = object : LinearLayout(this) {
            private var downY = 0f
            private var dragging = false
            /** A vertical swipe anywhere on the sheet */
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downY = e.y; dragging = false }
                    MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(e.y - downY) > slop) dragging = true
                }
                return dragging
            }
            @android.annotation.SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downY = e.y; return true }
                    MotionEvent.ACTION_UP -> {
                        val dy = e.y - downY
                        if (dy > slop) setSheetOpen(false) else if (dy < -slop) setSheetOpen(true) else if (!dragging && downY < dpi(34f)) setSheetOpen(!sheetOpen)
                        dragging = false
                    }
                }
                return true
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg()
            setPadding(dpi(14f), dpi(8f), dpi(14f), dpi(10f))
            addView(View(context).apply { background = gradient(Zen.edge, 3f, GradientDrawable.Orientation.LEFT_RIGHT) }, LinearLayout.LayoutParams(dpi(38f), dpi(4f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dpi(10f) })
            addView(where, LinearLayout.LayoutParams(-1, dpi(52f)))
            addView(sheetMore, LinearLayout.LayoutParams(-1, -2))
        }
        return browseSheet
    }

    private fun placeChip(iconRes: Int, text: String, onClick: () -> Unit, onLong: (() -> Unit)? = null, tint: Int = Zen.text) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = glass(18f)
        setPadding(dpi(12f), dpi(8f), dpi(if (text.isEmpty()) 12f else 14f), dpi(8f))
        addView(icon(iconRes, 18f, tint))
        if (text.isNotEmpty()) addView(label(text, 14f, Zen.text, bold = true).apply { setPadding(dpi(8f), 0, 0, 0) })
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dpi(8f) }
    }

    private fun renderBrowse() {
        chipRow.removeAllViews()
        val saved = Places.saved(this)
        val home = saved.firstOrNull { it.kind == "home" }
        val work = saved.firstOrNull { it.kind == "work" }
        chipRow.addView(placeChip(R.drawable.ic_home, "Home", { if (home != null) planRoute(home) else openSearch("home") }, home?.let { { placeMenu(it) } }, Zen.cyan))
        chipRow.addView(placeChip(R.drawable.ic_work, "Work", { if (work != null) planRoute(work) else openSearch("work") }, work?.let { { placeMenu(it) } }, Zen.lilac))
        for (p in saved.filter { it.kind == "fav" }) chipRow.addView(placeChip(R.drawable.ic_star, p.name, { planRoute(p) }, { placeMenu(p) }, Zen.sunset))
        chipRow.addView(placeChip(R.drawable.ic_add, "", { openSearch("fav") }, tint = Zen.pink))

        recentList.removeAllViews()
        val recent = Places.recent(this).take(3)
        if (recent.isNotEmpty()) recentList.addView(label("Recent", 14f, Zen.sub, bold = true).apply { setPadding(dpi(2f), dpi(12f), 0, dpi(2f)) })
        for (p in recent) recentList.addView(placeRow(p, onClick = { planRoute(p) }, onLong = { placeMenu(p) }))

        val db = !CameraDb.downloaded(this)
        dbRow.visibility = if (db) View.VISIBLE else View.GONE
        if (db) dbText.text = if (CameraDb.busy) "Downloading speed cameras…" else "Get the speed camera database (2 MB)"
    }

    private fun placeRow(p: Place, onClick: () -> Unit, onLong: (() -> Unit)? = null) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpi(2f), dpi(10f), dpi(2f), dpi(10f))
        addView(icon(p.icon, 20f, Zen.lilac).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dpi(16f) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(p.name, 16f, Zen.text).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (p.address.isNotBlank()) addView(label(p.address, 13f, Zen.sub).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        here()?.let { h -> addView(label(Units.distance(this@MapActivity, Geo.distance(h.latitude, h.longitude, p.lat, p.lon)), 13f, Zen.sub)) }
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }

    private fun placeMenu(p: Place) {
        val saved = p.kind != "recent"
        val items = if (saved) listOf("Go there", "Rename", "Remove") else listOf("Go there", "Save as Home", "Save as Work", "Save to favourites", "Remove from recent")
        AlertDialog.Builder(this).setTitle(p.name).setItems(items.toTypedArray()) { _, i ->
            when (items[i]) {
                "Go there" -> planRoute(p)
                "Rename" -> rename(p)
                "Remove" -> { Places.remove(this, p); renderBrowse() }
                "Save as Home" -> { Places.save(this, Place("Home", p.name, p.lat, p.lon, "home")); renderBrowse() }
                "Save as Work" -> { Places.save(this, Place("Work", p.name, p.lat, p.lon, "work")); renderBrowse() }
                "Save to favourites" -> { Places.save(this, Place(p.name, p.address, p.lat, p.lon, "fav")); renderBrowse() }
                "Remove from recent" -> { Places.removeRecent(this, p); renderBrowse() }
            }
        }.show()
    }

    private fun rename(p: Place) {
        val box = EditText(this).apply { setText(p.name); setSingleLine(); zenInput() }
        AlertDialog.Builder(this).setTitle("Name").setView(box)
            .setPositiveButton("Save") { _, _ ->
                Places.remove(this, p)
                Places.save(this, Place(box.text.toString().trim().ifEmpty { p.name }, p.address, p.lat, p.lon, p.kind))
                renderBrowse()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun buildPlanSheet(): View {
        planBusyText = label("", 15f, Zen.text)
        planBusy = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ProgressBar(context).apply { isIndeterminate = true; indeterminateTintList = android.content.res.ColorStateList.valueOf(Zen.magenta) }, LinearLayout.LayoutParams(dpi(28f), dpi(28f)).apply { marginEnd = dpi(12f) })
            addView(planBusyText, LinearLayout.LayoutParams(0, -2, 1f))
            setPadding(0, dpi(10f), 0, dpi(14f))
        }
        planTime = label("", 34f, Zen.cyan, bold = true).apply { typeface = CONDENSED }
        planDist = label("", 17f, Zen.sub)
        planVia = label("", 15f, Zen.text).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        planNote = label("", 14f, Zen.sub)
        planTech = label("", 12f, Zen.sub).apply { visibility = View.GONE }
        saveBtn = label("Save", 16f, Zen.text, bold = true)
        saveIcon = icon(R.drawable.ic_star_outline, 20f, Zen.text).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dpi(8f) }
        val save = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = neonPanel(26f, rimDp = 1.2f)
            addView(saveIcon); addView(saveBtn)
            setOnClickListener { saveDestination() }
        }
        val go = label("Go now", 17f, Zen.onAccent, bold = true).apply {
            gravity = Gravity.CENTER
            background = gradient(Zen.hot, 26f, GradientDrawable.Orientation.LEFT_RIGHT)
            elevation = dpi(3f).toFloat()
            setOnClickListener { startNav() }
        }
        planBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.BOTTOM
                addView(planTime)
                addView(planDist.apply { setPadding(dpi(10f), 0, 0, dpi(4f)) })
            })
            addView(planVia, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(2f) })
            addView(planNote, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(4f) })
            addView(planTech, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(6f) })
            addView(LinearLayout(context).apply {
                addView(save, LinearLayout.LayoutParams(0, dpi(52f), 1f))
                addView(go, LinearLayout.LayoutParams(0, dpi(52f), 1.6f).apply { marginStart = dpi(10f) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(14f) })
        }
        planSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBg()
            setPadding(dpi(18f), dpi(16f), dpi(18f), dpi(14f))
            addView(planBusy)
            addView(planBody)
        }
        return planSheet
    }

    private fun buildNavBar(): View {
        navEta = label("", 28f, Zen.text, bold = true).apply { gravity = Gravity.CENTER; typeface = CONDENSED; includeFontPadding = false }
        navLeft = label("", 14f, Zen.sub).apply { gravity = Gravity.CENTER }
        overviewBtn = iconButton(R.drawable.ic_overview, 50f, Zen.cool, Zen.onAccent, 22f) { toggleOverview() }
        navBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(10f), dpi(10f), dpi(10f), dpi(10f))
            addView(iconButton(R.drawable.ic_close, 50f, Zen.hot, Zen.onAccent, 22f) { endNav() })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(navEta); addView(navLeft)
                setOnClickListener { showNavOptions(navOptions.visibility != View.VISIBLE) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(context), LinearLayout.LayoutParams(dpi(50f), 1))
        }
        navOptionsNote = label("Changes re-plan the rest of your trip", 12.5f, Zen.sub)
        navOptions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = neonPanel(22f, rimDp = 1.4f, fill = glassFill(200))
            setPadding(dpi(14f), dpi(12f), dpi(8f), dpi(12f))
            addView(label("ROUTE OPTIONS", 12f, Zen.cyan, bold = true).apply { setPadding(0, 0, 0, dpi(8f)) })
            addView(avoidRow(), LinearLayout.LayoutParams(-1, -2))
            addView(navOptionsNote, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(8f) })
            visibility = View.GONE
        }
        return navBar
    }

    private fun buildSearchPanel(): View {
        searchBox = EditText(this).apply {
            hint = "Where to?"
            setHintTextColor(Zen.sub); setTextColor(Zen.text); textSize = 17f
            background = null; isSingleLine = true
            zenInput()
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_SEARCH || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { runSearch(); true } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (s.isNullOrBlank()) { searchGen++; showSearchSuggestions() } else typeAhead() }
            })
        }
        searchList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16f), dpi(4f), dpi(16f), dpi(16f)) }
        searchPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradient(intArrayOf(Zen.sheetTop, Zen.night), 0f, GradientDrawable.Orientation.TOP_BOTTOM)
            isClickable = true
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = neonPanel(16f, rimDp = 1.3f)
                setPadding(dpi(4f), 0, dpi(4f), 0)
                addView(tapIcon(R.drawable.ic_back) { closeSearch() })
                addView(searchBox, LinearLayout.LayoutParams(0, -1, 1f))
                addView(tapIcon(R.drawable.ic_mic, 22f) { voiceSearch() })
            }, LinearLayout.LayoutParams(-1, dpi(54f)).apply { setMargins(dpi(12f), dpi(12f), dpi(12f), dpi(4f)) })
            addView(avoidRow(), LinearLayout.LayoutParams(-1, -2).apply { setMargins(dpi(12f), dpi(8f), dpi(12f), 0) })
            addView(ScrollView(context).apply { addView(searchList) }, LinearLayout.LayoutParams(-1, 0, 1f))
            visibility = View.GONE
        }
        return searchPanel
    }

    private fun setScreen(s: Screen) {
        screen = s
        fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        show(menuRow, s == Screen.BROWSE)
        show(planCard, s == Screen.PLAN)
        show(turnCard, s == Screen.NAV)
        show(browseSheet, s == Screen.BROWSE && !drivingMode)
        show(driveBar, s == Screen.BROWSE && drivingMode)
        showZoom()
        show(planSheet, s == Screen.PLAN)
        show(navBar, s == Screen.NAV)
        if (s != Screen.NAV) navOptions.visibility = View.GONE
        show(searchPanel, s == Screen.SEARCH)
        if (s != Screen.NAV) streetPill.visibility = View.GONE
        if (s == Screen.BROWSE) renderBrowse()
        tripLabels()
        renderPolice()
        renderCrowdBanner()
        placeMusic()
        if (s != Screen.BROWSE && s != Screen.NAV) closePlayer()
    }

    private fun openSearch(purpose: String?) {
        searchPurpose = purpose
        searchBox.hint = when (purpose) { "home" -> "Set Home: search an address"; "work" -> "Set Work: search an address"; "fav" -> "Save a place: search"; else -> "Where to?" }
        searchBox.setText("")
        setScreen(Screen.SEARCH)
        showSearchSuggestions()
        searchBox.requestFocus()
        searchBox.post { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(searchBox, 0) }
    }

    private fun closeSearch() {
        hideKeyboard()
        setScreen(if (planTo != null && Nav.plan != null) Screen.PLAN else Screen.BROWSE)
    }

    private fun hideKeyboard() = (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(searchBox.windowToken, 0)

    private fun showSearchSuggestions() {
        searchList.removeAllViews()
        if (searchPurpose == null) {
            val saved = Places.saved(this)
            if (saved.isNotEmpty()) {
                searchList.addView(label("Saved", 14f, Zen.sub, bold = true).apply { setPadding(dpi(2f), dpi(12f), 0, 0) })
                for (p in saved) searchList.addView(placeRow(p, { pick(p) }, { placeMenu(p) }))
            }
            val recent = Places.recent(this)
            if (recent.isNotEmpty()) {
                searchList.addView(label("Recent", 14f, Zen.sub, bold = true).apply { setPadding(dpi(2f), dpi(12f), 0, 0) })
                for (p in recent) searchList.addView(placeRow(p, { pick(p) }, { placeMenu(p) }))
            }
        } else {
            searchList.addView(label("Search, or go back and long-press the map.", 14f, Zen.sub).apply { setPadding(dpi(2f), dpi(14f), 0, 0) })
        }
    }

    private var searchGen = 0
    private val typeAheadRun = Runnable { suggestNow() }

    /** As you type: your saved and recent places that match at once */
    private fun typeAhead() {
        mapView.removeCallbacks(typeAheadRun)
        val q = searchBox.text.toString().trim()
        if (q.isEmpty()) return
        showTyped(q, null, busy = q.length >= 3)
        if (q.length >= 3) mapView.postDelayed(typeAheadRun, 350)
    }

    private fun suggestNow() {
        val q = searchBox.text.toString().trim()
        if (q.length < 3 || screen != Screen.SEARCH) return
        val gen = ++searchGen
        val near = here() ?: map?.cameraPosition?.target
        thread(name = "suggest") {
            val found = runCatching { Nav.suggest(q, near?.latitude, near?.longitude) }.getOrNull()
            runOnUiThread {
                if (isDestroyed || screen != Screen.SEARCH || gen != searchGen) return@runOnUiThread
                showTyped(q, found ?: emptyList(), busy = false, failed = found == null)
            }
        }
    }

    private fun showTyped(q: String, online: List<Place>?, busy: Boolean, failed: Boolean = false) {
        searchList.removeAllViews()
        val words = q.lowercase().split(' ').filter { it.isNotBlank() }
        fun hit(p: Place) = "${p.name} ${p.address}".lowercase().let { t -> words.all { t.contains(it) } }
        val mine = (Places.saved(this) + Places.recent(this)).filter(::hit).distinctBy { "${it.name}|${it.address}" }.take(4)
        for (p in mine) searchList.addView(placeRow(p, { pick(p) }))
        online?.filter { o -> mine.none { it.same(o) && it.name == o.name } }?.forEach { p -> searchList.addView(placeRow(p, { pick(p) })) }
        val note = when {
            busy -> "Looking…"
            failed -> "Couldn't get suggestions: press search to try"
            online != null && online.isEmpty() && mine.isEmpty() -> "No suggestions: press search to look further"
            else -> null
        }
        note?.let { searchList.addView(label(it, 14f, Zen.sub).apply { setPadding(dpi(2f), dpi(14f), 0, 0) }) }
    }

    private fun runSearch() {
        val q = searchBox.text.toString().trim()
        if (q.isEmpty()) return
        searchGen++
        mapView.removeCallbacks(typeAheadRun)
        hideKeyboard()
        searchList.removeAllViews()
        searchList.addView(label("Searching…", 15f, Zen.sub).apply { setPadding(dpi(2f), dpi(14f), 0, 0) })
        val near = here() ?: map?.cameraPosition?.target
        val gen = searchGen
        thread(name = "search") {
            val found = runCatching { Nav.search(q, near?.latitude, near?.longitude) }
            runOnUiThread {
                if (isDestroyed || screen != Screen.SEARCH || gen != searchGen) return@runOnUiThread
                searchList.removeAllViews()
                found.onFailure { searchList.addView(label("Search failed: ${it.message}", 15f, Zen.sub).apply { setPadding(dpi(2f), dpi(14f), 0, 0) }) }
                found.onSuccess { list ->
                    if (list.isEmpty()) searchList.addView(label("Nothing found for \"$q\"", 15f, Zen.sub).apply { setPadding(dpi(2f), dpi(14f), 0, 0) })
                    for (p in list) searchList.addView(placeRow(p, { pick(p) }))
                }
            }
        }
    }

    /** A search result or suggestion was tapped */
    private fun pick(p: Place) {
        hideKeyboard()
        when (val purpose = searchPurpose) {
            null -> planRoute(p)
            else -> {
                val name = when (purpose) { "home" -> "Home"; "work" -> "Work"; else -> p.name }
                val addr = if (purpose == "fav") p.address else listOf(p.name, p.address).filter { it.isNotBlank() }.joinToString(", ")
                Places.save(this, Place(name, addr, p.lat, p.lon, purpose))
                Toast.makeText(this, "Saved $name", Toast.LENGTH_SHORT).show()
                searchPurpose = null
                setScreen(Screen.BROWSE)
            }
        }
    }

    private fun voiceSearch() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Where to?")
        try {
            @Suppress("DEPRECATION") startActivityForResult(i, REQ_VOICE)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No voice input on this phone", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK) return
        val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        if (screen != Screen.SEARCH) openSearch(searchPurpose)
        searchBox.setText(text)
        searchBox.setSelection(text.length)
        runSearch()
    }

    private fun planRoute(to: Place, from: Place? = null) {
        planTo = to
        planFrom = from
        sel = 0
        setScreen(Screen.PLAN)
        planToText.text = to.name
        planFromText.text = from?.name ?: "Your location"
        styleAvoid()
        val start = from?.let { LatLng(it.lat, it.lon) } ?: here()
        if (start == null) {
            showPlanError("Your location isn't known yet. Allow location, or long-press the map for a start point.")
            return
        }
        if (Nav.busy) { showPlanBusy("Still working on the last route…"); return }
        showPlanBusy("Planning the route…")
        clearRouteLayers()
        source("ends")?.setGeoJson(FeatureCollection.fromFeatures(listOf(
            Feature.fromGeometry(Point.fromLngLat(to.lon, to.lat)).apply { addStringProperty("k", "e") },
        )))
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().include(start).include(LatLng(to.lat, to.lon)).build(),
            dpi(50f), dpi(170f), dpi(50f), dpi(260f)), 700)
        Nav.plan(this, start.latitude, start.longitude, to.lat, to.lon, to.name,
            progress = { msg -> runOnUiThread { if (!isDestroyed && screen == Screen.PLAN) planBusyText.text = msg } },
            done = { plan, err ->
                runOnUiThread {
                    if (isDestroyed || planTo !== to) return@runOnUiThread
                    if (plan != null) {
                        showPlan(plan); drawPlan(plan, fit = true)
                        if (plan.isFun) DriveService.say(this, Lines.funRoute())
                    } else showPlanError(err ?: "Couldn't plan a route.")
                }
            })
    }

    private fun replan() { planTo?.let { planRoute(it, planFrom) } }

    private fun swapEnds() {
        val to = planTo ?: return
        val from = planFrom ?: here()?.let { Place("Your location", "", it.latitude, it.longitude, "here") } ?: return
        planRoute(from, to)
    }

    private fun closePlan() {
        Nav.plan = null
        planTo = null; planFrom = null
        clearRouteLayers()
        setScreen(Screen.BROWSE)
    }

    private fun showPlanBusy(msg: String) {
        planBusy.visibility = View.VISIBLE; planBody.visibility = View.GONE
        planBusy.getChildAt(0).visibility = View.VISIBLE
        planBusy.setOnClickListener(null); planBusy.isClickable = false
        planBusyText.text = msg
    }

    private fun showPlanError(msg: String) {
        planBusy.getChildAt(0).visibility = View.GONE
        planBusy.visibility = View.VISIBLE; planBody.visibility = View.GONE
        planBusy.getChildAt(0).visibility = View.GONE
        planBusyText.text = "$msg\nTap here to try again."
        planBusy.setOnClickListener { replan() }
    }

    private fun showPlan(p: Nav.Plan) {
        planBusy.visibility = View.GONE; planBody.visibility = View.VISIBLE
        val routes = p.routes
        if (sel >= routes.size) sel = 0
        val r = routes[sel]
        planTime.text = minutesText(r.seconds)
        planDist.text = Units.distance(this, r.meters)
        val arrive = DateFormat.getTimeInstance(DateFormat.SHORT).format(System.currentTimeMillis() + (r.seconds * 1000).toLong())
        val via = p.via(r)
        planVia.text = if (via.isNotEmpty()) "Via $via" else "Arrive $arrive"
        val notes = ArrayList<String>()
        notes += when {
            p.isFun && sel == 0 -> {
                val bendy = FunRoute.windingMeters(p.graph, r.path)
                val extra = r.seconds - p.fastestSec
                "Fun route · ${Units.distance(this, bendy)} of winding road" + (if (extra >= 60) " · +${minutesText(extra)} on the fastest" else "") + " · arrive $arrive"
            }
            p.isFun -> "Fastest route · ${minutesText(p.main.seconds - r.seconds)} quicker · arrive $arrive"
            sel == 0 -> (if (Nav.funRoute(this)) "No winding roads nearby, fastest shown · " else "Fastest route · ") + "arrive $arrive"
            else -> "${minutesText(r.seconds - p.main.seconds)} slower · arrive $arrive"
        }
        val store = CameraDb.store
        if (store != null) {
            val n = p.camsOn(r).size
            notes += if (n == 0) "no cameras" else if (n == 1) "1 camera" else "$n cameras"
        }
        val passes = if (r === p.main) p.traffic?.passes else Traffic.effect(this, p.graph)?.on(r.path)
        if (passes != null && passes.isNotEmpty()) notes += "passes " + plural(passes.size, "traffic incident") +
            " (" + passes.groupingBy { it.label }.eachCount().entries.take(3).joinToString { (k, v) -> if (v > 1) "$v × $k".lowercase() else k.lowercase() } + ")"
        val t = p.traffic
        if (r === p.main && t != null && t.avoided > 0) notes += "avoids " + plural(t.avoided, "incident") + if (t.closuresAvoided > 0) " incl. " + plural(t.closuresAvoided, "closure") else ""
        val police = WzSabre.alerts.count { a -> a.kind == CrowdKind.POLICE && nearRoute(p.graph, r, a.lat, a.lon) }
        if (police > 0) notes += "$police police reported on route"
        val avoiding = Nav.AVOID_KEYS.filter { Nav.avoid(this, it.first) }.map { it.second.lowercase() }
        if (avoiding.isNotEmpty()) notes += "avoiding " + avoiding.joinToString(" and ")
        if (routes.size > 1) notes += "tap a grey route to compare"
        planNote.text = notes.joinToString(" · ")
        showSaved(Places.isSaved(this, p.toLat, p.toLon))
        val tech = Nav.mode(this) == Nav.Mode.COMPARE || Prefs.showExplored(this)
        planTech.visibility = if (tech) View.VISIBLE else View.GONE
        if (tech) planTech.text = techText(p)
    }

    private fun plural(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"

    private fun nearRoute(g: RoadGraph, r: RouteResult, lat: Double, lon: Double): Boolean {
        var k = 0
        while (k < r.path.size) { val i = r.path[k]; if (Geo.distance(lat, lon, g.lat[i], g.lon[i]) < 120) return true; k += 2 }
        return false
    }

    private fun techText(p: Nav.Plan): String {
        val nf = NumberFormat.getIntegerInstance()
        val r = p.main
        val o = p.other
        val sb = StringBuilder()
        if (o != null) {
            val ratio = if (r.explored > 0) o.explored.toDouble() / r.explored else 0.0
            sb.append("Dijkstra explored ${nf.format(o.explored)} junctions in ${"%.0f".format(o.millis)} ms; ")
            sb.append("A* ${nf.format(r.explored)} in ${"%.0f".format(r.millis)} ms (${"%.1f".format(ratio)}× less work)")
            sb.append(if (kotlin.math.abs(o.seconds - r.seconds) < 0.5) ". Same route time" else ". Times differ")
        } else sb.append("${r.algorithm.label}: ${nf.format(r.explored)} junctions explored in ${"%.0f".format(r.millis)} ms")
        if (p.builtIn) sb.append(" · roads from the built-in map in ${p.downloadMs} ms")
        else if (p.bytes > 0) sb.append(" · roads ${"%.1f".format(p.bytes / 1e6)} MB")
        return sb.toString()
    }

    private fun showSaved(on: Boolean) {
        saveBtn.text = if (on) "Saved" else "Save"
        saveIcon.setImageResource(if (on) R.drawable.ic_star else R.drawable.ic_star_outline)
        saveIcon.setColorFilter(if (on) Color.rgb(255, 200, 60) else Zen.text)
    }

    private fun saveDestination() {
        val p = Nav.plan ?: return
        val to = planTo ?: return
        if (Places.isSaved(this, p.toLat, p.toLon)) { Toast.makeText(this, "Already saved", Toast.LENGTH_SHORT).show(); return }
        val opts = arrayOf("Save to favourites", "Save as Home", "Save as Work")
        AlertDialog.Builder(this).setTitle(to.name).setItems(opts) { _, i ->
            val kind = listOf("fav", "home", "work")[i]
            val name = when (kind) { "home" -> "Home"; "work" -> "Work"; else -> to.name }
            Places.save(this, Place(name, if (kind == "fav") to.address else to.name, to.lat, to.lon, kind))
            showSaved(true)
        }.show()
    }

    private fun startNav() {
        val p = Nav.plan ?: return
        val to = planTo ?: return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { askPermissions(); return }
        if (!DriveService.state.running) startAlerts()
        Places.addRecent(this, to)
        Trip.start(p, p.routes.getOrElse(sel) { p.main })
        follow = true
        recentreBtn.visibility = View.GONE
        setScreen(Screen.NAV)
        drawTrip(full = true)
        renderNav()
        followNav(900)
    }

    /** Tap the arrival time while driving */
    private fun showNavOptions(on: Boolean) {
        navOptions.removeCallbacks(hideNavOptions)
        navOptions.visibility = if (on) View.VISIBLE else View.GONE
        if (on) navOptions.postDelayed(hideNavOptions, 15_000)
    }

    private val hideNavOptions = Runnable { navOptions.visibility = View.GONE }

    /** Plans the rest of the trip again from where you are, with the current options */
    private fun replanTrip() {
        val p = Trip.plan ?: return
        val f = DriveService.state.fix
        if (f == null) { navOptionsNote.text = "Waiting for GPS: the new options apply when it re-routes"; return }
        if (Nav.busy) { navOptionsNote.text = "Still working on a route…"; return }
        navOptionsNote.text = "Updating the route…"
        val before = Trip.route?.let { r -> r.path.size to r.seconds }
        Nav.plan(this, f.lat, f.lon, p.toLat, p.toLon, p.toName, progress = {}, alternatives = false, done = { np, err ->
            runOnUiThread {
                if (isDestroyed || !Trip.active) return@runOnUiThread
                if (np == null) { navOptionsNote.text = "Couldn't update the route: ${err ?: "unknown error"}"; return@runOnUiThread }
                Trip.start(np, np.main)
                drawTrip(full = true); renderNav()
                val same = before != null && np.main.path.size == before.first && kotlin.math.abs(np.main.seconds - before.second) < 20
                navOptionsNote.text = if (same) "Still the best route with these options" else "New route: ${minutesText(np.main.seconds)} to go"
            }
        })
    }

    private fun endNav() {
        val plan = Trip.plan; val route = Trip.route; val stop = Trip.stop; val to = planTo
        Trip.stop()
        Nav.plan = null
        planTo = null; planFrom = null
        drawnRoute = null
        lastSnap = null
        clearRouteLayers()
        setScreen(Screen.BROWSE)
        map?.let { m ->
            val at = here() ?: m.cameraPosition.target ?: return@let
            m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(at).zoom(15.0).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()), 800)
        }
        refreshMe()
        if (plan != null && route != null) showUndo("Trip ended") {
            Nav.plan = plan; planTo = to
            Trip.start(plan, route, stop, driving = true)
            follow = true
            recentreBtn.visibility = View.GONE
            setScreen(Screen.NAV)
            drawTrip(full = true)
            renderNav()
            followNav(900)
        }
    }

    private var overview = false

    private fun toggleOverview() {
        overview = !overview
        overviewBtn.setImageResource(if (overview) R.drawable.ic_navigate else R.drawable.ic_overview)
        if (overview) {
            follow = false
            val r = Trip.route ?: return
            val g = Trip.plan?.graph ?: return
            val b = LatLngBounds.Builder()
            for (i in r.path) b.include(LatLng(g.lat[i], g.lon[i]))
            here()?.let { b.include(it) }
            runCatching {
                map?.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), dpi(40f), topCol.height + dpi(30f), dpi(40f), bottomCol.height + dpi(20f)), 900)
            }
        } else { follow = true; recentreBtn.visibility = View.GONE; followNav(900) }
    }

    private fun showRecentre() { if (screen != Screen.SEARCH) recentreBtn.visibility = View.VISIBLE }

    /** You moved the map: stop following */
    private fun stopFollowing() {
        follow = false; showRecentre()
        mapView.removeCallbacks(resumeFollow)
        if (screen == Screen.NAV) mapView.postDelayed(resumeFollow, 10_000)
    }

    private val resumeFollow = Runnable {
        if (screen == Screen.NAV && !overview && !isDestroyed) { follow = true; recentreBtn.visibility = View.GONE; followNav(900) }
    }

    /** The re-route note under the banner */
    private fun showNotice() {
        val msg = Trip.notice
        if (msg == null || System.currentTimeMillis() > Trip.noticeUntil) { turnNotice.visibility = View.GONE; return }
        turnNotice.text = msg
        turnNotice.textSize = if (Trip.noticeBig) 17f else 15f
        turnNotice.background = if (Trip.noticeBig) gradient(Zen.hot, 16f, GradientDrawable.Orientation.LEFT_RIGHT)
            else neonPanel(16f, rimDp = 1.2f, fill = glassFill(170))
        turnNotice.setTextColor(if (Trip.noticeBig) Zen.onAccent else Zen.text)
        turnNotice.visibility = View.VISIBLE
        turnNotice.removeCallbacks(hideNotice)
        turnNotice.postDelayed(hideNotice, (Trip.noticeUntil - System.currentTimeMillis()).coerceAtLeast(0) + 50)
    }
    private val hideNotice = Runnable { if (System.currentTimeMillis() >= Trip.noticeUntil) turnNotice.visibility = View.GONE }

    /** The turn banner, arrival time and street name, from where the trip says you are */
    private fun renderNav() {
        if (Trip.arrived) {
            Toast.makeText(this, "You've arrived: ${Trip.plan?.toName ?: ""}", Toast.LENGTH_LONG).show()
            endNav(); return
        }
        val n = Trip.now
        if (Trip.route !== drawnRoute) drawTrip(full = true)
        showNotice()
        if (n == null) {
            turnIcon.turn = Turn.STRAIGHT
            turnDist.text = if (Trip.rerouting) "Re-routing…" else "Waiting for GPS…"
            turnRoad.text = Trip.plan?.toName ?: ""
            thenBar.visibility = View.GONE
            val r = Trip.route
            if (r != null) { navEta.text = eta(r.seconds); navLeft.text = "${minutesText(r.seconds)} • ${Units.distance(this, r.meters)}" }
            return
        }
        val next = n.next
        turnIcon.turn = next?.turn ?: Turn.STRAIGHT
        turnDist.text = if (Trip.rerouting) "Re-routing…" else turnDistance(n.nextM)
        turnRoad.text = when {
            next == null -> ""
            next.turn == Turn.ARRIVE -> Trip.plan?.toName ?: "Destination"
            next.road.isNotEmpty() -> next.road
            else -> next.turn.verb
        }
        thenBar.visibility = if (n.then != null) View.VISIBLE else View.GONE
        n.then?.let { thenIcon.turn = it.turn }
        navEta.text = eta(n.remainingSec)
        navLeft.text = "${minutesText(n.remainingSec)} • ${Units.distance(this, n.remainingM)}"
        streetPill.text = n.road
        streetPill.visibility = if (n.road.isNotEmpty() && n.where.offRouteM < 40) View.VISIBLE else View.GONE
        lastSnap = if (n.where.offRouteM < 30) LatLng(n.where.lat, n.where.lon) else DriveService.state.fix?.let { LatLng(it.lat, it.lon) }
        roadBearing = if (n.where.offRouteM < 30) roadBearingAt(n.where) else Double.NaN
        drawTrip(full = false)
        refreshMe()
        if (follow) followNav(900)
    }

    private var roadBearing = Double.NaN

    private fun roadBearingAt(w: RouteTracker.Where): Double {
        val g = Trip.plan?.graph ?: return Double.NaN
        val path = Trip.route?.path ?: return Double.NaN
        var k = (w.segment + 1).coerceAtMost(path.size - 1)
        while (k < path.size - 1 && Geo.distance(w.lat, w.lon, g.lat[path[k]], g.lon[path[k]]) < 15.0) k++
        if (Geo.distance(w.lat, w.lon, g.lat[path[k]], g.lon[path[k]]) < 1.0) return Double.NaN
        return Geo.bearing(w.lat, w.lon, g.lat[path[k]], g.lon[path[k]])
    }

    private fun eta(sec: Double) = DateFormat.getTimeInstance(DateFormat.SHORT).format(System.currentTimeMillis() + (sec * 1000).toLong())

    /** Heading-up, tilted, you in the lower part of the screen; closer in when slow */
    private fun showZoom() {
        zoomPad.visibility = if (screen == Screen.BROWSE && !drivingMode && sheetOpen) View.GONE else View.VISIBLE
    }

    private fun setSheetOpen(open: Boolean) {
        if (open == sheetOpen) return
        sheetOpen = open
        android.transition.TransitionManager.beginDelayedTransition(bottomCol, android.transition.AutoTransition().setDuration(180))
        sheetMore.visibility = if (open) View.VISIBLE else View.GONE
        showZoom()
    }

    /** Over 10 km/h with no trip on, the "Where to?" sheet goes */
    private fun updateDrivingMode(f: Fix?) {
        val kmh = (DriveService.state.result?.speedMps ?: f?.speedMps)?.takeIf { !it.isNaN() }?.times(3.6) ?: 0.0
        val now = System.currentTimeMillis()
        if (kmh >= 3) stillSince = now
        val want = when {
            f == null || !DriveService.state.running -> false
            kmh > 10 -> true
            drivingMode && now - stillSince < 120_000 -> true
            else -> false
        }
        if (want == drivingMode) return
        drivingMode = want
        if (screen == Screen.BROWSE) {
            android.transition.TransitionManager.beginDelayedTransition(bottomCol, android.transition.AutoTransition().setDuration(200))
            browseSheet.visibility = if (want) View.GONE else View.VISIBLE
            driveBar.visibility = if (want) View.VISIBLE else View.GONE
        }
        showZoom()
        placeMusic()
    }

    /** + and −: on a trip while following you, the driving view zooms */
    private fun zoomBy(by: Int) {
        val m = map ?: return
        if (screen == Screen.NAV && follow) {
            val base = m.cameraPosition.zoom - zoomShift
            zoomShift = (zoomShift + by).coerceIn(4.0 - base, 19.0 - base)
            followNav(250)
        } else m.animateCamera(CameraUpdateFactory.zoomBy(by.toDouble()), 250)
    }

    /** The petrol station you're heading to */
    private fun showFuelTarget() {
        val st = Trip.stop?.let { it.lat to it.lon }
            ?: planTo?.takeIf { it.kind == "fuel" && screen != Screen.BROWSE }?.let { it.lat to it.lon }
        if (st == targetShown) return
        targetShown = st
        source("fuel-target")?.setGeoJson(FeatureCollection.fromFeatures(
            if (st == null) emptyList() else listOf(Feature.fromGeometry(Point.fromLngLat(st.second, st.first)))))
    }

    /** Map padding that keeps you low on the screen */
    private fun carPadding(): Pair<Double, Double> {
        val h = mapView.height.toDouble()
        return h * (2 * CAR_AT - 1) to 0.0
    }

    private fun followNav(ms: Int) {
        val m = map ?: return
        val at = lastSnap ?: DriveService.state.fix?.let { LatLng(it.lat, it.lon) } ?: lastKnown() ?: Trip.plan?.let { LatLng(it.fromLat, it.fromLon) } ?: return
        val kmh = (DriveService.state.fix?.speedMps?.takeIf { !it.isNaN() } ?: 0.0) * 3.6
        val zoom = (when { kmh < 35 -> 16.4; kmh < 65 -> 15.9; kmh < 90 -> 15.4; else -> 14.9 } + zoomShift).coerceIn(4.0, 19.0)
        val (top, bottom) = carPadding()
        val pos = CameraPosition.Builder().target(at).zoom(zoom).tilt(55.0)
            .bearing(if (heading.isNaN()) m.cameraPosition.bearing else heading)
            .padding(0.0, top, 0.0, bottom).build()
        if (ms > 0) m.animateCamera(CameraUpdateFactory.newCameraPosition(pos), ms) else m.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
    }

    /** One row of the alert list */
    private class AlertItem(
        val lat: Double, val lon: Double, val distanceM: Double,
        val toward: Double, val facing: Double,
        val title: String, val sub: String, val eta: String, val close: Boolean, val police: Boolean,
    )

    /** The list at the top, like Highway Radar's */
    private fun renderPolice() {
        refreshTraffic()
        val s = DriveService.state
        val r = s.result
        val items = ArrayList<AlertItem>()
        if (screen != Screen.SEARCH && r != null) {
            val moving = !r.heading.isNaN()
            val ref = if (moving) 0.0 else (map?.cameraPosition?.bearing ?: 0.0)
            for (p in r.around) {
                val eta = when {
                    p.etaSec != null -> "in ${Police.eta(p.etaSec)}"
                    moving && kotlin.math.abs(Police.signed(p.relBearing)) > 110 -> "behind"
                    else -> ""
                }
                items += AlertItem(p.lat, p.lon, p.distanceM, p.relBearing - ref, if (p.relFacing.isNaN()) Double.NaN else p.relFacing - ref,
                    p.heading, listOf(p.ageText, p.street).filter { it.isNotBlank() }.joinToString(" · "), eta,
                    close = p.etaSec != null && p.distanceM < 800, police = true)
            }
            val f = s.fix
            val hz = r.ahead.firstOrNull { it.kind != "police" && it.kind != "mobile_camera" }
            if (hz != null && f != null) {
                val b = Geo.bearing(f.lat, f.lon, hz.lat, hz.lon)
                val toward = if (moving) b - r.heading else b - ref
                val sub = listOfNotNull(hz.limitKmh?.let { "Limit $it" }, hz.detail.takeIf { it.isNotBlank() }).joinToString(" · ")
                val eta = if (r.speedMps > 2) "in ${Police.eta(hz.distanceM / r.speedMps)}" else ""
                items += AlertItem(hz.lat, hz.lon, hz.distanceM, toward, Double.NaN, hz.title, sub, eta, close = r.overspeed, police = false)
            }
            if (f != null && moving && Traffic.enabled(this)) {
                val now = System.currentTimeMillis()
                Traffic.incidents.asSequence().filter { kotlin.math.abs(it.lat - f.lat) < 0.02 && kotlin.math.abs(it.lon - f.lon) < 0.025 }
                    .map { it to Geo.distance(f.lat, f.lon, it.lat, it.lon) }
                    .filter { (inc, d) -> d < 2000 && inc.activeAt(now) && Geo.angleDiff(Geo.bearing(f.lat, f.lon, inc.lat, inc.lon), r.heading) <= 40 }
                    .minByOrNull { it.second }?.let { (inc, d) ->
                        val closed = inc.closedAt(now)
                        val sub = listOfNotNull(if (closed) "Closed" else null, inc.road.ifBlank { null }, inc.limitKmh.takeIf { it > 0 }?.let { "Limit $it" }).joinToString(" · ")
                        val eta = if (r.speedMps > 2) "in ${Police.eta(d / r.speedMps)}" else ""
                        items += AlertItem(inc.lat, inc.lon, d, Geo.bearing(f.lat, f.lon, inc.lat, inc.lon) - r.heading, Double.NaN,
                            inc.title, sub, eta, close = closed && d < 800, police = false)
                    }
            }
        }
        items.sortWith(compareBy<AlertItem>({ !it.police }, { it.distanceM }))
        val shown = items.take(MAX_ALERTS)
        alertCard.removeAllViews()
        if (shown.isEmpty() || screen == Screen.PLAN) alertCard.visibility = View.GONE else {
            alertCard.visibility = View.VISIBLE
            for ((i, it) in shown.withIndex()) {
                if (i > 0) alertCard.addView(View(this).apply { background = gradient(intArrayOf(withAlpha(Zen.cyan, 70), withAlpha(Zen.magenta, 10)), 0f, GradientDrawable.Orientation.LEFT_RIGHT) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dpi(66f) })
                alertCard.addView(alertRow(it))
            }
            if (items.size > shown.size) alertCard.addView(label("+${items.size - shown.size} more nearby", 12f, Zen.sub).apply { setPadding(dpi(66f), 0, 0, dpi(6f)) })
            val close = shown.any { it.close }
            alertCard.background = if (close) neonPanel(18f, Themes.current.alarmRim, 3f, Themes.current.alarmFill)
                else neonPanel(18f, rimDp = 1.5f, fill = glassFill(205))
        }
        val f = s.fix
        speedBox.visibility = if (s.running && f != null && screen != Screen.SEARCH) View.VISIBLE else View.INVISIBLE
        fuelBtn.visibility = if (s.running && f != null && screen != Screen.SEARCH) View.VISIBLE else View.GONE
        updateDrivingMode(f)
        showFuelTarget()
        val road = r?.limit?.takeIf { it.kmh > 0 }
        val lim = road?.kmh ?: r?.ahead?.firstOrNull { it.limitKmh != null && it.distanceM < 800 }?.limitKmh
        if (f != null) {
            val mps = r?.speedMps ?: f.speedMps.takeIf { !it.isNaN() } ?: 0.0
            speedGauge.kmh = Units.speed(this, mps)
            speedGauge.limit = lim
            speedGauge.over = r?.overspeed == true
            val full = (r?.activeLimitKmh?.takeIf { it > 0 } ?: lim) ?: 0
            speedGauge.fill = if (full > 0) (mps * 3.6 / full).toFloat() else -1f
        }
        limitSign.visibility = if (lim != null) View.VISIBLE else View.GONE
        if (lim != null) {
            limitSign.kmh = Units.limit(this, lim)
            limitSign.tag = when (road?.note) { "School zone" -> "SCHOOL"; "Variable limit" -> "VARIABLE"; "Lower when wet" -> "WET"; "Roadworks" -> "WORKS"; else -> null }
        }
    }

    private fun alertRow(a: AlertItem): View {
        val arrows = PoliceArrows(this).apply {
            toward = a.toward
            facing = a.facing
            if (!a.police) arrowColor = Color.rgb(255, 214, 90)
        }
        val title = label(a.title, 18f, Zen.text, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val dist = label(Police.distance(a.distanceM), 21f, Zen.text, bold = true).apply { typeface = CONDENSED; setPadding(dpi(10f), 0, 0, 0) }
        val sub = label(a.sub, 13.5f, withAlpha(Zen.text, 215)).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val eta = label(a.eta, 13.5f, if (a.eta == "behind") Zen.sub else Zen.cyan, bold = true).apply { setPadding(dpi(10f), 0, 0, 0) }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpi(6f), 0, dpi(6f))
            addView(arrows, LinearLayout.LayoutParams(dpi(54f), dpi(54f)).apply { marginEnd = dpi(8f) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(title, LinearLayout.LayoutParams(0, -2, 1f)); addView(dist)
                })
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(sub, LinearLayout.LayoutParams(0, -2, 1f)); addView(eta)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener {
                stopFollowing()
                map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(a.lat, a.lon), 16.0), 800)
            }
        }
    }

    private fun markPolice() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { askPermissions(); return }
        if (!DriveService.state.running) startAlerts()
        val id = DriveService.report(this, ReportType.POLICE)
        if (id == null) { Toast.makeText(this, "No GPS fix yet. Long-press the map to mark police there.", Toast.LENGTH_LONG).show(); return }
        showSnack("Police marked here", id)
        refreshReports()
    }

    /** The voice button: Silent */
    private fun cycleVoice() {
        val next = when (Prefs.voiceMode(this)) { "silent" -> "alerts"; "alerts" -> "full"; else -> "silent" }
        DriveService.setVoiceMode(this, next)
        showVoiceMode()
        voiceToast?.cancel()
        voiceToast = Toast.makeText(this, voiceModeText(next), Toast.LENGTH_SHORT).also { it.show() }
    }

    private var voiceToast: Toast? = null

    private fun voiceModeText(mode: String) = when (mode) {
        "silent" -> "Zoe: silent"
        "alerts" -> "Zoe: alerts only"
        else -> "Zoe: alerts and directions"
    }

    private fun showVoiceMode() {
        if (!::voiceBtn.isInitialized) return
        val mode = Prefs.voiceMode(this)
        voiceBtn.setImageResource(when (mode) { "silent" -> R.drawable.ic_voice_off; "alerts" -> R.drawable.ic_voice_alerts; else -> R.drawable.ic_voice_full })
        voiceBtn.setColorFilter(when (mode) { "silent" -> Zen.sub; "alerts" -> Zen.magenta; else -> Zen.cyan })
        voiceBtn.contentDescription = voiceModeText(mode)
    }

    private fun showSnack(text: String, id: Long) = showUndo(text) { ReportDb.get(this).delete(id); refreshReports() }

    /** A short message at the bottom with UNDO */
    private fun showUndo(text: String, undo: () -> Unit) {
        undoAction = undo
        snackText.text = text
        snack.visibility = View.VISIBLE
        snack.removeCallbacks(hideSnack)
        snack.postDelayed(hideSnack, 6000)
    }

    private val hideSnack = Runnable { snack.visibility = View.GONE; undoId = null; undoAction = null }

    private fun buildDrawer(): View {
        drawerBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(20f), dpi(22f), dpi(16f), dpi(24f)) }
        val panel = ScrollView(this).apply {
            background = gradient(intArrayOf(Zen.sheetTop, Zen.sheet, Zen.night), 0f, GradientDrawable.Orientation.TOP_BOTTOM)
            elevation = dpi(12f).toFloat()
            addView(drawerBody)
            isClickable = true
        }
        drawer = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 8, 4, 22))
            addView(panel, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.84).toInt(), -1, Gravity.START))
            setOnClickListener { closeDrawer() }
            visibility = View.GONE
        }
        return drawer
    }

    private fun openDrawer() {
        renderDrawer()
        drawer.visibility = View.VISIBLE
        val panel = drawer.getChildAt(0)
        panel.translationX = -panel.layoutParams.width.toFloat()
        panel.animate().translationX(0f).setDuration(200).start()
    }

    private fun closeDrawer() {
        val panel = drawer.getChildAt(0)
        panel.animate().translationX(-panel.width.toFloat()).setDuration(180).withEndAction { drawer.visibility = View.GONE }.start()
    }

    private fun section(title: String) = drawerBody.addView(label(title.uppercase(), 12f, Zen.cyan, bold = true).apply { setPadding(0, dpi(22f), 0, dpi(4f)) })

    private fun item(title: String, sub: String? = null, onClick: () -> Unit) = drawerBody.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dpi(10f), 0, dpi(10f))
        addView(label(title, 16f, Zen.text))
        if (!sub.isNullOrBlank()) addView(label(sub, 13f, Zen.sub))
        setOnClickListener { onClick() }
    })

    @Suppress("DEPRECATION")
    private fun toggle(title: String, on: Boolean, sub: String? = null, change: (Boolean) -> Unit) = drawerBody.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dpi(6f), 0, dpi(6f))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(title, 16f, Zen.text))
            if (!sub.isNullOrBlank()) addView(label(sub, 13f, Zen.sub))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(Switch(context).apply { vice(); isChecked = on; setOnCheckedChangeListener { _, v -> change(v) } })
    })

    private fun renderDrawer() {
        drawerBody.removeAllViews()
        when (Themes.current) {
            Themes.CODE -> drawerBody.addView(CodeRain(this), LinearLayout.LayoutParams(-1, dpi(64f)).apply { bottomMargin = dpi(8f) })
            Themes.SCANNER -> drawerBody.addView(ScannerBar(this), LinearLayout.LayoutParams(-1, dpi(6f)).apply { bottomMargin = dpi(12f) })
            else -> {}
        }
        drawerBody.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageResource(when { Themes.current.light -> R.drawable.logo_black; Themes.current === Themes.VICE -> R.drawable.logo_pink; else -> R.drawable.logo_white })
            }, LinearLayout.LayoutParams(dpi(40f), dpi(40f)))
            addView(label("ZENTRY", 28f, Zen.text, bold = true).apply {
                typeface = CONDENSED; letterSpacing = 0.12f; setPadding(dpi(12f), 0, 0, 0)
                post { gradientText(Zen.edge) }
            })
        })
        drawerBody.addView(View(this).apply { background = gradient(Zen.edge, 2f, GradientDrawable.Orientation.LEFT_RIGHT) },
            LinearLayout.LayoutParams(-1, dpi(2f)).apply { topMargin = dpi(14f) })

        val s = DriveService.state
        section("Alerts")
        toggle("Police & camera alerts", s.running,
            if (!s.running) "Off" else if (s.gpsOk) "On · GPS ±${s.accuracyM.toInt()} m" else "On · waiting for GPS") { v ->
            Prefs.set(this, "alertsOn", v)
            if (v) startAlerts() else DriveService.stop(this)
        }
        item("Live Waze alerts", if (!Prefs.crowd(this)) "Off" else WzSabre.summary()) { closeDrawer(); crowdHelp(true) }

        section("On the map")
        toggle("Heat map", Prefs.showHeat(this)) { Prefs.set(this, "showHeat", it); refreshReports() }
        toggle("Speed cameras", Prefs.showCams(this)) { Prefs.set(this, "showCams", it); refreshCams() }
        toggle("Live alerts", Prefs.showCrowd(this)) { Prefs.set(this, "showCrowd", it); refreshCrowd(); askCrowd() }
        toggle("Petrol stations", Prefs.showFuel(this)) { Prefs.set(this, "showFuel", it); refreshFuel() }

        section("Routes")
        toggle("Fun route", Nav.funRoute(this), "Winding roads, up to twice the fastest time") { Nav.setAvoid(this, "funRoute", it); styleAvoid() }
        toggle("Avoid speed cameras", Nav.avoid(this, "avoidCams")) { Nav.setAvoid(this, "avoidCams", it); styleAvoid() }
        toggle("Avoid police", Nav.avoid(this, "avoidPolice")) { Nav.setAvoid(this, "avoidPolice", it); styleAvoid() }
        toggle("Avoid highways", Nav.avoid(this, "avoidHighways")) { Nav.setAvoid(this, "avoidHighways", it); styleAvoid() }

        section("Places")
        item("Home", Places.home(this)?.address?.ifBlank { null } ?: "Not set") { closeDrawer(); openSearch("home") }
        item("Work", Places.work(this)?.address?.ifBlank { null } ?: "Not set") { closeDrawer(); openSearch("work") }

        section("More")
        item("Settings", "Look, voice, music, maps, updates, logs") { closeDrawer(); startActivity(Intent(this, SettingsActivity::class.java)) }
        item("Exit Zentry") {
            Trip.stop(); DriveService.stop(this); finishAndRemoveTask()
        }
    }

    private fun ringsText(): String {
        val r = Prefs.rings(this)
        return if (r.isEmpty()) "No rings picked: choose them in Settings" else r.joinToString(", ") { if (it.first >= 1000) "${(it.first / 1000).toInt()} km" else "${it.first.toInt()} m" } + " around you"
    }

    /** The banner: live alerts aren't coming through */
    private fun renderCrowdBanner() {
        if (!::crowdBanner.isInitialized) return
        val p = if (System.currentTimeMillis() < crowdHiddenUntil || (screen != Screen.BROWSE && screen != Screen.NAV)) null else WzSabre.problem(this)
        crowdBanner.visibility = if (p == null) View.GONE else View.VISIBLE
        if (p != null) crowdBanner.text = p.text
    }

    private fun crowdProblemDialog() {
        val p = WzSabre.problem(this) ?: return
        if (p.notInstalled) { crowdHelp(true); return }
        val upd = p.updateTo?.let { "wzsabre $it is available and you have ${WzSabre.installedVersion(this)}. An old version can stop answering after Waze changes something.\n\n" } ?: ""
        AlertDialog.Builder(this)
            .setTitle("Live alerts are offline")
            .setMessage("${upd}${WzSabre.errorText?.let { "It said: $it\n\n" } ?: ""}Open wzsabre" + (if (p.updateTo != null) " to update it, then come back." else " to check it's running, or start it from here."))
            .setPositiveButton("Open wzsabre") { _, _ -> WzSabre.openPlugin(this) }
            .setNeutralButton("Start it") { _, _ -> WzSabre.wake(this) }
            .setNegativeButton("Hide for now") { _, _ -> crowdHiddenUntil = System.currentTimeMillis() + 30 * 60_000L; renderCrowdBanner() }
            .show()
    }

    private fun crowdHelp(always: Boolean = false) {
        when (WzSabre.status) {
            WzSabre.Status.NOT_INSTALLED -> AlertDialog.Builder(this)
                .setTitle("Live Waze alerts")
                .setMessage("Police, accidents, hazards and closures reported by other drivers come through the free wzsabre plugin. Install it from wzsabre.rocks, open it once to set it up, then come back.")
                .setPositiveButton("Get wzsabre") { _, _ -> WzSabre.openPlugin(this) }
                .setNegativeButton("Close", null).show()
            WzSabre.Status.NO_REPLY, WzSabre.Status.ERROR -> AlertDialog.Builder(this)
                .setTitle("wzsabre isn't answering")
                .setMessage("${WzSabre.errorText?.let { "It said: $it\n\n" } ?: ""}Start it now? Its screen opens for a moment and then returns here. If that doesn't help, open wzsabre and check its setup.")
                .setPositiveButton("Start it") { _, _ -> WzSabre.wake(this) }
                .setNeutralButton("Open wzsabre") { _, _ -> WzSabre.openPlugin(this) }
                .setNegativeButton("Close", null).show()
            else -> if (always) AlertDialog.Builder(this).setTitle("Live Waze alerts").setMessage(WzSabre.summary())
                .setPositiveButton("Close", null).setNeutralButton("Open wzsabre") { _, _ -> WzSabre.openPlugin(this) }.show()
        }
    }

    private fun downloadDb() {
        if (CameraDb.busy) return
        Toast.makeText(this, "Downloading speed cameras…", Toast.LENGTH_SHORT).show()
        thread {
            val msg = runCatching { CameraDb.update(this, force = true) }.getOrElse { "Download failed: ${it.message}" }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                CameraDb.loadAsync(this) { runOnUiThread { if (!isDestroyed) { refreshCams(); if (screen == Screen.BROWSE) renderBrowse() } } }
            }
        }
        mapView.postDelayed({ if (screen == Screen.BROWSE) renderBrowse() }, 200)
    }

    private fun addLayers(s: Style) {
        targetShown = null
        val empty = FeatureCollection.fromFeatures(emptyList())
        for (id in listOf("reports", "heat", "cams", "crowd", "explored", "ends", "me", "bubbles", "alts", "rings")) s.addSource(GeoJsonSource(id, empty))
        s.addSource(GeoJsonSource("route", empty, GeoJsonOptions().withLineMetrics(true)))
        s.addImage("me-arrow", MeArrow.bitmap(this))
        meShown = MeArrow.signature(this)
        s.addSource(GeoJsonSource("fuel", empty))
        s.addSource(GeoJsonSource("traffic", empty)); s.addSource(GeoJsonSource("traffic-lines", empty))
        s.addImage("incident", trafficGlyph(false)); s.addImage("closure", trafficGlyph(true))
        s.addImage("fuel", FuelGlyph.tile(dpi(28f), FuelGlyph.GREY, Color.WHITE, Color.argb(220, 255, 255, 255)))
        s.addSource(GeoJsonSource("fuel-target", empty))
        s.addImage("fuel-target", FuelGlyph.target(dpi(34f), Zen.hot, Zen.onAccent))
        val mini = look.minimap

        val below = "road-label"
        s.addLayerBelow(HeatmapLayer("heat", "heat").withProperties(
            heatmapWeight(interpolate(linear(), get("w"), stop(0, 0), stop(1, 0.3), stop(4, 0.65), stop(15, 1))),
            heatmapIntensity(interpolate(linear(), zoom(), stop(6, 0.6), stop(15, 1.8))),
            heatmapRadius(interpolate(linear(), zoom(), stop(6, 6), stop(11, 24), stop(14, 60), stop(17, 140))),
            heatmapOpacity(0.8f),
            heatmapColor(interpolate(linear(), heatmapDensity(),
                stop(0, Expression.rgba(0, 0, 0, 0)),
                stop(0.12, color(Color.parseColor("#3b0a6b"))),
                stop(0.3, color(Color.parseColor("#8a1fbf"))),
                stop(0.5, color(Zen.magenta)),
                stop(0.75, color(Color.parseColor("#ff8a3d"))),
                stop(1.0, color(Color.parseColor("#ffe45c"))))),
        ), below)

        val rc = Themes.current.rings
        s.addLayerBelow(LineLayer("rings", "rings").withProperties(
            lineColor(match(get("k"), color(rc[2]), stop("a", color(rc[0])), stop("b", color(rc[1])))),
            lineWidth(2.6f), lineOpacity(0.95f),
        ), below)

        s.addLayerBelow(CircleLayer("explored", "explored").withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(8, 0.8), stop(14, 2.2), stop(17, 4))),
            circleColor(match(get("a"), color(Zen.cyan), stop("d", color(Zen.magenta)))),
            circleOpacity(0.45f),
        ), below)

        val altGrey = Color.parseColor(if (look.dark) "#7d7891" else "#9b97a6")
        s.addLayerBelow(LineLayer("alts-casing", "alts").withProperties(
            lineColor(Color.parseColor(if (look.dark) "#2b2838" else "#6e6a78")),
            lineWidth(interpolate(Expression.exponential(1.5f), zoom(), stop(8, 5), stop(12, 8), stop(14, 12), stop(18, 34))),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ), below)
        s.addLayerBelow(LineLayer("alts", "alts").withProperties(
            lineColor(altGrey),
            lineWidth(interpolate(Expression.exponential(1.5f), zoom(), stop(8, 3), stop(12, 5.5), stop(14, 9), stop(18, 28))),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ), below)
        s.addLayerBelow(LineLayer("route-other", "route").withFilter(Expression.eq(get("k"), literal("other"))).withProperties(
            lineColor(Zen.magenta), lineWidth(interpolate(linear(), zoom(), stop(8, 2), stop(16, 5))),
            lineDasharray(arrayOf(2f, 1.5f)), lineCap(Property.LINE_CAP_ROUND),
        ), below)
        s.addLayerBelow(LineLayer("route-casing", "route").withFilter(Expression.eq(get("k"), literal("main"))).withProperties(
            lineColor(Themes.current.routeCasing),
            lineWidth(interpolate(Expression.exponential(1.5f), zoom(), stop(8, 5), stop(12, 9), stop(14, 13), stop(18, 38))),
            lineOpacity(if (mini) 0.55f else 0.9f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ), below)
        s.addLayerBelow(LineLayer("route-core", "route").withFilter(Expression.eq(get("k"), literal("main"))).withProperties(
            lineGradient(routeFade(0.0)),
            lineWidth(interpolate(Expression.exponential(1.5f), zoom(), stop(8, 3), stop(12, 6), stop(14, 10), stop(18, 34))),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ), below)

        s.addLayer(CircleLayer("report-dots", "reports").withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(11, 2.5), stop(16, 7))),
            circleColor(match(get("t"), color(Zen.police),
                stop("MOBILE_CAMERA", color(Color.parseColor("#c86bff"))),
                stop("HAZARD", color(Color.parseColor("#ffb020"))))),
            circleStrokeColor(Color.WHITE), circleStrokeWidth(1.2f),
        ).also { it.minZoom = 11f })

        s.addLayer(CircleLayer("cams", "cams").withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(9, 2.5), stop(16, 7))),
            circleColor(camColor()), circleStrokeColor(Color.WHITE),
            circleStrokeWidth(interpolate(linear(), zoom(), stop(9, 0.6), stop(16, 2))),
        ))

        /** Police and mobile cameras stand out */
        fun big(small: Float, large: Float) = match(get("k"), literal(small), stop("POLICE", literal(large)), stop("MOBILE_CAMERA", literal(large)))
        s.addLayer(CircleLayer("crowd", "crowd").withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(8, big(1.8f, 3.5f)), stop(16, big(5f, 10f)))),
            circleColor(crowdColor()), circleStrokeColor(Color.WHITE),
            circleStrokeWidth(interpolate(linear(), zoom(), stop(8, big(0.6f, 1f)), stop(16, big(1.5f, 3f)))),
        ))

        s.addLayer(LineLayer("traffic-lines", "traffic-lines").withProperties(
            lineColor(match(get("k"), color(Color.rgb(255, 160, 0)), stop("closed", color(Color.rgb(230, 30, 50))))),
            lineWidth(interpolate(linear(), zoom(), stop(10, 2.5f), stop(16, 7f))), lineOpacity(0.85f), lineCap(Property.LINE_CAP_ROUND),
        ))
        s.addLayer(SymbolLayer("traffic", "traffic").withProperties(
            iconImage(match(get("k"), literal("incident"), stop("closed", "closure"))),
            iconSize(interpolate(linear(), zoom(),
                stop(8, match(get("k"), literal(0.15f), stop("closed", literal(0.3f)))),
                stop(15, match(get("k"), literal(0.4f), stop("closed", literal(0.6f)))))),
            iconAllowOverlap(true), iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        ).also { it.minZoom = 8f })

        s.addLayer(SymbolLayer("fuel", "fuel").withProperties(
            iconImage("fuel"), iconSize(interpolate(linear(), zoom(), stop(12, 0.7), stop(16, 1.0))),
            iconAllowOverlap(false), iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        ).also { it.minZoom = 12f })

        s.addLayer(CircleLayer("ends", "ends").withProperties(
            circleRadius(match(get("k"), literal(10f), stop("s", 6f))),
            circleColor(match(get("k"), color(Zen.magenta), stop("s", color(Color.WHITE)))),
            circleStrokeColor(Color.parseColor("#2a2230")), circleStrokeWidth(3f),
        ))
        s.addLayer(SymbolLayer("bubbles", "bubbles").withProperties(
            iconImage(get("img")), iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            iconAllowOverlap(true), iconIgnorePlacement(true),
        ))
        s.addLayer(SymbolLayer("fuel-target", "fuel-target").withProperties(
            iconImage("fuel-target"), iconAllowOverlap(true), iconIgnorePlacement(true),
            iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        ))
        s.addLayer(SymbolLayer("me", "me").withProperties(
            iconImage("me-arrow"), iconRotate(get("b")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconPitchAlignment(if (MeArrow.usingCar(this)) Property.ICON_PITCH_ALIGNMENT_MAP else Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
            iconAllowOverlap(true), iconIgnorePlacement(true),
        ))
    }

    private fun crowdColor() = match(get("k"), color(Color.parseColor("#ffb020")),
        stop("POLICE", color(Zen.police)),
        stop("MOBILE_CAMERA", color(Color.parseColor("#c86bff"))),
        stop("ACCIDENT", color(Color.parseColor("#ff3355"))),
        stop("CLOSURE", color(Color.parseColor("#ff5c1f"))))

    private fun camColor() = match(get("g"), color(Color.parseColor("#b9a6ff")),
        stop("speed", color(Color.parseColor("#ff3355"))),
        stop("red", color(Color.parseColor("#ff9a3d"))),
        stop("section", color(Color.parseColor("#3db8ff"))),
        stop("bus", color(Color.parseColor("#3dffa8"))),
        stop("zone", color(Color.parseColor("#ffe45c"))))

    private fun liveStyle() = style?.takeIf { !isDestroyed && it.isFullyLoaded }
    private fun source(id: String) = liveStyle()?.getSourceAs<GeoJsonSource>(id)
    private fun setVisible(id: String, on: Boolean) {
        val shown = on && !(screen == Screen.PLAN && id in HIDDEN_WHILE_PLANNING)
        liveStyle()?.getLayer(id)?.setProperties(visibility(if (shown) Property.VISIBLE else Property.NONE))
    }

    /** Choosing a route: only police on the map */
    private fun planLayers() {
        val s = liveStyle() ?: return
        val planning = screen == Screen.PLAN
        setVisible("heat", Prefs.showHeat(this)); setVisible("report-dots", Prefs.showHeat(this))
        setVisible("cams", Prefs.showCams(this)); setVisible("fuel", Prefs.showFuel(this))
        for (id in listOf("traffic", "traffic-lines", "rings", "explored")) setVisible(id, true)
        val police = Expression.eq(get("t"), literal(ReportType.POLICE.name))
        val livePolice = Expression.eq(get("k"), literal("POLICE"))
        (s.getLayer("report-dots") as? CircleLayer)?.setFilter(if (planning) police else Expression.literal(true))
        (s.getLayer("crowd") as? CircleLayer)?.setFilter(if (planning) livePolice else Expression.literal(true))
        s.getLayer("me")?.setProperties(iconSize(if (planning) 0.6f else 1f))
    }

    private fun refreshReports() {
        val src = source("reports") ?: return
        val on = Prefs.showHeat(this)
        setVisible("heat", on); setVisible("report-dots", on)
        val list = ReportDb.get(this).all().map { r ->
            Feature.fromGeometry(Point.fromLngLat(r.lon, r.lat)).apply {
                addStringProperty("t", r.type.name); addNumberProperty("id", r.id)
            }
        }
        src.setGeoJson(FeatureCollection.fromFeatures(list))
        refreshHeat()
    }

    private val heatTicker = object : Runnable {
        override fun run() { refreshHeat(force = false); mapView.postDelayed(this, 30_000L) }
    }
    private var heatDrawn = -1L
    private var heatBusy = false

    /** Rebuilds the heat map from the saved alerts */
    private fun refreshHeat(force: Boolean = true) {
        val db = HeatDb.get(this)
        if (heatBusy || (!force && db.version == heatDrawn)) return
        if (!Prefs.showHeat(this)) { source("heat")?.setGeoJson(FeatureCollection.fromFeatures(emptyList())); return }
        heatBusy = true
        val v = db.version
        val kinds = Prefs.heatKindSet(this)
        thread {
            val feats = runCatching {
                db.heatPoints(kinds, ReportDb.get(this).all()).map { p ->
                    Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply { addNumberProperty("w", Heat.clampWeight(p.weight)) }
                }
            }.getOrElse { emptyList() }
            runOnUiThread {
                heatBusy = false
                if (isDestroyed) return@runOnUiThread
                source("heat")?.setGeoJson(FeatureCollection.fromFeatures(feats))
                heatDrawn = v
            }
        }
    }

    /** Only the cameras in view are sent to the map (there can be over 100,000) */
    private fun refreshCams() {
        val src = source("cams") ?: return
        val m = map ?: return
        val store = CameraDb.store
        val on = Prefs.showCams(this)
        setVisible("cams", on)
        if (store == null || !on || m.cameraPosition.zoom < 10) { src.setGeoJson(FeatureCollection.fromFeatures(emptyList())); return }
        val b = m.projection.visibleRegion.latLngBounds
        val groups = Prefs.groups(this)
        val feats = ArrayList<Feature>()
        store.inBox(b.latitudeSouth, b.latitudeNorth, b.longitudeWest, b.longitudeEast) { i ->
            if (feats.size >= 4000) return@inBox
            val g = store.kind(i).group
            if (g !in groups) return@inBox
            feats += Feature.fromGeometry(Point.fromLngLat(store.lon[i], store.lat[i])).apply { addStringProperty("g", g); addNumberProperty("i", i) }
        }
        src.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    private var trafficShownAt = -1L
    private var trafficShown: List<Incident> = emptyList()

    /** Live traffic incidents on the map */
    private fun refreshTraffic(force: Boolean = false) {
        if (source("traffic") == null) return
        Traffic.refreshAsync(this)
        val on = Traffic.enabled(this)
        if (!force && on && Traffic.updatedAt == trafficShownAt) return
        trafficShownAt = Traffic.updatedAt
        val now = System.currentTimeMillis()
        val list = if (on) Traffic.incidents.filter { it.activeAt(now) } else emptyList()
        trafficShown = list
        source("traffic")?.setGeoJson(FeatureCollection.fromFeatures(list.mapIndexed { i, inc ->
            Feature.fromGeometry(Point.fromLngLat(inc.lon, inc.lat)).apply { addNumberProperty("i", i); addStringProperty("k", if (inc.closedAt(now)) "closed" else "on") }
        }))
        source("traffic-lines")?.setGeoJson(FeatureCollection.fromFeatures(list.flatMap { inc ->
            val k = if (inc.closedAt(now)) "closed" else "on"
            inc.lines.map { l -> Feature.fromGeometry(LineString.fromLngLats((0 until l.size / 2).map { Point.fromLngLat(l[2 * it + 1], l[2 * it]) })).apply { addStringProperty("k", k) } }
        }))
    }

    /** Map marker for an incident: a yellow dot, or a red no-entry disc for a closure */
    private fun trafficGlyph(closed: Boolean): android.graphics.Bitmap {
        val n = dpi(26f); val b = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val s = n.toFloat()
        if (closed) {
            p.color = Color.WHITE; c.drawCircle(s / 2, s / 2, s / 2, p)
            p.color = Color.rgb(220, 30, 45); c.drawCircle(s / 2, s / 2, s / 2 - s * 0.07f, p)
            p.color = Color.WHITE; c.drawRoundRect(android.graphics.RectF(s * 0.2f, s * 0.42f, s * 0.8f, s * 0.58f), s * 0.04f, s * 0.04f, p)
        } else {
            p.color = Color.WHITE; c.drawCircle(s / 2, s / 2, s / 2, p)
            p.color = Color.parseColor("#ffb020"); c.drawCircle(s / 2, s / 2, s / 2 - s * 0.12f, p)
        }
        return b
    }

    private fun showIncident(inc: Incident) {
        val now = System.currentTimeMillis()
        val df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        val lines = listOfNotNull(
            listOf(inc.road, inc.suburb).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null },
            if (inc.closedAt(now)) "Road closed now" else if (inc.lanesClosed) "Lanes closed" else null,
            inc.delayMin.takeIf { it > 0 }?.let { "Expected delay $it min" },
            inc.limitKmh.takeIf { it > 0 }?.let { "Reduced limit ${Units.limit(this, it)} ${Units.speedUnit(this)}" },
            inc.advice.ifBlank { null },
            inc.end.takeIf { it > 0 }?.let { "Until ${df.format(java.util.Date(it))}" },
            "\nRouting " + (if (inc.closedAt(now)) "avoids this unless there's no other way" else "allows about ${(inc.delaySec / 60).roundToInt().coerceAtLeast(1)} min for it"),
            "From ${inc.source}",
        )
        AlertDialog.Builder(this).setTitle(inc.title).setMessage(lines.joinToString("\n")).setPositiveButton("Close", null).show()
    }

    /** Petrol stations around the middle of the map (from zoom 12) */
    private fun refreshFuel() {
        val src = source("fuel") ?: return
        val m = map ?: return
        val on = Prefs.showFuel(this)
        setVisible("fuel", on)
        if (!on || m.cameraPosition.zoom < 12 || fuelBusy) { if (!on) src.setGeoJson(FeatureCollection.fromFeatures(emptyList())); return }
        val c = m.cameraPosition.target ?: return
        val b = m.projection.visibleRegion.latLngBounds
        val radius = (Geo.distance(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast) / 2 + 500).coerceAtMost(20_000.0)
        fuelBusy = true
        thread {
            val list = runCatching { Fuel.near(this, c.latitude, c.longitude, radius).take(300) }.getOrDefault(emptyList())
            runOnUiThread {
                fuelBusy = false
                if (isDestroyed) return@runOnUiThread
                fuelShown = list
                source("fuel")?.setGeoJson(FeatureCollection.fromFeatures(list.mapIndexed { i, st ->
                    Feature.fromGeometry(Point.fromLngLat(st.lon, st.lat)).apply { addNumberProperty("i", i) }
                }))
            }
        }
    }

    /** Tapped a petrol station: offer it as a refill stop */
    private fun askRefill(st: Station) {
        val here = here()
        val away = here?.let { " · " + Units.distance(this, Geo.distance(it.latitude, it.longitude, st.lat, st.lon)) + " away" } ?: ""
        val brand = st.brand?.takeIf { it != st.name }?.let { "$it\n" } ?: ""
        AlertDialog.Builder(this)
            .setTitle("Route a Refill?")
            .setMessage("$brand${st.name}$away" + if (Trip.active) "\n\nAdds it as a stop before ${Trip.plan?.toName ?: "your destination"}." else "")
            .setPositiveButton("Route") { _, _ -> goRefill(st) }
            .setNegativeButton("Not now", null).show()
    }

    /** The petrol button: the closest station the way you're going */
    private fun refill() {
        val f = DriveService.state.fix ?: run { Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show(); return }
        val hdg = DriveService.state.result?.heading?.takeIf { !it.isNaN() } ?: f.bearing
        Toast.makeText(this, "Finding petrol…", Toast.LENGTH_SHORT).show()
        thread {
            val pick = runCatching { Fuel.choose(this, f, hdg) }.onFailure { Logs.w("Fuel", "choosing failed", it) }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (pick == null) { Toast.makeText(this, "No petrol station found nearby", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                goRefill(pick.station, pick)
            }
        }
    }

    /** Adds [st] as a stop on the trip, or (no trip on) drives you there */
    private fun goRefill(st: Station, pick: Fuel.Pick? = null) {
        val f = DriveService.state.fix
        val hdg = DriveService.state.result?.heading?.takeIf { !it.isNaN() } ?: f?.bearing ?: Double.NaN
        val far = pick?.let { " · " + Units.distance(this, it.meters) + if (it.turnAround) " (turning round)" else "" } ?: ""
        if (Trip.active) {
            if (f == null) { Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show(); return }
            renderNav()
            Trip.addStop(this, st, f, hdg) { err ->
                if (isDestroyed) return@addStop
                if (err != null) { Toast.makeText(this, "Couldn't add the stop: $err", Toast.LENGTH_LONG).show(); DriveService.say(this, Lines.REROUTE_FAILED) }
                else { drawTrip(full = true); renderNav() }
            }
            Toast.makeText(this, "Refill: ${st.name}$far", Toast.LENGTH_SHORT).show()
            return
        }
        val to = Place(st.name, st.brand ?: "", st.lat, st.lon, "fuel")
        val g = pick?.graph; val r = pick?.route
        if (g != null && r != null && f != null) {
            val store = CameraDb.store
            val cams = if (store != null) RouteCams.onPath(g, r.path, RouteCams.camsByNode(g, store, Prefs.groups(this)), store) else emptyList()
            Nav.plan = Nav.Plan(f.lat, f.lon, st.lat, st.lon, st.name, g, r, null, cams, 0, false, 0, 0, builtIn = true)
            planTo = to; planFrom = null; sel = 0
            startNav()
            DriveService.say(this, Lines.pitStop(r.meters))
            Toast.makeText(this, "Refill: ${st.name}$far", Toast.LENGTH_SHORT).show()
            return
        }
        val from = here() ?: run { Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(this, "Routing to ${st.name}…", Toast.LENGTH_SHORT).show()
        thread {
            val p = if (f != null) runCatching { Nav.planDriving(this, f, hdg, null, st.lat, st.lon, st.name) }.getOrNull() else null
            if (p != null) { runOnUiThread { if (!isDestroyed) { Nav.plan = p; planTo = to; planFrom = null; sel = 0; startNav(); DriveService.say(this, Lines.pitStop(p.main.meters)) } }; return@thread }
            Nav.plan(this, from.latitude, from.longitude, st.lat, st.lon, st.name, progress = {}, alternatives = false, done = { np, err ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    if (np == null) { Toast.makeText(this, "Couldn't add the stop: ${err ?: "no route"}", Toast.LENGTH_LONG).show(); DriveService.say(this, Lines.REROUTE_FAILED) }
                    else { Nav.plan = np; planTo = to; planFrom = null; sel = 0; startNav(); DriveService.say(this, Lines.pitStop(np.main.meters)) }
                }
            })
        }
    }

    private fun refreshCrowd() {
        val src = source("crowd") ?: return
        val on = Prefs.showCrowd(this)
        setVisible("crowd", on)
        val groups = Prefs.crowdGroups(this)
        val feats = if (!on) emptyList() else mergeNearby(WzSabre.alerts.filter { it.kind.group in groups }, 150.0, DriveService.state.fix?.lat, DriveService.state.fix?.lon).map { a ->
            Feature.fromGeometry(Point.fromLngLat(a.lon, a.lat)).apply { addStringProperty("k", a.kind.name); addStringProperty("id", a.id) }
        }
        src.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    /** Asks wzsabre for the alerts in view (when zoomed in far enough to be useful) */
    private fun askCrowd(force: Boolean = false) {
        val m = map ?: return
        if (!Prefs.showCrowd(this) || !Prefs.crowd(this) || liveStyle() == null) return
        val cam = m.cameraPosition
        if (cam.zoom < 9) return
        val b = m.projection.visibleRegion.latLngBounds
        val c = cam.target ?: return
        val r = Geo.distance(c.latitude, c.longitude, b.latitudeNorth, b.longitudeEast).coerceIn(2000.0, 20000.0)
        WzSabre.request(this, c.latitude, c.longitude, r, 45_000L, force)
    }

    private val crowdListener: () -> Unit = {
        runOnUiThread {
            if (!isDestroyed) {
                refreshCrowd()
                refreshHeat(force = false)
                renderCrowdBanner()
                if (!isFinishing && hasWindowFocus()) WzSabre.autoWake(this)
            }
        }
    }

    private fun refreshMe() {
        val src = source("me") ?: return
        val f = DriveService.state.fix
        var g = gpsHeading()
        if (g != null && screen == Screen.NAV && !roadBearing.isNaN() && Geo.angleDiff(roadBearing, g) < 60.0) g = roadBearing
        if (g != null) { heading = g; travelled = true; lastTravel = g }
        else if (!travelled && !compass.isNaN()) heading = compass
        val at = (if (screen == Screen.NAV) lastSnap ?: f?.let { LatLng(it.lat, it.lon) } else f?.let { LatLng(it.lat, it.lon) }) ?: lastKnown()
        src.setGeoJson(FeatureCollection.fromFeatures(if (at == null) emptyList() else listOf(
            Feature.fromGeometry(Point.fromLngLat(at.longitude, at.latitude)).apply { addNumberProperty("b", if (heading.isNaN()) 0.0 else heading) },
        )))
        source("rings")?.setGeoJson(FeatureCollection.fromFeatures(if (at == null || !Prefs.showRings(this)) emptyList() else
            Prefs.rings(this).map { (m, k) -> ring(at, m).apply { addStringProperty("k", k) } }))
    }

    /** A circle [radiusM] metres around [c], as a line */
    private fun ring(c: LatLng, radiusM: Double): Feature {
        val dLat = radiusM / Geo.metersPerDegLat()
        val dLon = radiusM / Geo.metersPerDegLon(c.latitude)
        val pts = (0..72).map { i ->
            val a = Math.toRadians(i * 5.0)
            Point.fromLngLat(c.longitude + dLon * kotlin.math.sin(a), c.latitude + dLat * kotlin.math.cos(a))
        }
        return Feature.fromGeometry(LineString.fromLngLats(pts))
    }

    private fun wantedLook(): MapLook {
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        return MapLook.pick(Prefs.mapStyle(this), dark, Themes.current.map)
    }

    private fun loadStyle() {
        val m = map ?: return
        look = wantedLook()
        style = null
        m.setStyle(Style.Builder().fromUri("asset://${look.asset}")) { s ->
            if (isDestroyed) return@setStyle
            style = s
            addLayers(s)
            refreshReports(); refreshCams(); refreshCrowd(); refreshFuel(); refreshTraffic(); refreshMe()
            drawnRoute = null
            if (screen == Screen.NAV) { drawTrip(full = true); renderNav() } else Nav.plan?.takeIf { screen == Screen.PLAN }?.let { drawPlan(it, fit = false) }
            tripLabels()
            askCrowd()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (map != null && wantedLook() != look) loadStyle()
    }

    /** The route's colour along its length */
    private fun routeFade(fade: Double): Expression {
        val rt = Themes.current.route
        val pink = color(rt[0]); val mid = color(rt[1]); val end = color(rt[2])
        return if (fade <= 0.0) interpolate(linear(), lineProgress(), stop(0, pink), stop(0.55, mid), stop(1, end))
        else {
            val f = fade.coerceAtMost(0.5)
            interpolate(linear(), lineProgress(), stop(0, Expression.rgba(Color.red(rt[0]), Color.green(rt[0]), Color.blue(rt[0]), 0f)), stop(f, pink), stop(f + (1 - f) * 0.55, mid), stop(1, end))
        }
    }

    /** While navigating, the minimap looks are shapes only */
    private fun tripLabels() {
        planLayers()
        if (!look.minimap) return
        for (id in listOf("place-minor", "water-label")) setVisible(id, screen != Screen.NAV)
    }

    private fun clearRouteLayers() {
        for (id in listOf("route", "alts", "explored", "ends", "bubbles")) source(id)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    }

    private fun pathLine(g: RoadGraph, path: IntArray, kind: String) =
        Feature.fromGeometry(LineString.fromLngLats(path.map { Point.fromLngLat(g.lon[it], g.lat[it]) })).apply { addStringProperty("k", kind) }

    /** Planning: the chosen route in pink, the others in grey, a time bubble on each */
    private fun drawPlan(p: Nav.Plan, fit: Boolean) {
        val s = liveStyle() ?: return
        val g = p.graph
        val routes = p.routes
        val chosen = routes.getOrElse(sel) { p.main }
        val lines = ArrayList<Feature>()
        val o = p.other
        if (o != null && o.found && !o.path.contentEquals(p.main.path) && sel == 0) lines += pathLine(g, o.path, "other")
        lines += pathLine(g, chosen.path, "main")
        source("route")?.setGeoJson(FeatureCollection.fromFeatures(lines))
        s.getLayer("route-core")?.setProperties(lineGradient(routeFade(0.0)))
        source("alts")?.setGeoJson(FeatureCollection.fromFeatures(routes.withIndex().filter { it.index != sel }.map { (i, r) ->
            pathLine(g, r.path, "alt").apply { addNumberProperty("idx", i) }
        }))
        val sizes = ArrayList<Pair<Double, Double>>()
        for ((i, r) in routes.withIndex()) {
            val name = "bubble-$i-${if (i == sel) 1 else 0}"
            val bmp = routeBubble(minutesText(r.seconds), tag = if (p.isFun) (if (i == 0) "Fun" else "Fastest") else if (i == 0) "Best" else null, selected = i == sel)
            s.addImage(name, bmp)
            val d = resources.displayMetrics.density
            sizes += (bmp.width / d).toDouble() to (bmp.height / d).toDouble()
        }
        fun placeBubbles(zoom: Double) {
            val spots = BubblePlacer.place(routes.map { r -> r.path.map { g.lat[it] to g.lon[it] } }, sizes, sel, zoom)
            source("bubbles")?.setGeoJson(FeatureCollection.fromFeatures(spots.withIndex().map { (i, at) ->
                Feature.fromGeometry(Point.fromLngLat(at.second, at.first)).apply { addStringProperty("img", "bubble-$i-${if (i == sel) 1 else 0}"); addNumberProperty("idx", i) }
            }))
        }
        if (!fit) placeBubbles(map?.cameraPosition?.zoom ?: 12.0)
        source("ends")?.setGeoJson(FeatureCollection.fromFeatures(listOf(
            Feature.fromGeometry(Point.fromLngLat(p.fromLon, p.fromLat)).apply { addStringProperty("k", "s") },
            Feature.fromGeometry(Point.fromLngLat(p.toLon, p.toLat)).apply { addStringProperty("k", "e") },
        )))
        val pts = ArrayList<Feature>()
        if (Prefs.showExplored(this)) {
            fun add(r: RouteResult?, tag: String) {
                val order = r?.settledOrder ?: return
                val step = max(1, order.size / 25_000)
                var k = 0
                while (k < order.size) { val i = order[k]; pts += Feature.fromGeometry(Point.fromLngLat(g.lon[i], g.lat[i])).apply { addStringProperty("a", tag) }; k += step }
            }
            add(o, "d")
            add(p.main, if (p.main.algorithm == Algorithm.DIJKSTRA) "d" else "a")
        }
        source("explored")?.setGeoJson(FeatureCollection.fromFeatures(pts))
        if (fit) {
            val b = LatLngBounds.Builder()
            for (r in routes) { var k = 0; while (k < r.path.size) { val i = r.path[k]; b.include(LatLng(g.lat[i], g.lon[i])); k += 5 } }
            b.include(LatLng(p.fromLat, p.fromLon)); b.include(LatLng(p.toLat, p.toLon))
            mapView.post {
                runCatching {
                    val pad = intArrayOf(dpi(36f), topCol.height + dpi(70f), dpi(78f), bottomCol.height - fabRow.height + dpi(24f))
                    val m = map ?: return@runCatching
                    val cam = m.getCameraForLatLngBounds(b.build(), pad)
                    placeBubbles(cam?.zoom ?: m.cameraPosition.zoom)
                    if (cam != null) m.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 900)
                    else m.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), pad[0], pad[1], pad[2], pad[3]), 900)
                }.onFailure { placeBubbles(map?.cameraPosition?.zoom ?: 12.0) }
            }
        }
    }

    /** Navigating: only the part of the route ahead of you */
    private fun drawTrip(full: Boolean) {
        val s = liveStyle() ?: return
        val p = Trip.plan ?: return
        val r = Trip.route ?: return
        val g = p.graph
        val n = Trip.now
        if (full) {
            drawnRoute = r
            for (id in listOf("alts", "explored", "bubbles")) source(id)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            source("ends")?.setGeoJson(FeatureCollection.fromFeatures(listOf(
                Feature.fromGeometry(Point.fromLngLat(p.toLon, p.toLat)).apply { addStringProperty("k", "e") },
            )))
        }
        val line = if (n != null) {
            val path = r.path
            val from = (n.where.segment + 1).coerceAtMost(path.size - 1)
            val pts = ArrayList<Point>(path.size - from + 1)
            pts += Point.fromLngLat(n.where.lon, n.where.lat)
            for (k in from until path.size) pts += Point.fromLngLat(g.lon[path[k]], g.lat[path[k]])
            Feature.fromGeometry(LineString.fromLngLats(pts)).apply { addStringProperty("k", "main") }
        } else pathLine(g, r.path, "main")
        source("route")?.setGeoJson(FeatureCollection.fromFeatures(listOf(line)))
        val fade = if (n == null) 0.0 else (40.0 / n.remainingM.coerceAtLeast(1.0)).coerceIn(0.0, 0.5)
        s.getLayer("route-core")?.setProperties(lineGradient(routeFade(fade)))
    }

    private fun onTap(ll: org.maplibre.android.geometry.LatLng): Boolean {
        val m = map ?: return false
        if (liveStyle() == null) return false
        val pt = m.projection.toScreenLocation(ll)
        val r = dpi(18f).toFloat()
        val box = RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
        if (screen == Screen.PLAN) {
            val hit = m.queryRenderedFeatures(box, "bubbles", "alts").firstOrNull()
            val idx = hit?.getNumberProperty("idx")?.toInt()
            val p = Nav.plan
            if (idx != null && p != null && idx != sel) { sel = idx; showPlan(p); drawPlan(p, fit = false); return true }
        }
        m.queryRenderedFeatures(box, "crowd").firstOrNull()?.let { f ->
            val id = f.getStringProperty("id") ?: return@let
            val a = WzSabre.alerts.firstOrNull { it.id == id } ?: return@let
            val now = System.currentTimeMillis()
            val conf = a.confirmTime?.let { "\nLast confirmed ${AlertEngine.ageText((now - it) / 60_000)}" } ?: ""
            val dir = if (a.heading.isNaN()) "" else "\nFacing ${compass(a.heading.roundToInt())}"
            AlertDialog.Builder(this)
                .setTitle(a.kind.label)
                .setMessage("${a.street.ifBlank { "Unnamed road" }}\nReported ${AlertEngine.ageText((now - a.reportTime) / 60_000)}$conf$dir\n\nLive from Waze via wzsabre")
                .setPositiveButton("Close", null).show()
            return true
        }
        m.queryRenderedFeatures(box, "traffic").firstOrNull()?.let { f ->
            val inc = f.getNumberProperty("i")?.toInt()?.let { trafficShown.getOrNull(it) } ?: return@let
            showIncident(inc); return true
        }
        m.queryRenderedFeatures(box, "fuel").firstOrNull()?.let { f ->
            val st = f.getNumberProperty("i")?.toInt()?.let { fuelShown.getOrNull(it) } ?: return@let
            askRefill(st); return true
        }
        m.queryRenderedFeatures(box, "cams").firstOrNull()?.let { f -> f.getNumberProperty("i")?.toInt()?.let { showCamera(it); return true } }
        m.queryRenderedFeatures(box, "report-dots").firstOrNull()?.let { f ->
            val id = f.getNumberProperty("id")?.toLong() ?: return@let
            val rep = ReportDb.get(this).all().firstOrNull { it.id == id } ?: return@let
            AlertDialog.Builder(this)
                .setTitle("${rep.type.label} (your mark)")
                .setMessage("Marked ${AlertEngine.ageText((System.currentTimeMillis() - rep.time) / 60_000)}")
                .setPositiveButton("Delete") { _, _ -> ReportDb.get(this).delete(rep.id); refreshReports() }
                .setNegativeButton("Close", null).show()
            return true
        }
        return false
    }

    /** Before the first location fix */
    private fun regionCentre(): LatLng {
        val cat = Maps.catalog(this)
        val chosen = Maps.chosen(this)
        val r = chosen.takeIf { Maps.NSW !in it }?.firstNotNullOfOrNull { cat.region(it) } ?: return LatLng(-33.87, 151.21)
        return LatLng((r.south + r.north) / 2, (r.west + r.east) / 2)
    }

    private fun showCamera(i: Int) {
        val s = CameraDb.store ?: return
        val k = s.kind(i)
        val lim = s.limit[i].takeIf { it > 0 }?.let { "\nLimit ${Units.limit(this, it)} ${Units.speedUnit(this)}" } ?: ""
        val dirs = s.dirs[i]?.joinToString { compass(it) }?.let { "\nCovers traffic heading $it" } ?: "\nCovers traffic in any direction"
        AlertDialog.Builder(this).setTitle(k.label).setMessage("${s.street[i].ifBlank { "Unnamed road" }}$lim$dirs")
            .setPositiveButton("Close", null).show()
    }

    private fun onLongPress(ll: LatLng) {
        if (screen == Screen.NAV) {
            AlertDialog.Builder(this).setTitle("Mark police here?")
                .setPositiveButton("Mark police") { _, _ -> markAt(ll) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        val items = listOf("Route here", "Save this place", "Mark police here")
        AlertDialog.Builder(this)
            .setItems(items.toTypedArray()) { _, i ->
                val pin = Place("Dropped pin", "%.5f, %.5f".format(java.util.Locale.US, ll.latitude, ll.longitude), ll.latitude, ll.longitude, "fav")
                when (i) {
                    0 -> planRoute(pin)
                    1 -> nameAndSave(pin)
                    2 -> markAt(ll)
                }
            }.show()
    }

    private fun nameAndSave(p: Place) {
        val box = EditText(this).apply { hint = "Name"; setSingleLine(); zenInput() }
        AlertDialog.Builder(this).setTitle("Save this place").setView(box)
            .setPositiveButton("Save") { _, _ ->
                Places.save(this, Place(box.text.toString().trim().ifEmpty { "Saved place" }, p.address, p.lat, p.lon, "fav"))
                if (screen == Screen.BROWSE) renderBrowse()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun markAt(ll: LatLng) {
        val id = ReportDb.get(this).add(ReportType.POLICE, ll.latitude, ll.longitude, Double.NaN)
        showSnack("Police marked", id)
        refreshReports()
    }

    private var compass = Double.NaN
    private var travelled = !lastTravel.isNaN()
    private var compassAt = 0L
    private val sensors by lazy { getSystemService(SENSOR_SERVICE) as SensorManager }
    private val compassListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) = onCompass(e)
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private var gravity: FloatArray? = null
    private var magnetic: FloatArray? = null
    private var rotationAt = 0L

    private fun startCompass() {
        for (t in listOf(Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD)) {
            sensors.getDefaultSensor(t)?.let { sensors.registerListener(compassListener, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }

    /** The GPS course, only when you're really moving (it wanders when you're stopped) */
    private fun gpsHeading(): Double? {
        val r = DriveService.state.result
        val f = DriveService.state.fix
        val speed = r?.speedMps ?: f?.speedMps ?: 0.0
        if (speed.isNaN() || speed < 2.5) return null
        return r?.heading?.takeIf { !it.isNaN() } ?: f?.bearing?.takeIf { !it.isNaN() }
    }

    private fun onCompass(e: SensorEvent) {
        val m = FloatArray(9)
        val t = android.os.SystemClock.uptimeMillis()
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> { rotationAt = t; SensorManager.getRotationMatrixFromVector(m, e.values) }
            else -> {
                if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) gravity = e.values.clone() else magnetic = e.values.clone()
                if (t - rotationAt < 2000) return
                val g = gravity ?: return; val mg = magnetic ?: return
                if (!SensorManager.getRotationMatrix(m, null, g, mg)) return
            }
        }
        val backE = -m[2]; val backN = -m[5]
        var az = if (kotlin.math.hypot(backE, backN) > 0.7f) Math.toDegrees(kotlin.math.atan2(backE, backN).toDouble())
        else {
            val rot = when (if (Build.VERSION.SDK_INT >= 30) display?.rotation else @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation) {
                android.view.Surface.ROTATION_90 -> 90.0; android.view.Surface.ROTATION_180 -> 180.0; android.view.Surface.ROTATION_270 -> 270.0; else -> 0.0
            }
            Math.toDegrees(kotlin.math.atan2(m[1], m[4]).toDouble()) + rot
        }
        DriveService.state.fix?.let { f -> az += android.hardware.GeomagneticField(f.lat.toFloat(), f.lon.toFloat(), 0f, System.currentTimeMillis()).declination }
        az = Police.norm(az)
        compass = if (compass.isNaN()) az else Police.norm(compass + Police.signed(az - compass) * 0.15)
        val now = android.os.SystemClock.uptimeMillis()
        if (now - compassAt < 160 || travelled || gpsHeading() != null) return
        if (!heading.isNaN() && kotlin.math.abs(Police.signed(compass - heading)) < 2.5) return
        compassAt = now
        heading = compass
        refreshMe()
        if (follow) orientCamera(260)
    }

    /** Keeps the map turned the way you're going, with you in view */
    private fun orientCamera(ms: Int) {
        val m = map ?: return
        if (!follow) return
        when (screen) {
            Screen.NAV -> followNav(ms)
            Screen.BROWSE -> {
                val at = here() ?: return
                val cam = m.cameraPosition
                val (top, bottom) = if (drivingMode || !sheetOpen) carPadding()
                    else (topCol.bottom).toDouble().coerceAtLeast(0.0) to bottomCol.height.toDouble()
                val pos = CameraPosition.Builder().target(at).zoom(cam.zoom.coerceAtLeast(12.0)).tilt(cam.tilt)
                    .bearing(if (heading.isNaN()) cam.bearing else heading)
                    .padding(0.0, top, 0.0, bottom).build()
                m.animateCamera(CameraUpdateFactory.newCameraPosition(pos), ms)
            }
            else -> {}
        }
    }

    private var insTop = 0
    private var insBottom = 0
    private var insLeft = 0
    private var insRight = 0
    private var imeBottom = 0
    private var cornerPx = 0
    private var cornerReported = false

    /** Draw the map behind the status bar, the navigation bar and any camera cutout */
    private fun goEdgeToEdge() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) { window.isNavigationBarContrastEnforced = false; window.isStatusBarContrastEnforced = false }
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        themeBars()
    }

    /** Lays the screen out around the bars, cutout and keyboard */
    private fun applyInsets(ins: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            insTop = b.top; insBottom = b.bottom; insLeft = b.left; insRight = b.right
            imeBottom = ins.getInsets(WindowInsets.Type.ime()).bottom
        } else @Suppress("DEPRECATION") {
            insTop = ins.systemWindowInsetTop; insLeft = ins.systemWindowInsetLeft; insRight = ins.systemWindowInsetRight
            insBottom = ins.stableInsetBottom
            imeBottom = if (ins.systemWindowInsetBottom > insBottom + dpi(80f)) ins.systemWindowInsetBottom else 0
            if (Build.VERSION.SDK_INT >= 28) ins.displayCutout?.let { insTop = max(insTop, it.safeInsetTop) }
        }
        cornerPx = screenCorner(ins)
        layoutForScreen()
        val dm = resources.displayMetrics
        val info = "${dm.widthPixels}x${dm.heightPixels} px at ${dm.density}x (${Build.MANUFACTURER} ${Build.MODEL}); " +
            "corners ${cornerPx}px ${if (cornerReported) "reported" else "estimated"}; bars top $insTop bottom $insBottom left $insLeft right $insRight"
        if (info != Logs.screen) { Logs.screen = info; Logs.i("Screen", info) }
    }

    /** The radius of the screen's bottom corners */
    private fun screenCorner(ins: WindowInsets): Int {
        if (Build.VERSION.SDK_INT >= 31) {
            val r = listOf(RoundedCorner.POSITION_BOTTOM_LEFT, RoundedCorner.POSITION_BOTTOM_RIGHT).mapNotNull { ins.getRoundedCorner(it)?.radius }.maxOrNull()
            if (r != null) { cornerReported = true; return r }
        }
        cornerReported = false
        val dm = resources.displayMetrics
        val ratio = max(dm.widthPixels, dm.heightPixels).toDouble() / kotlin.math.min(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        return when { ratio >= 2.0 -> dpi(30f); ratio >= 1.85 -> dpi(18f); else -> 0 }
    }

    /** Places everything clear of the bars and cutout */
    private fun layoutForScreen() {
        val d = resources.displayMetrics.density
        val gap = dpi(10f)
        val m = dpi(7f)
        (topCol.layoutParams as FrameLayout.LayoutParams).setMargins(insLeft + gap, insTop + dpi(6f), insRight + gap, 0)
        topCol.requestLayout()
        topScrim.layoutParams.height = insTop + dpi(16f)
        topScrim.requestLayout()
        (fabRow.layoutParams as LinearLayout.LayoutParams).setMargins(insLeft + gap, 0, insRight + gap, dpi(10f))
        (snack.layoutParams as LinearLayout.LayoutParams).setMargins(insLeft + gap, 0, insRight + gap, dpi(8f))

        val bottomR = ((cornerPx - m) / d).coerceAtLeast(22f)
        val lift = max(0, insBottom - m)
        fun float(v: View, topR: Float, fill: IntArray, l: Float, t: Float, r: Float, b: Float) {
            v.background = neonPanel(rimDp = 1.5f, radii = floatArrayOf(topR, topR, topR, topR, bottomR, bottomR, bottomR, bottomR), fill = fill)
            v.setPadding(dpi(l), dpi(t), dpi(r), dpi(b) + lift)
            (v.layoutParams as LinearLayout.LayoutParams).setMargins(insLeft + m, 0, insRight + m, m)
            v.requestLayout()
        }
        val solid = intArrayOf(withAlpha(Zen.sheetTop, 246), withAlpha(Zen.sheet, 246))
        float(browseSheet, 28f, solid, 14f, 8f, 14f, 8f)
        float(planSheet, 28f, solid, 18f, 16f, 18f, 10f)
        float(navBar, 32f, glassFill(160), 10f, 10f, 10f, 10f)
        driveBar.setPadding(insLeft + m + dpi(10f), 0, insRight + m + dpi(10f), m + lift + dpi(10f))
        edgeM = m; liftPx = lift
        musicPlaced = null; placeMusic()
        playerPanel.setPadding(dpi(20f) + insLeft, dpi(12f), dpi(20f) + insRight, dpi(22f) + insBottom)
        (navOptions.layoutParams as LinearLayout.LayoutParams).setMargins(insLeft + m, 0, insRight + m, dpi(8f))

        searchPanel.setPadding(insLeft, insTop, insRight, max(insBottom, imeBottom))
        drawerBody.setPadding(dpi(20f) + insLeft, dpi(22f) + insTop, dpi(16f), dpi(24f) + insBottom)
        map?.uiSettings?.setAttributionMargins(0, insTop + dpi(8f), insRight + dpi(10f), 0)
    }

    private fun askPermissions() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.ACCESS_FINE_LOCATION; need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.POST_NOTIFICATIONS
        }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BARS) { Spectrum.start(this); renderMusic(); return }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            if (Prefs.alertsOn(this)) startAlerts()
            lastKnown()?.let { map?.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 15.0), 800) }
        } else {
            Toast.makeText(this, "Zentry needs precise location for alerts and directions.", Toast.LENGTH_LONG).show()
        }
    }

    /** Starts the alert service */
    private fun startAlerts() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        if (!DriveService.state.running) DriveService.start(this)
    }

    override fun onStart() { super.onStart(); mapView.onStart() }

    override fun onResume() {
        super.onResume(); mapView.onResume()
        if (Themes.current !== builtTheme) { recreate(); return }
        if (Maps.needsSetup(this)) RegionsActivity.open(this, setup = true)
        if (Prefs.alertsOn(this)) startAlerts()
        showVoiceMode()
        refreshReports(); refreshCams()
        WzSabre.addListener(crowdListener)
        mapView.postDelayed(heatTicker, 30_000L)
        if (Prefs.crowd(this)) WzSabre.connect(this)
        refreshCrowd(); askCrowd()
        startCompass()
        CameraDb.updateIfStale(this) { msg -> if (msg != null) runOnUiThread { if (!isDestroyed) refreshCams() } }
        if (screen == Screen.BROWSE) renderBrowse()
        if (screen == Screen.NAV) { if (!Trip.active) setScreen(Screen.BROWSE) else renderNav() }
        renderPolice()
        if (map != null && wantedLook() != look) loadStyle() else { refreshMe(); refreshHeat() }
        updateMeIcon()
        Music.start(this)
        Music.addListener(musicChanged)
        if (Prefs.musicOn(this)) { Spectrum.start(this); if (Music.hasAccess(this)) askBarsPermission() }
        renderMusic()
        DriveService.listener = {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val f = DriveService.state.fix
                if (screen == Screen.NAV) renderNav()
                else {
                    refreshMe()
                    if (follow && f != null && screen == Screen.BROWSE) orientCamera(900)
                }
                renderPolice()
                renderCrowdBanner()
            }
        }
    }

    override fun onPause() {
        super.onPause(); mapView.onPause()
        DriveService.listener = null
        Music.removeListener(musicChanged)
        Spectrum.stop()
        mapView.removeCallbacks(musicTicker)
        WzSabre.removeListener(crowdListener)
        mapView.removeCallbacks(heatTicker)
        mapView.removeCallbacks(resumeFollow)
        sensors.unregisterListener(compassListener)
    }

    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() {
        style = null; map = null
        isOpen = false
        if (!DriveService.state.running) WzSabre.stop(this)
        super.onDestroy(); mapView.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); mapView.onSaveInstanceState(outState) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawer.visibility == View.VISIBLE -> closeDrawer()
            playerOpen -> closePlayer()
            screen == Screen.SEARCH -> closeSearch()
            screen == Screen.PLAN -> closePlan()
            else -> moveTaskToBack(true)
        }
    }

    private lateinit var musicPill: FrameLayout
    private lateinit var musicBars: MusicBars
    private lateinit var musicArt: ImageView
    private lateinit var musicTitle: TextView
    private lateinit var musicArtist: TextView
    private lateinit var musicPlay: ImageView
    private lateinit var musicProg: View
    private lateinit var playerView: FrameLayout
    private lateinit var playerPanel: LinearLayout
    private lateinit var playerArt: ImageView
    private lateinit var playerTitle: TextView
    private lateinit var playerArtist: TextView
    private lateinit var playerPlay: ImageView
    private lateinit var playerLike: ImageView
    private lateinit var playerShuffle: ImageView
    private lateinit var playerRepeat: ImageView
    private var playerTint = 0
    private lateinit var playerSeek: android.widget.SeekBar
    private lateinit var playerAt: TextView
    private lateinit var playerLength: TextView
    private var playerOpen = false
    private var seeking = false
    private var musicPlaced: String? = null
    private var edgeM = 0
    private var liftPx = 0
    private var movingSince = 0L

    private val musicChanged: () -> Unit = { if (!isDestroyed) renderMusic() }

    private val musicTicker = object : Runnable {
        override fun run() {
            progress()
            if (Music.now?.playing == true) mapView.postDelayed(this, 500)
        }
    }

    private fun rounded(v: View, radiusDp: Float) {
        v.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, view.width, view.height, dpi(radiusDp).toFloat())
        }
        v.clipToOutline = true
    }

    /** The now-playing pill */
    private fun buildMusicPill() {
        musicBars = MusicBars(this).apply { alpha = 0.38f }
        musicArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = gradient(Zen.hot, 10f)
            rounded(this, 10f)
            setOnClickListener { Music.open(this@MapActivity) }
        }
        musicTitle = label("", 14.5f, Zen.text, bold = true).apply { scrolling() }
        musicArtist = label("", 12.5f, Zen.sub).apply { scrolling() }
        musicPlay = iconButton(R.drawable.ic_play, 40f, Zen.cool, Zen.onAccent, 20f) { Music.playPause() }.apply { elevation = 0f }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(8f), 0, dpi(4f), 0)
            addView(musicArt, LinearLayout.LayoutParams(dpi(42f), dpi(42f)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpi(10f), 0, dpi(6f), 0)
                addView(musicTitle); addView(musicArtist)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(tapIcon(R.drawable.ic_skip_prev, 22f) { Music.previous() })
            addView(musicPlay)
            addView(tapIcon(R.drawable.ic_skip_next, 22f) { Music.next() })
        }
        musicProg = View(this).apply { background = gradient(intArrayOf(Zen.cyan, Zen.magenta), 0f, GradientDrawable.Orientation.LEFT_RIGHT); pivotX = 0f; scaleX = 0f }
        musicPill = FrameLayout(this).apply {
            background = neonPanel(18f, rimDp = 1.4f, fill = glassFill(235))
            elevation = dpi(5f).toFloat()
            rounded(this, 18f)
            addView(musicBars, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dpi(4f), dpi(6f), dpi(4f), 0) })
            addView(row, FrameLayout.LayoutParams(-1, -1))
            addView(musicProg, FrameLayout.LayoutParams(-1, dpi(3f), Gravity.BOTTOM))
            setOnClickListener { openPlayer() }
            visibility = View.GONE
        }
    }

    /** The full player, Spotify-style */
    private fun buildMusicPlayer(): View {
        playerArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val artBox = FrameLayout(this).apply {
            background = gradient(Zen.hot, 8f)
            rounded(this, 8f)
            elevation = dpi(12f).toFloat()
            addView(playerArt, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { Music.open(this@MapActivity) }
        }
        playerTitle = label("", 23f, Color.WHITE, bold = true).apply { scrolling() }
        playerArtist = label("", 16f, Color.argb(190, 255, 255, 255)).apply { scrolling() }
        playerAt = label("0:00", 12f, Color.argb(190, 255, 255, 255))
        playerLength = label("", 12f, Color.argb(190, 255, 255, 255))
        playerLike = ImageView(this).apply {
            setImageResource(R.drawable.ic_like); setColorFilter(Color.WHITE)
            val pad = dpi(8f); setPadding(pad, pad, pad, pad)
            setOnClickListener {
                if (Music.toggleLike()) {
                    val l = Music.like
                    if (l != null) { setImageResource(if (!l.liked) R.drawable.ic_liked else R.drawable.ic_like); if (!l.liked) clearColorFilter() else setColorFilter(Color.WHITE) }
                } else Toast.makeText(this@MapActivity, "${Music.now?.let { appName(it.packageName) } ?: "This player"} doesn't let other apps add to liked songs", Toast.LENGTH_LONG).show()
            }
        }
        playerSeek = android.widget.SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255))
            setPadding(dpi(6f), 0, dpi(6f), 0)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, user: Boolean) {
                    if (user) Music.now?.let { playerAt.text = clock(it.durationMs * p / 1000) }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                    seeking = false
                    Music.now?.let { n -> if (n.durationMs > 0) Music.seekTo(n.durationMs * (sb?.progress ?: 0) / 1000) }
                }
            })
        }
        playerPlay = ImageView(this).apply {
            setImageResource(R.drawable.ic_play); setColorFilter(Color.BLACK)
            val pad = dpi(21f); setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            setOnClickListener { Music.playPause() }
        }
        fun skip(res: Int, f: () -> Unit) = ImageView(this).apply {
            setImageResource(res); setColorFilter(Color.WHITE)
            val pad = dpi(14f); setPadding(pad, pad, pad, pad)
            setOnClickListener { f() }
        }
        fun modeButton(res: Int, tap: () -> Boolean, what: String) = ImageView(this).apply {
            setImageResource(res); setColorFilter(Color.WHITE)
            val pad = dpi(11f); setPadding(pad, pad, pad, pad)
            setOnClickListener {
                if (tap()) renderMusic() else Toast.makeText(this@MapActivity, "${Music.now?.let { appName(it.packageName) } ?: "This player"} doesn't let other apps change $what", Toast.LENGTH_LONG).show()
            }
        }
        playerShuffle = modeButton(R.drawable.ic_shuffle, { Music.toggleShuffle() }, "shuffle")
        playerRepeat = modeButton(R.drawable.ic_repeat, { Music.toggleRepeat() }, "repeat")
        val showOffers = View.OnLongClickListener {
            AlertDialog.Builder(this).setTitle("What this player offers").setMessage(Music.diagnostics()).setPositiveButton("OK", null).show(); true
        }
        playerRepeat.setOnLongClickListener(showOffers); playerShuffle.setOnLongClickListener(showOffers)
        val down = ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_down); setColorFilter(Color.WHITE)
            val pad = dpi(10f); setPadding(pad, pad, pad, pad)
            setOnClickListener { closePlayer() }
        }
        playerPanel = object : LinearLayout(this) {
            private var downY = 0f
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) downY = e.y
                return e.actionMasked == MotionEvent.ACTION_MOVE && e.y - downY > dpi(24f) && downY < height / 2
            }
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) downY = e.y
                if (e.actionMasked == MotionEvent.ACTION_MOVE && e.y - downY > dpi(60f)) { closePlayer(); return true }
                return true
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(26f), dpi(8f), dpi(26f), dpi(26f))
            addView(View(context).apply { background = gradient(intArrayOf(Color.argb(150, 255, 255, 255), Color.argb(150, 255, 255, 255)), 2f, GradientDrawable.Orientation.LEFT_RIGHT) },
                LinearLayout.LayoutParams(dpi(42f), dpi(4f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dpi(16f) })
            addView(artBox, LinearLayout.LayoutParams(dpi(10f), dpi(10f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dpi(18f) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(playerTitle); addView(playerArtist)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dpi(8f) })
                addView(playerLike, LinearLayout.LayoutParams(dpi(46f), dpi(46f)))
            })
            addView(playerSeek, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(14f); setMargins(-dpi(6f), dpi(14f), -dpi(6f), 0) })
            addView(LinearLayout(context).apply {
                addView(playerAt, LinearLayout.LayoutParams(0, -2, 1f))
                addView(playerLength)
            })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpi(8f), 0, 0)
                addView(playerShuffle, LinearLayout.LayoutParams(dpi(46f), dpi(46f)))
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(skip(R.drawable.ic_skip_prev) { Music.previous() }, LinearLayout.LayoutParams(dpi(62f), dpi(62f)))
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(playerPlay, LinearLayout.LayoutParams(dpi(78f), dpi(78f)))
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(skip(R.drawable.ic_skip_next) { Music.next() }, LinearLayout.LayoutParams(dpi(62f), dpi(62f)))
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(playerRepeat, LinearLayout.LayoutParams(dpi(46f), dpi(46f)))
            })
            setOnClickListener { }
        }
        val dm = resources.displayMetrics
        val artSide = minOf(minOf(dm.widthPixels, dpi(520f)) - dpi(52f), (dm.heightPixels * 0.34f).toInt())
        (artBox.layoutParams as LinearLayout.LayoutParams).apply { width = artSide; height = artSide }
        playerView = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(110, 0, 0, 0))
            setOnClickListener { closePlayer() }
            addView(playerPanel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                val maxW = dpi(520f)
                if (resources.displayMetrics.widthPixels > maxW) { width = maxW; gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL }
            })
            visibility = View.GONE
        }
        return playerView
    }

    private fun appName(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("This player")

    /** A deep version of the artwork's average colour, for the top of the player */
    private fun artColour(b: android.graphics.Bitmap?): Int {
        if (b == null) return Color.parseColor("#3a3a3a")
        val s = android.graphics.Bitmap.createScaledBitmap(b, 12, 12, true)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        for (x in 0 until 12) for (y in 0 until 12) { val c = s.getPixel(x, y); r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++ }
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (bl / n).toInt(), hsv)
        hsv[1] = (hsv[1] * 1.15f).coerceAtMost(1f)
        hsv[2] = hsv[2].coerceIn(0.35f, 0.6f)
        return Color.HSVToColor(hsv)
    }

    /** One line that scrolls across when it's too long to fit, fading out at the edges */
    private fun TextView.scrolling() {
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.MARQUEE
        marqueeRepeatLimit = -1
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dpi(22f))
        isSelected = true
    }

    /** Sets the text without restarting the scroll when it hasn't changed */
    private fun TextView.setIfNew(t: String) { if (text.toString() != t) { text = t; isSelected = true } }

    private fun clock(ms: Long): String { val s = ms / 1000; return "${s / 60}:${"%02d".format(s % 60)}" }

    private fun speedKmh() = ((DriveService.state.result?.speedMps ?: DriveService.state.fix?.speedMps)?.takeIf { !it.isNaN() } ?: 0.0) * 3.6

    /** Opens the full player */
    private fun openPlayer() {
        if (Music.now == null) return
        playerOpen = true
        playerPanel.setPadding(dpi(26f) + insLeft, dpi(12f), dpi(26f) + insRight, insBottom + dpi(22f))
        playerView.visibility = View.VISIBLE
        playerPanel.translationY = dpi(520f).toFloat()
        playerPanel.animate().translationY(0f).setDuration(240).start()
        renderMusic()
    }

    private fun closePlayer() {
        if (!playerOpen) return
        playerOpen = false
        playerPanel.animate().translationY(playerPanel.height.toFloat()).setDuration(200).withEndAction { playerView.visibility = View.GONE }.start()
    }

    private fun renderMusic() {
        if (!::musicPill.isInitialized) return
        val n = Music.now
        if (n != null) {
            musicTitle.setIfNew(n.title)
            musicArtist.setIfNew(n.artist.ifBlank { n.album })
            musicArt.setImageBitmap(n.art)
            musicPlay.setImageResource(if (n.playing) R.drawable.ic_pause else R.drawable.ic_play)
            playerTitle.setIfNew(n.title)
            playerArtist.setIfNew(listOf(n.artist, n.album).filter { it.isNotBlank() }.joinToString(" · "))
            playerArt.setImageBitmap(n.art)
            playerPlay.setImageResource(if (n.playing) R.drawable.ic_pause else R.drawable.ic_play)
            val tint = artColour(n.art)
            if (tint != playerTint) {
                playerTint = tint
                playerPanel.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(tint, Color.parseColor("#121212"))).apply {
                    cornerRadii = floatArrayOf(dpi(28f).toFloat(), dpi(28f).toFloat(), dpi(28f).toFloat(), dpi(28f).toFloat(), 0f, 0f, 0f, 0f)
                }
            }
            val green = Color.parseColor("#1ED760")
            playerShuffle.setColorFilter(if (Music.shuffle?.on == true) green else Color.WHITE)
            playerRepeat.setColorFilter(if (Music.repeat?.on == true) green else Color.WHITE)
            playerRepeat.setImageResource(if (Music.repeat?.one == true && Music.repeat?.on == true) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
            val like = Music.like
            playerLike.visibility = View.VISIBLE
            playerLike.setImageResource(if (like?.liked == true) R.drawable.ic_liked else R.drawable.ic_like)
            if (like?.liked == true) playerLike.clearColorFilter() else playerLike.setColorFilter(Color.WHITE)
            playerLength.text = if (n.durationMs > 0) clock(n.durationMs) else ""
        } else closePlayer()
        val delay = Music.barsDelayMs(this)
        musicBars.delayMs = delay
        musicBars.wake()
        if (n?.playing == true && Prefs.musicOn(this)) Spectrum.start(this)
        progress()
        mapView.removeCallbacks(musicTicker)
        if (n?.playing == true) mapView.postDelayed(musicTicker, 500)
        placeMusic()
    }

    private fun progress() {
        val n = Music.now ?: return
        val f = if (n.durationMs > 0) n.positionNow().toFloat() / n.durationMs else 0f
        musicProg.scaleX = f
        if (playerOpen && !seeking) {
            playerSeek.progress = (f * 1000).toInt()
            playerAt.text = clock(n.positionNow())
        }
    }

    /** Puts the pill where it belongs */
    private fun placeMusic() {
        if (!::musicPill.isInitialized || !::driveBar.isInitialized) return
        val want = Prefs.musicOn(this) && Music.showPill() && (screen == Screen.BROWSE || screen == Screen.NAV)
        val where = when {
            !want -> "off"
            screen == Screen.NAV -> "nav"
            drivingMode -> "driving"
            else -> "browse"
        }
        if (where == musicPlaced) return
        musicPlaced = where
        android.transition.TransitionManager.beginDelayedTransition(bottomCol, android.transition.AutoTransition().setDuration(180))
        (musicPill.parent as? android.view.ViewGroup)?.removeView(musicPill)
        val m = edgeM.takeIf { it > 0 } ?: dpi(7f)
        driveBar.setPadding(driveBar.paddingLeft, 0, driveBar.paddingRight, if (where == "driving") dpi(10f) else m + liftPx + dpi(10f))
        if (where == "off") { musicPill.visibility = View.GONE; return }
        val lp = LinearLayout.LayoutParams(-1, dpi(58f)).apply {
            setMargins(insLeft + m + dpi(3f), 0, insRight + m + dpi(3f), if (where == "driving") m + liftPx else dpi(8f))
        }
        val at = when (where) {
            "nav" -> bottomCol.indexOfChild(navOptions)
            "driving" -> bottomCol.indexOfChild(driveBar) + 1
            else -> bottomCol.indexOfChild(browseSheet)
        }
        bottomCol.addView(musicPill, at, lp)
        musicPill.visibility = View.VISIBLE
        musicBars.wake()
    }

    private fun musicMenuText() = when {
        !Prefs.musicOn(this) -> "Show what's playing (Spotify or any music app) on the map"
        !Music.hasAccess(this) -> "Needs notification access: tap to turn it on"
        Music.now == null -> "On · nothing playing"
        else -> "On · ${Music.now?.title}"
    }

    /** Turning music on asks for what it needs */
    private fun setMusicOn(on: Boolean) {
        Prefs.set(this, "musicOn", on)
        if (!on) { Music.stop(); Spectrum.stop(); musicPlaced = null; placeMusic(); closePlayer(); renderDrawer(); return }
        if (!Music.hasAccess(this)) {
            AlertDialog.Builder(this).setTitle("Show what's playing")
                .setMessage("To show the song and its controls, Android needs you to turn on notification access for Zentry " +
                    "(on the next screen, find Zentry and switch it on).\n\nZentry only uses it to see the music player " +
                    "(Spotify or any other app). It doesn't read your notifications, and nothing leaves the phone.")
                .setPositiveButton("Open settings") { _, _ -> runCatching { startActivity(Music.accessSettings()) } }
                .setNegativeButton("Not now", null).show()
        } else askBarsPermission()
        Music.start(this); Spectrum.start(this); renderMusic(); renderDrawer()
    }

    /** The real bars read the phone's sound output */
    private fun askBarsPermission() {
        if (Prefs.musicBars(this) != "real" || Spectrum.allowed(this) || Prefs.askedBars(this)) return
        Prefs.set(this, "askedBars", true)
        AlertDialog.Builder(this).setTitle("Bars that move with the music")
            .setMessage("The equaliser bars follow the music as the phone plays it. Android asks for this under the " +
                "microphone permission, but Zentry never uses the microphone: road and engine noise can't move the bars, " +
                "and nothing is recorded.\n\nWithout it, the bars just move gently while music plays.")
            .setPositiveButton("Continue") { _, _ -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_BARS) }
            .setNegativeButton("Gentle bars") { _, _ -> Prefs.set(this, "musicBars", "gentle") }.show()
    }

    private var meShown: String? = null

    /** Settings may have changed your icon: redraw it on the map */
    private fun updateMeIcon() {
        val s = liveStyle() ?: return
        val sig = MeArrow.signature(this)
        if (sig == meShown) return
        meShown = sig
        s.addImage("me-arrow", MeArrow.bitmap(this))
        s.getLayerAs<SymbolLayer>("me")?.setProperties(iconPitchAlignment(
            if (MeArrow.usingCar(this)) Property.ICON_PITCH_ALIGNMENT_MAP else Property.ICON_PITCH_ALIGNMENT_VIEWPORT))
        refreshMe()
    }

    private fun here(): LatLng? = DriveService.state.fix?.let { LatLng(it.lat, it.lon) } ?: lastKnown()

    private fun lastKnown(): LatLng? {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val l = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        return l?.let { LatLng(it.latitude, it.longitude) }
    }

    private fun compass(deg: Int) = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[(((deg % 360) + 360) % 360 + 22) / 45 % 8]
}
