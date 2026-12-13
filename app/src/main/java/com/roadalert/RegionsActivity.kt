package com.roadalert

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.telephony.TelephonyManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

@SuppressLint("SetTextI18n")
class RegionsActivity : Activity() {
    companion object {
        private const val SETUP = "setup"
        fun open(c: Context, setup: Boolean) = c.startActivity(Intent(c, RegionsActivity::class.java).putExtra(SETUP, setup))
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        PressFx.onTouch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    private lateinit var col: LinearLayout
    private val setup get() = intent.getBooleanExtra(SETUP, false)
    private var country: Country? = null
    private val picked = LinkedHashSet<String>()
    private var filter = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Zen.night
        window.navigationBarColor = Zen.night
        themeBars()
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(18f), dpi(18f), dpi(18f), dpi(30f)) }
        setContentView(ScrollView(this).apply {
            background = gradient(intArrayOf(Zen.sheetTop, Zen.night), 0f, android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM)
            addView(col)
        })
        val cat = Maps.catalog(this)
        if (setup && Maps.existingInstall(this)) { country = cat.country("AU"); picked += Maps.NSW; picked += Maps.ACT }
        else country = cat.country(guessCountry())
        build()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (setup && Maps.needsSetup(this)) finishAffinity() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** The phone's network or SIM country, else its language setting's */
    private fun guessCountry(): String {
        val tm = getSystemService(TelephonyManager::class.java)
        return listOf(tm?.networkCountryIso, tm?.simCountryIso, Locale.getDefault().country)
            .firstOrNull { !it.isNullOrBlank() }?.uppercase(Locale.US) ?: "AU"
    }

    private fun pill(text: String, colors: IntArray, onClick: () -> Unit) = label(text, 15f, Zen.onAccent, bold = true).apply {
        gravity = Gravity.CENTER
        background = gradient(colors, 22f)
        setPadding(dpi(16f), dpi(12f), dpi(16f), dpi(12f))
        setOnClickListener { onClick() }
    }

    private fun heading(t: String) = col.addView(label(t, 12f, Zen.cyan, bold = true).apply { setPadding(0, dpi(20f), 0, dpi(6f)) })

    private fun build() {
        col.removeAllViews()
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (!setup) addView(icon(R.drawable.ic_back) { finish() })
            addView(label("Where do you drive?", 22f, Zen.text, bold = true).apply { typeface = CONDENSED; setPadding(if (setup) 0 else dpi(8f), 0, 0, 0) })
        })
        col.addView(label(
            (if (setup) "Zentry plans routes on road maps kept on your phone. " else "") +
                "Pick your country, then each state or province you drive in. Zentry downloads their road maps " +
                "(Wi-Fi is best: tens to hundreds of MB each) and builds them on the phone. The map works while it does; " +
                "routes start once the first one is ready. You can add more any time in Settings > Maps.",
            14f, Zen.sub).apply { setPadding(0, dpi(10f), 0, dpi(6f)) })

        val failed = MapDownloads.failures(this)
        if (failed.isNotEmpty()) {
            val cat = Maps.catalog(this)
            col.addView(label("Last try didn't work: " + failed.entries.joinToString("; ") { "${cat.region(it.key)?.name ?: it.key}: ${it.value}" } +
                ". Pick it again to retry.", 14f, Zen.hot[0]).apply { setPadding(0, dpi(6f), 0, dpi(6f)) })
        }

        val c = country
        if (c == null) countryList() else regionList(c)
    }

    private fun countryList() {
        heading("COUNTRY")
        val search = EditText(this).apply {
            hint = "Search countries"
            setText(filter); setSelection(filter.length)
            textSize = 15f; setSingleLine(); setTextColor(Zen.text); setHintTextColor(Zen.sub); zenInput()
        }
        col.addView(search, LinearLayout.LayoutParams(-1, dpi(48f)))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        fun fill() {
            list.removeAllViews()
            val q = filter.trim().lowercase()
            for (k in Maps.catalog(this).countries.filter { q.isEmpty() || it.name.lowercase().contains(q) }) {
                list.addView(label(k.name, 16f, Zen.text).apply {
                    setPadding(dpi(4f), dpi(11f), dpi(4f), dpi(11f))
                    setOnClickListener { country = k; build() }
                })
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) { filter = s?.toString() ?: ""; fill() }
        })
        fill()
    }

    private fun regionList(c: Country) {
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpi(10f), 0, 0)
            addView(label(c.name, 18f, Zen.text, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("Change", 14f, Zen.cyan, bold = true).apply {
                setPadding(dpi(12f), dpi(8f), dpi(4f), dpi(8f))
                setOnClickListener { country = null; filter = ""; build() }
            })
        })
        val have = Maps.chosen(this)
        heading(if (c.regions.size == 1) "WHOLE COUNTRY" else "STATES AND PROVINCES")
        val boxes = ArrayList<CheckBox>()
        for (r in c.regions) {
            val on = r.id in have
            col.addView(CheckBox(this).apply {
                text = r.name + if (on) "  (on your phone)" else ""
                isChecked = on || r.id in picked
                isEnabled = !on
                textSize = 15f; vice()
                setOnCheckedChangeListener { _, v -> if (v) picked += r.id else picked -= r.id; updateGo() }
                if (!on) boxes += this
            })
        }
        if (boxes.size > 1) col.addView(label("Select all", 14f, Zen.cyan, bold = true).apply {
            setPadding(dpi(4f), dpi(8f), dpi(4f), dpi(4f))
            setOnClickListener { boxes.forEach { it.isChecked = true } }
        })
        go = pill("", Zen.hot) { download() }
        col.addView(go, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(18f) })
        updateGo()
    }

    private var go: TextView? = null

    private fun updateGo() {
        val n = picked.count { it !in Maps.chosen(this) }
        go?.text = when (n) { 0 -> "Pick at least one"; 1 -> "Download 1 map"; else -> "Download $n maps" }
        go?.alpha = if (n == 0) 0.5f else 1f
    }

    private fun download() {
        val ids = picked.filter { it !in Maps.chosen(this) }
        if (ids.isEmpty()) { Toast.makeText(this, "Tick the states or provinces you drive in", Toast.LENGTH_SHORT).show(); return }
        val cat = Maps.catalog(this)
        Units.chooseFor(this, (Maps.chosen(this) + ids).mapNotNull { cat.region(it)?.country }.distinct())
        MapDownloads.add(this, ids)
        Toast.makeText(this, "Downloading: progress is in the notification", Toast.LENGTH_LONG).show()
        if (Maps.NSW in ids && Traffic.shouldOfferKey(this)) offerTrafficKey() else finish()
    }

    /** Once, when NSW is first chosen and no key is saved */
    private fun offerTrafficKey() {
        Traffic.keyOffered(this)
        android.app.AlertDialog.Builder(this)
            .setTitle("Live traffic for NSW")
            .setMessage("Zentry can steer around closures and delays reported by Transport for NSW. " +
                "It needs your own free API key from opendata.transport.nsw.gov.au. You can add it any time in Settings > Maps & traffic.")
            .setPositiveButton("Add my key") { _, _ ->
                startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.SHOW_TRAFFIC_KEY, true))
                finish()
            }
            .setNegativeButton("Not now") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}

/** A tappable icon (back arrow and the like) */
private fun Context.icon(res: Int, onClick: () -> Unit) = android.widget.ImageView(this).apply {
    setImageResource(res); setColorFilter(Zen.text)
    setPadding(dpi(6f), dpi(6f), dpi(6f), dpi(6f))
    setOnClickListener { onClick() }
}.also { it.layoutParams = LinearLayout.LayoutParams(dpi(40f), dpi(40f)) }
