package com.roadalert

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread

@SuppressLint("SetTextI18n")
class LogsActivity : Activity() {
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        PressFx.onTouch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    private lateinit var col: LinearLayout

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
        Logs.markSeen(this)
        build()
    }

    private fun pill(text: String, colors: IntArray, onClick: () -> Unit) = label(text, 15f, Zen.onAccent, bold = true).apply {
        gravity = Gravity.CENTER
        background = gradient(colors, 22f)
        setPadding(dpi(16f), dpi(12f), dpi(16f), dpi(12f))
        setOnClickListener { onClick() }
    }

    private fun build() {
        col.removeAllViews()
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(R.drawable.ic_back) { finish() })
            addView(label("Crash & error logs", 22f, Zen.text, bold = true).apply { typeface = CONDENSED; setPadding(dpi(8f), 0, 0, 0) })
        })
        val files = Logs.files()
        val crashes = files.count { it.name.startsWith("crash-") }
        col.addView(label(
            (if (crashes == 0) "No crashes recorded." else "$crashes crash report${if (crashes == 1) "" else "s"} saved.") +
                "\nCopies are kept in ${Logs.whereText()}, so you can find them in the Files app or over USB." +
                "\n\nShare logs sends them as text to any app you pick; Copy all puts them on the clipboard.",
            14f, Zen.sub).apply { setPadding(0, dpi(12f), 0, dpi(14f)) })

        col.addView(pill("Share logs", Zen.hot) { shareText() }, LinearLayout.LayoutParams(-1, -2))
        col.addView(LinearLayout(this).apply {
            addView(pill("Copy all", Zen.cool) { copy() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Share files", Zen.dusk) { shareFiles() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dpi(10f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(10f) })

        col.addView(label("FILES", 12f, Zen.cyan, bold = true).apply { setPadding(0, dpi(24f), 0, dpi(6f)) })
        if (files.isEmpty()) col.addView(label("Nothing logged yet.", 14f, Zen.sub))
        for (f in files) col.addView(fileRow(f))

        col.addView(label("TOOLS", 12f, Zen.cyan, bold = true).apply { setPadding(0, dpi(24f), 0, dpi(6f)) })
        col.addView(LinearLayout(this).apply {
            addView(pill("Clear logs", intArrayOf(Zen.sheet2, Zen.sheet2)) {
                AlertDialog.Builder(this@LogsActivity).setTitle("Delete all logs?")
                    .setPositiveButton("Delete") { _, _ -> Logs.clear(this@LogsActivity); build() }
                    .setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Test a crash", intArrayOf(Zen.sheet2, Zen.sheet2)) {
                AlertDialog.Builder(this@LogsActivity).setTitle("Crash Zentry on purpose?")
                    .setMessage("Checks that crash reports are saved. Zentry closes; open it again and you'll be offered the report.")
                    .setPositiveButton("Crash it") { _, _ -> throw RuntimeException("Test crash from Crash & error logs") }
                    .setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dpi(10f) })
        })
    }

    private fun icon(res: Int, onClick: () -> Unit) = android.widget.ImageView(this).apply {
        setImageResource(res); setColorFilter(Zen.text)
        val p = dpi(10f); setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(dpi(44f), dpi(44f))
        setOnClickListener { onClick() }
    }

    private fun fileRow(f: File): View {
        val crash = f.name.startsWith("crash-")
        val body = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(Zen.text); setTextIsSelectable(true)
            setPadding(dpi(10f), dpi(8f), dpi(10f), dpi(8f))
        }
        val box = HorizontalScrollView(this).apply { addView(body); visibility = View.GONE; background = glass(12f, Color.rgb(14, 9, 32)) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = neonPanel(14f, if (crash) Zen.hot else intArrayOf(Zen.sheet2, Zen.sheet2), 1.2f)
                setPadding(dpi(14f), dpi(12f), dpi(14f), dpi(12f))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(f.name, 15f, Zen.text, bold = true))
                    addView(label("${(f.length() / 1024.0).let { if (it < 1) "<1" else "%.0f".format(it) }} KB · " +
                        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(f.lastModified()), 12f, Zen.sub))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("View", 14f, Zen.cyan, bold = true))
                setOnClickListener {
                    if (box.visibility == View.VISIBLE) box.visibility = View.GONE
                    else { body.text = f.readText().takeLast(60_000); box.visibility = View.VISIBLE }
                }
            })
            addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(4f) })
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpi(8f) }
        }
    }

    private fun shareText() {
        thread {
            val text = Logs.report()
            runOnUiThread {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Zentry logs")
                    putExtra(Intent.EXTRA_TEXT, text)
                }, "Share Zentry logs"))
            }
        }
    }

    private fun copy() {
        thread {
            val text = Logs.report()
            runOnUiThread {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Zentry logs", text))
                Toast.makeText(this, "Copied ${text.length / 1000} KB of logs", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun shareFiles() {
        thread {
            runCatching { Logs.mirror() }
            val uris = ArrayList(Logs.shared().values.filter { it.scheme == "content" })
            runOnUiThread {
                if (uris.isEmpty()) { shareText(); return@runOnUiThread }
                val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "text/plain"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
                    clipData = ClipData.newRawUri("Zentry logs", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { startActivity(Intent.createChooser(i, "Share log files")) }.onFailure { shareText() }
            }
        }
    }
}
