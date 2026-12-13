package com.roadalert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Alba: a British English neural voice */
object Alba {
    private const val DIR = "voice/alba"
    private const val DATA_VERSION = 2

    @Volatile private var tts: OfflineTts? = null
    @Volatile var failed = false
        private set
    val ready get() = tts != null
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "alba").apply { priority = Thread.MAX_PRIORITY } }
    private val turn = AtomicInteger()
    private var track: AudioTrack? = null

    /** Loads the voice in the background (a second or two) */
    fun warmUp(ctx: Context) {
        if (tts != null || failed) return
        val app = ctx.applicationContext
        worker.execute { load(app) }
    }

    private fun load(c: Context) {
        if (tts != null || failed) return
        try {
            val t0 = System.currentTimeMillis()
            val data = espeakData(c)
            val cfg = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = "$DIR/en_GB-alba-medium.onnx", tokens = "$DIR/tokens.txt", dataDir = data.absolutePath,
                        noiseScale = 0.5f, noiseScaleW = 0.333f, lengthScale = 1.0f,
                    ),
                    numThreads = 2, debug = false, provider = "cpu",
                ),
                maxNumSentences = 1,
            )
            tts = OfflineTts(c.assets, cfg)
            Logs.i("Voice", "Zoe ready in ${System.currentTimeMillis() - t0} ms")
        } catch (t: Throwable) {
            failed = true
            Logs.w("Voice", "Zoe couldn't load; using the phone's voice", t)
        }
    }

    /** The pronunciation data must be real files: copied out of the app once */
    private fun espeakData(c: Context): File {
        val root = File(c.filesDir, "voice/alba")
        val out = File(root, "espeak-ng-data")
        val mark = File(root, "version")
        if (mark.exists() && mark.readText().trim() == DATA_VERSION.toString()) return out
        out.deleteRecursively()
        val list = c.assets.open("$DIR/files.txt").bufferedReader().readLines().filter { it.isNotBlank() }
        for (f in list) {
            val dest = File(root, f)
            dest.parentFile?.mkdirs()
            c.assets.open("$DIR/$f").use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
        }
        mark.writeText(DATA_VERSION.toString())
        return out
    }

    /** For Settings: loads the voice if need be, then says [text] */
    fun preview(ctx: Context, text: String, fallback: () -> Unit) {
        val app = ctx.applicationContext
        worker.execute { load(app); if (tts != null) speak(app, text) else fallback() }
    }

    /** Speaks [text], stopping anything already being said */
    fun speak(ctx: Context, text: String, focus: () -> Unit = {}, done: () -> Unit = {}): Boolean {
        if (tts == null) { warmUp(ctx); return false }
        val me = turn.incrementAndGet()
        worker.execute {
            val t = tts ?: return@execute
            if (turn.get() != me) return@execute
            val sink = Sink(me, focus)
            sink.gain = Prefs.albaVolume(ctx) / 50f
            try {
                val rate = t.sampleRate()
                sink.rate = rate
                t.generateWithCallback(text, 0, 1.0f, sink)
                if (sink.started && turn.get() == me) {
                    val tr = track
                    if (tr != null) {
                        val frames = tr.playbackHeadPosition
                        val written = written
                        val until = System.currentTimeMillis() + ((written - frames).coerceAtLeast(0) * 1000L) / rate + 150
                        while (turn.get() == me && System.currentTimeMillis() < until) Thread.sleep(40)
                    }
                }
            } catch (e: Throwable) {
                Logs.w("Voice", "Zoe couldn't speak", e)
            } finally {
                stopTrack()
                done()
            }
        }
        return true
    }

    /** Cuts off whatever she is saying now (the voice was switched off) */
    fun stop() { turn.incrementAndGet() }

    private var written = 0

    /** Takes the voice's sound as it's made and plays it */
    private class Sink(val me: Int, val focus: () -> Unit) : (FloatArray) -> Int {
        @Volatile var started = false
        var rate = 22050
        var gain = 1f

        override fun invoke(samples: FloatArray): Int {
            if (turn.get() != me) return 0
            if (!started) { started = true; focus(); open(rate) }
            val tr = track ?: return 0
            if (gain != 1f) for (k in samples.indices) samples[k] = boost(samples[k], gain)
            var i = 0
            while (i < samples.size) {
                if (turn.get() != me) return 0
                val n = minOf(SLICE, samples.size - i)
                val w = tr.write(samples, i, n, AudioTrack.WRITE_BLOCKING)
                if (w <= 0) return 0
                written += w; i += w
            }
            return 1
        }
    }

    private fun open(rate: Int) {
        stopTrack()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        track = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, rate * 4 / 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
            .also { it.play() }
        written = 0
    }

    private const val SLICE = 1024

    /** Only ever called on the voice's own thread ([worker]) */
    private fun stopTrack() {
        track?.let { runCatching { it.pause(); it.flush(); it.stop() }; runCatching { it.release() } }
        track = null
    }
}

/** [x] made [gain] times louder */
fun boost(x: Float, gain: Float): Float {
    val y = x * gain
    val a = kotlin.math.abs(y)
    if (a <= KNEE) return y
    val soft = KNEE + (1f - KNEE) * kotlin.math.tanh((a - KNEE) / (1f - KNEE))
    return if (y < 0) -soft else soft
}

private const val KNEE = 0.8f
