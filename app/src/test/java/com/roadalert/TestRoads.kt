package com.roadalert

import java.io.File
import java.util.zip.GZIPInputStream

/** The NSW road map for tests (the one older versions shipped), kept gzipped */
object TestRoads {
    val file: File by lazy {
        val gz = File("src/test/data/nsw.pack")
        val out = File("build/test-roads/nsw.bin")
        if (!out.exists() || out.lastModified() < gz.lastModified()) {
            out.parentFile.mkdirs()
            GZIPInputStream(gz.inputStream()).use { i -> out.outputStream().use { i.copyTo(it) } }
        }
        out
    }
}
