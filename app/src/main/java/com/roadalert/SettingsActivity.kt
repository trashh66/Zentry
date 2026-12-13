package com.roadalert

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

@SuppressLint("SetTextI18n")
class SettingsActivity : Activity() {
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        PressFx.onTouch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    companion object {
        private const val REQ_CAR = 21
        const val SHOW_TRAFFIC_KEY = "showTrafficKey"
    }
    private var keyBox: android.widget.EditText? = null
    private lateinit var col: LinearLayout
    private lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    private val closers = mutableMapOf<String, () -> Unit>()
    private val open = mutableSetOf<String>()
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val toKey = savedInstanceState == null && intent.getBooleanExtra(SHOW_TRAFFIC_KEY, false)
        if (toKey) open += "routing"
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        title = "Settings"
        window.statusBarColor = Zen.night
        window.navigationBarColor = Zen.night
        themeBars()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dpi(18f); setPadding(p, p, p, p)
        }
        col = root
        scroll = ScrollView(this)
        setContentView(scroll.apply {
            background = gradient(intArrayOf(Zen.sheetTop, Zen.sheet, Zen.night), 0f, android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM)
            addView(root)
        })
        if (toKey) handler.post { keyBox?.requestFocus() }
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    override fun onPause() {
        super.onPause()
        DriveService.settingsChanged()
    }

    private fun note(t: String) = col.addView(TextView(this).apply { text = t; textSize = 13f; setTextColor(Zen.sub); setPadding(0, dpi(2f), 0, dpi(4f)) })

    /** A web link: underlined accent text that opens [url] in the browser */
    private fun link(t: String, url: String) = col.addView(TextView(this).apply {
        text = android.text.SpannableString(t).apply { setSpan(android.text.style.UnderlineSpan(), 0, t.length, 0) }
        textSize = 15f; setTextColor(Zen.cyan); typeface = Typeface.DEFAULT_BOLD
        gravity = android.view.Gravity.CENTER_VERTICAL; minHeight = dpi(44f)
        setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { Toast.makeText(this@SettingsActivity, url, Toast.LENGTH_LONG).show() }
        }
    })

    private fun check(t: String, on: Boolean, f: (Boolean) -> Unit) = col.addView(CheckBox(this).apply {
        text = t; isChecked = on; textSize = 15f; vice()
        setOnCheckedChangeListener { _, v -> f(v) }
    })

    private fun radio(t: String) = RadioButton(this).apply { text = t; id = android.view.View.generateViewId(); textSize = 15f; vice() }

    /** Slider over [values], showing the chosen one with [fmt] */
    private fun slider(title: String, values: List<Int>, current: Int, fmt: (Int) -> String, save: (Int) -> Unit) {
        val label = TextView(this).apply { textSize = 15f; setTextColor(Zen.text) }
        val idx = values.indexOfFirst { it >= current }.let { if (it < 0) values.lastIndex else it }
        label.text = "$title: ${fmt(values[idx])}"
        col.addView(label)
        col.addView(SeekBar(this).apply {
            max = values.lastIndex; progress = idx
            progressTintList = android.content.res.ColorStateList.valueOf(Zen.magenta)
            thumbTintList = android.content.res.ColorStateList.valueOf(Zen.cyan)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, user: Boolean) { label.text = "$title: ${fmt(values[p])}"; save(values[p]) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
    }

    private var buttonCount = 0
    private fun button(t: String, f: () -> Unit) = col.addView(TextView(this).apply {
        text = t; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Zen.onAccent)
        background = gradient(if (buttonCount++ % 2 == 0) Zen.hot else Zen.dusk, 22f, android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT)
        setPadding(dpi(18f), dpi(11f), dpi(18f), dpi(11f))
        setOnClickListener { f() }
    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dpi(6f); bottomMargin = dpi(4f) })

    /** Opens the phone's picker for a picture of the car */
    private fun pickCar() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        runCatching { startActivityForResult(i, REQ_CAR) }.onFailure { Toast.makeText(this, "No picture picker on this phone", Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAR) return
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            val msg = runCatching { MeArrow.saveCar(this, uri) }.getOrElse { Logs.w("Vehicle", "couldn't save the picture", it); "Couldn't use that picture" }
            Toast.makeText(this, msg ?: "Your car is on the map. Check it points up in the preview.", Toast.LENGTH_LONG).show()
        }
        build()
    }

    /** One collapsible group */
    private fun section(key: String, title: String, summary: String, content: () -> Unit) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpi(4f), 0, dpi(10f))
            visibility = if (key in open) android.view.View.VISIBLE else android.view.View.GONE
        }
        val chevron = TextView(this).apply {
            text = "›"; textSize = 26f; setTextColor(Zen.sub); gravity = android.view.Gravity.CENTER
            rotation = if (key in open) 90f else 0f
        }
        val name = TextView(this).apply {
            text = title; textSize = 18f; typeface = CONDENSED; letterSpacing = 0.04f; setTextColor(Zen.text)
        }
        val sub = TextView(this).apply { text = summary; textSize = 13f; setTextColor(Zen.sub); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dpi(12f), 0, dpi(12f))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(sub) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chevron, LinearLayout.LayoutParams(dpi(28f), dpi(28f)))
            isClickable = true
            setOnClickListener { h ->
                val show = key !in open
                val before = IntArray(2).also { h.getLocationOnScreen(it) }[1]
                if (show) closers.filterKeys { it != key }.values.toList().forEach { it() }
                if (show) open.add(key) else open.remove(key)
                body.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
                chevron.animate().rotation(if (show) 90f else 0f).setDuration(160).start()
                val vto = root.viewTreeObserver
                vto.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (vto.isAlive) vto.removeOnPreDrawListener(this) else root.viewTreeObserver.removeOnPreDrawListener(this)
                        val now = IntArray(2).also { h.getLocationOnScreen(it) }[1]
                        if (now != before) scroll.scrollBy(0, now - before)
                        return true
                    }
                })
            }
        }
        closers[key] = {
            open.remove(key); body.visibility = android.view.View.GONE
            chevron.animate().rotation(0f).setDuration(160).start()
        }
        root.addView(head)
        root.addView(android.view.View(this).apply { setBackgroundColor(withAlpha(Zen.sub, 50)) }, LinearLayout.LayoutParams(-1, 1))
        root.addView(body)
        col = body
        content()
        col = root
    }

    private fun build() {
        root.removeAllViews()
        closers.clear()
        keyBox = null
        col = root
        buttonCount = 0
        val ctx = this
        root.addView(LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_back); setColorFilter(Zen.text)
                val p = dpi(10f); setPadding(p, p, p, p)
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dpi(44f), dpi(44f)))
            addView(TextView(context).apply { text = "Settings"; textSize = 26f; typeface = CONDENSED; setTextColor(Zen.text); setPadding(dpi(6f), 0, 0, dpi(2f)) })
        })
        fun kmhText(v: Int) = if (Units.imperial(ctx)) "${Math.round(v / 1.609344)} mph" else "$v km/h"
        val mapName = MapLook.OPTIONS.firstOrNull { it.first == Prefs.mapStyle(ctx) }?.second?.substringBefore(" (")?.substringBefore(":") ?: ""

        section("look", "Appearance", "${Themes.current.label} · $mapName") {
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                val ids = Themes.ALL.map { t -> radio(t.label).also { addView(it) }.id }
                check(ids[Themes.ALL.indexOf(Themes.current)])
                setOnCheckedChangeListener { _, id ->
                    val t = Themes.ALL[ids.indexOf(id)]
                    if (t !== Themes.current) {
                        Themes.set(ctx, t.id)
                        DriveService.refreshOverlay()
                        handler.post { recreate() }
                    }
                }
            })
            label("Map")
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                val opts = MapLook.OPTIONS
                val ids = opts.map { (_, t) -> radio(t).also { addView(it) }.id }
                check(ids[opts.indexOfFirst { it.first == Prefs.mapStyle(ctx) }.coerceAtLeast(0)])
                setOnCheckedChangeListener { _, id -> Prefs.set(ctx, "mapStyle", opts[ids.indexOf(id)].first) }
            })
            label("Units")
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.HORIZONTAL
                val ids = listOf("Kilometres, km/h", "Miles, mph").map { radio(it).also { r -> addView(r) }.id }
                check(ids[if (Units.imperial(ctx)) 1 else 0])
                setOnCheckedChangeListener { _, id -> Units.set(ctx, ids.indexOf(id) == 1); DriveService.refreshOverlay() }
            })
            check("Show petrol stations", Prefs.showFuel(this)) { Prefs.set(this, "showFuel", it) }
            check("Show range rings", Prefs.showRings(this)) { Prefs.set(this, "showRings", it); build() }
            if (Prefs.showRings(this)) {
                listOf(500 to "500 m ring", 1000 to "1 km ring", 2000 to "2 km ring").forEachIndexed { i, (m, t) ->
                    check(t, Prefs.ring(this, m)) { Prefs.set(this, "ring$m", it) }
                    (col.getChildAt(col.childCount - 1) as CheckBox).apply { setTextColor(Themes.current.rings[i]); setPadding(dpi(28f), 0, 0, 0) }
                }
            }
        }

        section("vehicle", "Your vehicle", if (MeArrow.usingCar(ctx)) "My car picture" else "Arrow") {
            val preview = android.widget.ImageView(this).apply {
                setImageBitmap(MeArrow.bitmap(ctx))
                background = rounded(withAlpha(Zen.night, 230), 14f)
                scaleType = android.widget.ImageView.ScaleType.CENTER
                setPadding(0, dpi(10f), 0, dpi(10f))
            }
            col.addView(preview, LinearLayout.LayoutParams(-1, dpi(130f)).apply { topMargin = dpi(6f); bottomMargin = dpi(6f) })
            fun redrawPreview() = preview.setImageBitmap(MeArrow.bitmap(ctx))
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.HORIZONTAL
                val opts = listOf("arrow" to "Arrow", "car" to "My car picture")
                val ids = opts.map { (_, t) -> radio(t).also { addView(it) }.id }
                check(ids[if (MeArrow.usingCar(ctx)) 1 else 0])
                setOnCheckedChangeListener { _, id ->
                    val v = opts[ids.indexOf(id)].first
                    if (v == "car" && !MeArrow.carFile(ctx).exists()) pickCar() else { Prefs.set(ctx, "meIcon", v); redrawPreview() }
                }
            })
            button(if (MeArrow.carFile(this).exists()) "Choose a different picture" else "Choose a picture of your car") { pickCar() }
            if (MeArrow.usingCar(this)) {
                label("The front of the car in the picture points")
                col.addView(RadioGroup(this).apply {
                    orientation = RadioGroup.HORIZONTAL
                    val opts = listOf(0 to "Up", 90 to "Right", 180 to "Down", 270 to "Left")
                    val ids = opts.map { (_, t) -> radio(t).also { addView(it) }.id }
                    check(ids[opts.indexOfFirst { it.first == Prefs.carFacing(ctx) }.coerceAtLeast(0)])
                    setOnCheckedChangeListener { _, id -> Prefs.set(ctx, "carFacing", opts[ids.indexOf(id)].first); redrawPreview() }
                })
                slider("Size", (9..24).map { it * 4 }, Prefs.carSize(this), { "$it" + if (it == 56) " (normal)" else "" }) {
                    Prefs.set(this, "carSize", it); redrawPreview()
                }
            }
            check("Glow round your icon", Prefs.meGlow(this)) { Prefs.set(this, "meGlow", it); redrawPreview() }
        }

        val modes = listOf("silent" to "Nothing", "alerts" to "Alerts only", "full" to "Alerts and directions")
        val modeName = modes.firstOrNull { it.first == Prefs.voiceMode(ctx) }?.second ?: "Alerts only"
        section("voice", "Voice & alerts", "$modeName · ${if (Prefs.voiceName(ctx) == "alba") "Zoe" else "Phone voice"}") {
            label("Speak")
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                val ids = modes.map { (_, t) -> radio(t).also { addView(it) }.id }
                check(ids[modes.indexOfFirst { it.first == Prefs.voiceMode(ctx) }.coerceAtLeast(0)])
                setOnCheckedChangeListener { _, id -> DriveService.setVoiceMode(ctx, modes[ids.indexOf(id)].first) }
            })
            label("Voice")
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                val opts = listOf("alba" to "Zoe (built in, works offline)", "phone" to "The phone's own voice")
                val ids = opts.map { (_, t) -> radio(t).also { addView(it) }.id }
                check(ids[opts.indexOfFirst { it.first == Prefs.voiceName(ctx) }.coerceAtLeast(0)])
                setOnCheckedChangeListener { _, id -> Prefs.set(ctx, "voiceName", opts[ids.indexOf(id)].first); if (opts[ids.indexOf(id)].first == "alba") Alba.warmUp(ctx) }
            })
            button("Hear the voice") { previewVoice() }
            check("Censor Zoe", Prefs.censorZoe(this)) { Prefs.censorZoe(this, it) }
            note("On: plain alerts with no swearing or slang.")
            slider("Volume", (1..10).map { it * 10 }, Prefs.albaVolume(this), { "$it%" + if (it == 50) " (normal)" else "" }) { Prefs.set(this, "albaVolume", it) }
            label("Music while Zentry speaks")
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.HORIZONTAL
                val opts = listOf("duck" to "Turn it down", "pause" to "Pause it")
                val ids = opts.map { (_, t) -> radio(t).also { addView(it) }.id }
                check(ids[opts.indexOfFirst { it.first == Prefs.musicWhileSpeaking(ctx) }.coerceAtLeast(0)])
                setOnCheckedChangeListener { _, id -> Prefs.set(ctx, "musicWhileSpeaking", opts[ids.indexOf(id)].first) }
            })
            note("Still too loud under the voice? Choose Pause.")
            slider("Stay quiet below", listOf(0, 10, 20, 30, 40, 50, 60), Prefs.muteBelowKmh(this), { if (it == 0) "never" else kmhText(it) }) { Prefs.set(this, "muteBelow", it) }
            slider("Warn ahead by", listOf(15, 20, 25, 30, 40, 50, 60), Prefs.warnSeconds(this), { "$it s of driving" }) { Prefs.set(this, "warnSeconds", it) }
            check("Beep when over the speed limit", Prefs.overspeedBeep(this)) { Prefs.set(this, "overspeedBeep", it) }
            slider("Over-limit tolerance", listOf(0, 2, 3, 5, 8, 10), Prefs.toleranceKmh(this), { "+${kmhText(it)}" }) { Prefs.set(this, "tolerance", it) }
        }

        section("music", "Music", if (Prefs.musicOn(ctx)) "Shown on the map" else "Off") {
            check("Show what's playing", Prefs.musicOn(this)) { on ->
                Prefs.set(this, "musicOn", on)
                if (on) { Music.start(this); if (!Music.hasAccess(this)) runCatching { startActivity(Music.accessSettings()) } } else { Music.stop(); Spectrum.stop() }
                build()
            }
            if (Prefs.musicOn(this) && !Music.hasAccess(this)) {
                note("Android only shares what's playing with apps that have notification access.")
                button("Turn on notification access") { runCatching { startActivity(Music.accessSettings()) } }
            }
            label("Equaliser bars")
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                val opts = listOf("real" to "Move with the music", "gentle" to "Gentle movement")
                val ids = opts.map { (_, t) -> radio(t).also { addView(it) }.id }
                check(ids[opts.indexOfFirst { it.first == Prefs.musicBars(ctx) }.coerceAtLeast(0)])
                setOnCheckedChangeListener { _, id ->
                    val v = opts[ids.indexOf(id)].first
                    Prefs.set(ctx, "musicBars", v)
                    if (v == "real" && !Spectrum.allowed(ctx)) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 8)
                }
            })
            note("“Move with the music” reads the sound output, not the microphone. Nothing is recorded.")
            slider("Bars delay (Bluetooth)", (0..20).map { it * 25 }, Prefs.barsDelayMs(this), { if (it == 0) "none" else "$it ms" + if (it == 250) " (typical)" else "" }) { Prefs.set(this, "barsDelayMs", it) }
            button("Check my player's controls") {
                android.app.AlertDialog.Builder(this).setTitle("What this player offers").setMessage(Music.diagnostics()).setPositiveButton("OK", null).show()
            }
        }

        val installed = WzSabre.isInstalled(this)
        section("waze", "Live Waze alerts", if (!installed) "wzsabre not installed" else if (Prefs.crowd(ctx)) WzSabre.summary() else "Off") {
            check("Warn me about live alerts", Prefs.crowd(this)) { Prefs.set(this, "crowd", it); WzSabre.settingsChanged(this) }
            val cg = Prefs.crowdGroups(this).toMutableSet()
            CrowdKind.GROUPS.forEach { (g, t) ->
                check(t, g in cg) { on -> if (on) cg.add(g) else cg.remove(g); Prefs.set(this, "crowdGroups", cg.toSet()) }
                (col.getChildAt(col.childCount - 1) as CheckBox).setPadding(dpi(28f), 0, 0, 0)
            }
            note(if (!installed) "Needs the free wzsabre app. Install it from wzsabre.rocks and set it up once."
                else "Via wzsabre: ${WzSabre.summary()}${WzSabre.plugin?.let { " · $it" } ?: ""}")
            link("wzsabre.rocks", WzSabre.DOWNLOAD_URL)
            if (!installed) button("Get wzsabre") { WzSabre.openPlugin(this) }
            else {
                button("Open wzsabre") { WzSabre.openPlugin(this) }
                button("Start wzsabre now") { WzSabre.wake(this) }
            }
            col.addView(TextView(this).apply { text = "Floating alert over other apps"; textSize = 15f; setTextColor(Zen.text); setPadding(0, dpi(14f), 0, 0) })
            val canDraw = Settings.canDrawOverlays(this)
            check("Show speed and next alert over other apps", Prefs.overlay(this) && canDraw) { on ->
                if (on && !Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Allow “Display over other apps” for Zentry, then come back", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                Prefs.set(this, "overlay", on)
                DriveService.refreshOverlay()
            }
        }

        val groups = Prefs.groups(this).toMutableSet()
        val s = CameraDb.store
        section("cams", "Cameras", if (s != null) "${"%,d".format(s.size)} cameras" else if (CameraDb.downloaded(ctx)) "Loading…" else "Not downloaded") {
            listOf(
                "speed" to "Speed cameras", "red" to "Red light cameras", "section" to "Average speed zones",
                "bus" to "Bus lane cameras", "zone" to "Restricted zone cameras", "other" to "Other cameras",
            ).forEach { (g, t) ->
                check(t, g in groups) { on -> if (on) groups.add(g) else groups.remove(g); Prefs.set(this, "groups", groups.toSet()) }
            }
            check("Only cameras facing my direction", Prefs.useDirection(this)) { Prefs.set(this, "useDir", it) }
            note("Turn this off if you miss real cameras.")
            note(when {
                !CameraDb.downloaded(this) -> "Database not downloaded yet."
                s == null -> "Downloaded (${Prefs.dbDate(this)}), loading…"
                else -> "${"%,d".format(s.size)} cameras · ${s.sourceName} · ${s.sourceDate}"
            })
            note("The cameras are the ExCam file from wzsabre.rocks, where you can also get it yourself.")
            link("wzsabre.rocks", WzSabre.DOWNLOAD_URL)
            button(if (CameraDb.downloaded(this)) "Check for newer cameras" else "Download cameras") {
                Toast.makeText(this, "Checking…", Toast.LENGTH_SHORT).show()
                Thread {
                    val msg = runCatching { CameraDb.update(this, force = !CameraDb.downloaded(this)) }.getOrElse { "Failed: ${it.message}" }
                    handler.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); build() }
                }.start()
            }
        }

        val entries = Maps.entries(this)
        val waiting = MapDownloads.queued(this)
        val nsw = Maps.inNsw(this)
        val fmt = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        section("routing", "Maps & traffic", "${entries.size} road map${if (entries.size == 1) "" else "s"}" +
            (if (waiting.isNotEmpty()) " · ${waiting.size} downloading" else "") + (if (nsw) " · traffic ${if (Traffic.enabled(ctx)) "on" else "off"}" else "")) {
            label("Road maps")
            if (entries.isEmpty() && waiting.isEmpty()) note("No road maps yet: routes are planned from online roads, which is slower.")
            val roads = Nav.roads(this)
            for (e in entries) {
                val name = Maps.name(this, e)
                val pack = roads?.maps?.firstOrNull { it.name == name }?.pack
                val date = pack?.dataTime?.takeIf { it > 0 }?.let { fmt.format(it) } ?: fmt.format(e.madeAt)
                note("$name: OpenStreetMap $date" +
                    (if (Maps.NSW in e.regions) (if (pack?.hasLimits == true) ", with official NSW speed limits and school zones" else "; updating adds the official NSW speed limits and school zones") else "") + ".")
                val ids = e.regions
                button("Update ${if (ids.size > 1) "these" else name}") {
                    MapDownloads.add(this, ids)
                    Toast.makeText(this, "Updating: progress is in the notification", Toast.LENGTH_LONG).show(); build()
                }
                button("Remove ${if (ids.size > 1) "these" else name}") {
                    android.app.AlertDialog.Builder(this).setTitle("Remove $name?")
                        .setMessage("Routes there will be planned from online roads (slower) until you add it again.")
                        .setPositiveButton("Remove") { _, _ -> ids.forEach { Maps.remove(this, it) }; build() }
                        .setNegativeButton("Cancel", null).show()
                }
            }
            if (waiting.isNotEmpty()) {
                val cat = Maps.catalog(this)
                note("Downloading: " + waiting.joinToString(", ") { cat.region(it)?.name ?: it } +
                    (if (MapUpdateService.running && MapUpdateService.status.isNotEmpty()) "\n${MapUpdateService.status}" else ""))
                if (MapUpdateService.running) button("Stop downloading") { waiting.forEach { MapDownloads.cancel(this, it) }; MapUpdateService.stop(this); build() }
                else button("Carry on downloading") { MapUpdateService.start(this); build() }
            }
            val failed = MapDownloads.failures(this)
            if (failed.isNotEmpty()) {
                val cat = Maps.catalog(this)
                note(failed.entries.joinToString("\n") { "Couldn't get ${cat.region(it.key)?.name ?: it.key}: ${it.value}" })
                button("Try again") { MapDownloads.add(this, failed.keys); build() }
            }
            button("Add a state or province…") { RegionsActivity.open(this, setup = false) }
            label("Route search")
            button("Method: ${Nav.mode(this).label} (tap to change)") {
                val modes = Nav.Mode.entries
                Nav.setMode(this, modes[(modes.indexOf(Nav.mode(this)) + 1) % modes.size]); build()
            }
            check("Draw the area the search looked at", Prefs.showExplored(this)) { Prefs.set(this, "showExplored", it) }
            if (nsw) {
            label("Live traffic")
            note("Live Traffic NSW needs your own free API key from Transport for NSW (opendata.transport.nsw.gov.au).")
            check("Avoid closures and delays when routing", Traffic.enabled(this)) { Traffic.setEnabled(this, it); build() }
            val trafficStatus = TextView(this).apply { text = Traffic.status(this@SettingsActivity); textSize = 13f; setTextColor(Zen.sub); setPadding(0, dpi(2f), 0, dpi(4f)) }
            col.addView(trafficStatus)
            col.addView(android.widget.EditText(this).apply {
                keyBox = this
                hint = "Your Live Traffic NSW API key"
                setText(Traffic.customKey(this@SettingsActivity))
                textSize = 14f; setSingleLine(); setTextColor(Zen.text); setHintTextColor(Zen.sub); zenInput()
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                setOnFocusChangeListener { v, has -> if (!has) Traffic.setCustomKey(this@SettingsActivity, (v as android.widget.EditText).text.toString()) }
                setOnEditorActionListener { v, _, _ -> Traffic.setCustomKey(this@SettingsActivity, v.text.toString()); v.clearFocus(); false }
            })
            button("Check live traffic now") {
                trafficStatus.text = "Checking…"
                Thread { runCatching { Traffic.refresh(this, force = true) }; runOnUiThread { if (!isDestroyed) trafficStatus.text = Traffic.status(this) } }.start()
            }
            }
        }

        val hs = runCatching { HeatDb.get(this).stats() }.getOrNull()
        section("heat", "Heat map", (if (HeatService.running) "Collecting" else "Stopped") + (hs?.let { " · ${"%,d".format(it.total)} alerts" } ?: "")) {
            note("Collects Waze alerts across the regions you drive in, in the background so the heat map shows where police usually are. Needs wzsabre.")
            val rounds = Prefs.sweepRounds(this)
            note(buildString {
                append(if (HeatService.running) "Running · ${HeatService.progress}" else "Stopped")
                if (hs != null) {
                    val police = (hs.byKind[CrowdKind.POLICE.name] ?: 0) + (hs.byKind[CrowdKind.MOBILE_CAMERA.name] ?: 0)
                    append("\n${"%,d".format(hs.total)} alerts saved (${"%,d".format(police)} police) · +${"%,d".format(hs.last24h)} in 24 hours")
                }
                if (rounds > 0) append("\n$rounds full rounds, last ${AlertEngine.ageText((System.currentTimeMillis() - Prefs.sweepRoundAt(this@SettingsActivity)) / 60_000)}")
            })
            if (HeatService.running) button("Stop collecting") { HeatService.stop(this); handler.postDelayed({ build() }, 300) }
            else button("Start collecting") {
                if (!WzSabre.isInstalled(this)) { Toast.makeText(this, "Install wzsabre first", Toast.LENGTH_LONG).show(); return@button }
                HeatService.start(this)
                WzSabre.wake(this)
                handler.postDelayed({ build() }, 300)
            }
            slider("Ask about one area every", listOf(8, 10, 15, 20, 30, 60), Prefs.heatInterval(this), {
                val n = SweepPlan(Prefs.sweepSplit(this)).cells().size
                "$it s (a full round every ~${Math.round(n * it / 60.0)} min)"
            }) { Prefs.set(this, "heatInterval", it) }
            check("Only while charging", Prefs.heatChargingOnly(this)) { Prefs.set(this, "heatCharging", it) }
            check("Start again after the phone restarts", Prefs.heatOnBoot(this)) { Prefs.set(this, "heatBoot", it) }
            col.addView(RadioGroup(this).apply {
                orientation = RadioGroup.VERTICAL
                val pol = radio("Heat map shows police and mobile cameras")
                val all = radio("Heat map shows all alerts")
                addView(pol); addView(all)
                check(if (Prefs.heatKinds(ctx) == "all") all.id else pol.id)
                setOnCheckedChangeListener { _, id -> Prefs.set(ctx, "heatKinds", if (id == all.id) "all" else "police") }
            })
            note("To keep going with the screen off, let both apps ignore battery optimisation. This uses extra battery.")
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) button("Let Zentry run in the background") {
                @SuppressLint("BatteryLife")
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
            if (WzSabre.isInstalled(this) && !pm.isIgnoringBatteryOptimizations(Sabre.PLUGIN_PACKAGE)) button("Let wzsabre run in the background") {
                Toast.makeText(this, "Battery > Unrestricted (or “Don't optimise”)", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${Sabre.PLUGIN_PACKAGE}")))
            }
            button("Export alerts (CSV)") {
                Thread {
                    val text = runCatching { HeatDb.get(this).csv() }.getOrElse { "" }
                    val f = runCatching { java.io.File(getExternalFilesDir(null), "nsw-alerts.csv").apply { writeText(text) } }.getOrNull()
                    handler.post {
                        if (text.length < 400_000) {
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Zentry collected alerts")
                                putExtra(Intent.EXTRA_TEXT, text)
                            }, "Export alerts"))
                        } else {
                            Toast.makeText(this, if (f != null) "Saved ${f.length() / 1024} KB to ${f.absolutePath}" else "Couldn't save the file", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            button("Delete collected alerts") {
                AlertDialog.Builder(this).setTitle("Delete all ${hs?.total ?: 0} collected alerts?")
                    .setPositiveButton("Delete") { _, _ -> HeatDb.get(this).deleteAll(); build() }
                    .setNegativeButton("Cancel", null).show()
            }
        }

        val db = ReportDb.get(this)
        val all = db.all()
        section("reports", "My reports", "${all.size} saved") {
            note("${all.count { it.type == ReportType.POLICE }} police, ${all.count { it.type == ReportType.MOBILE_CAMERA }} mobile cameras, ${all.count { it.type == ReportType.HAZARD }} hazards.")
            check("Warn me near places I've reported before", Prefs.reportAlerts(this)) { Prefs.set(this, "reportAlerts", it) }
            slider("Use reports from the last", listOf(7, 30, 90, 180, 365, 730, 3650), Prefs.reportDays(this), {
                when (it) { 7 -> "week"; 30 -> "month"; 90 -> "3 months"; 180 -> "6 months"; 365 -> "year"; 730 -> "2 years"; else -> "10 years" }
            }) { Prefs.set(this, "reportDays", it) }
            button("Export reports (CSV)") {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Zentry reports")
                    putExtra(Intent.EXTRA_TEXT, db.csv())
                }, "Export reports"))
            }
            button("Delete all reports") {
                AlertDialog.Builder(this).setTitle("Delete all ${all.size} reports?")
                    .setPositiveButton("Delete") { _, _ -> db.deleteAll(); build() }
                    .setNegativeButton("Cancel", null).show()
            }
        }

        val crashes = Logs.crashCount()
        section("app", "App", "Version ${installedAppVersion()} · ${if (crashes == 0) "no crashes" else "$crashes crash report${if (crashes == 1) "" else "s"}"}") {
            button("Check for update…") { AppUpdate.check(this) }
            button(if (Prefs.updateToken(this).isBlank()) "Set GitHub token (private repo only)…" else "Change GitHub token…") { AppUpdate.askToken(this) { build() } }
            button("View or share logs") { startActivity(Intent(this, LogsActivity::class.java)) }
            note("Map and road data © OpenStreetMap contributors (ODbL), map tiles by OpenFreeMap, region downloads from Geofabrik and BBBike, region borders from Natural Earth. " +
                "Camera data: “World cameras by @schuster”, via WzSabre. Live alerts: Waze, through wzsabre. Zoe's voice: the Piper project's “Alba” model (University of Edinburgh, CC BY 4.0), run with sherpa-onnx. " +
                (if (Maps.inNsw(this)) "NSW speed limits and school zones: Transport for NSW (CC BY 4.0). " else "") +
                "Zentry is free software under the GNU GPL v3: github.com/${AppUpdate.RELEASES_REPO}")
            note("Alerts are a guide only. Obey the posted limits and road rules, and never use your phone by hand while driving.")
        }
        col.addView(TextView(this).apply { setTextColor(Color.TRANSPARENT); height = dpi(30f) })
    }

    private fun installedAppVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""

    /** A small heading inside a section */
    private fun label(t: String) = col.addView(TextView(this).apply { text = t; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Zen.text); setPadding(0, dpi(12f), 0, dpi(2f)) })

    private var phoneTts: android.speech.tts.TextToSpeech? = null

    /** Says a sample direction in the chosen voice */
    private fun previewVoice() {
        val text = "In 400 metres, turn right onto Pacific Highway"
        fun phone() = runOnUiThread {
            val t = phoneTts
            if (t != null) t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "preview")
            else phoneTts = android.speech.tts.TextToSpeech(this) { st -> if (st == android.speech.tts.TextToSpeech.SUCCESS) phoneTts?.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "preview") }
        }
        if (Prefs.voiceName(this) == "alba") {
            if (!Alba.ready) android.widget.Toast.makeText(this, "Loading Zoe…", android.widget.Toast.LENGTH_SHORT).show()
            Alba.preview(this, text) {
                runOnUiThread { android.widget.Toast.makeText(this, "Zoe isn't available on this phone; using its own voice", android.widget.Toast.LENGTH_LONG).show() }
                phone()
            }
        } else phone()
    }

    override fun onDestroy() { phoneTts?.shutdown(); phoneTts = null; super.onDestroy() }
}
