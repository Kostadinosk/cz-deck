package dev.czcompanion.core

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.Inflater

data class ScreenInfo(val width: Int, val height: Int, val bitsPerPixel: Int, val bgr: Boolean)

/** Reads the stream written by assets/screen.py: a text header, then length-prefixed zlib frames. */
class ScreenStream(input: InputStream) {
    private val data = DataInputStream(input.buffered())
    val info: ScreenInfo

    init {
        val line = StringBuilder()
        while (true) {
            val b = data.read()
            if (b < 0) error(line.toString().ifBlank { "The screen helper exited without output" })
            if (b == '\n'.code) break
            line.append(b.toChar())
            check(line.length < 200) { "Unexpected screen helper output" }
        }
        val f = line.split(' ')
        check(f.size == 5 && f[0] == "CZF1") { line.toString() }
        info = ScreenInfo(f[1].toInt(), f[2].toInt(), f[3].toInt(), f[4] == "1")
        check(info.width in 1..1920 && info.height in 1..1200 && info.bitsPerPixel in listOf(16, 32)) { "Unsupported screen format" }
    }

    /** Blocks for the next changed frame and returns ARGB pixels. */
    fun nextFrame(): IntArray {
        val length = data.readInt()
        check(length in 1..10_000_000) { "Corrupt screen frame" }
        val packed = ByteArray(length).also(data::readFully)
        val raw = ByteArray(info.width * info.height * info.bitsPerPixel / 8)
        val inflater = Inflater()
        try {
            inflater.setInput(packed)
            var n = 0
            while (n < raw.size && !inflater.finished()) {
                val got = inflater.inflate(raw, n, raw.size - n)
                check(got > 0) { "Corrupt screen frame" }
                n += got
            }
            check(n == raw.size) { "Short screen frame" }
        } finally {
            inflater.end()
        }
        return decodePixels(raw, info)
    }
}

fun decodePixels(raw: ByteArray, info: ScreenInfo): IntArray = IntArray(info.width * info.height) { i ->
    val r: Int
    val g: Int
    val b: Int
    if (info.bitsPerPixel == 16) {
        val v = (raw[i * 2].toInt() and 0xFF) or ((raw[i * 2 + 1].toInt() and 0xFF) shl 8)
        val hi = v shr 11
        val lo = v and 0x1F
        g = ((v shr 5) and 0x3F).let { (it shl 2) or (it shr 4) }
        r = (if (info.bgr) lo else hi).let { (it shl 3) or (it shr 2) }
        b = (if (info.bgr) hi else lo).let { (it shl 3) or (it shr 2) }
    } else {
        val first = raw[i * 4].toInt() and 0xFF
        g = raw[i * 4 + 1].toInt() and 0xFF
        val third = raw[i * 4 + 2].toInt() and 0xFF
        r = if (info.bgr) first else third
        b = if (info.bgr) third else first
    }
    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
