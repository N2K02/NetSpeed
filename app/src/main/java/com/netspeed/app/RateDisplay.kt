package com.netspeed.app

import kotlin.math.roundToLong

/**
 * Live overlay rendering state: native plans both directions in one primitive;
 * only a changed rounded value creates a string. Existing fallback formatting
 * stays authoritative for unsupported/invalid native rates. Android still owns
 * the displayed TextView, cadence, counters and all preference changes.
 */
internal class RateDisplay(private val allowNative: Boolean = true) {
    private var key = -1L
    private var downText = ""
    private var upText = ""
    var usedRust = false
        private set

    fun reset() { key = -1L; downText = ""; upText = ""; usedRust = false }

    fun update(down: Double, up: Double, bytes: Boolean, emit: (String, String) -> Unit) {
        val next = if (allowNative && NativeMeter.AVAILABLE) try { NativeMeter.displayNative(down, up, bytes) }
            catch (_: LinkageError) { -1L } catch (_: SecurityException) { -1L } else -1L
        updatePlanned(down,up,bytes,next,emit)
    }

    fun updatePlanned(down:Double,up:Double,bytes:Boolean,next:Long,emit:(String,String)->Unit) {
        if (next >= 0 && next ushr 62 == 0L) {
            val d = (next ushr 31).toInt()
            val u = (next and MASK).toInt()
            if (valid(d, bytes) && valid(u, bytes)) {
                usedRust = true
                if (next == key) return
                if (key < 0 || d != (key ushr 31).toInt()) downText = render(d)
                if (key < 0 || u != (key and MASK).toInt()) upText = render(u)
                key = next
                emit(downText, upText)
                return
            }
        }
        key = -1L
        usedRust = false
        val d = managed(down, bytes)
        val u = managed(up, bytes)
        if (d != downText || u != upText) {
            downText = d; upText = u
            emit(d, u)
        }
    }

    companion object {
        private const val MASK = 0x7fff_ffffL
        internal fun valid(key: Int, bytes: Boolean): Boolean {
            if (key == 0) return true
            if (key < 0) return false
            val value = key ushr 3
            return when (key and 7) {
                1 -> !bytes && value < 1000
                2 -> !bytes && value >= 1
                3 -> bytes && value < 1000
                4 -> bytes && value >= 10
                5 -> bytes && value in 10..99
                else -> false
            }
        }
        private fun render(key: Int): String {
            val v = key ushr 3
            return when (key and 7) {
                1 -> "$v Kb"
                2 -> "$v Mb"
                3 -> "$v KB"
                4 -> "$v MB"
                5 -> "${v / 10}.${v % 10} MB"
                else -> "–"
            }
        }

        internal fun managed(bitsPerSec: Double, bytes: Boolean): String {
            if (!bitsPerSec.isFinite()) return "–"
            if (bytes) {
                val kilobytes = (bitsPerSec / 8_000.0).roundToLong()
                if (kilobytes < 1000) return "$kilobytes KB"
                val tenths = (bitsPerSec / 800_000.0).roundToLong()
                return if (tenths < 100) "${tenths / 10}.${tenths % 10} MB" else "${(tenths / 10.0).roundToLong()} MB"
            }
            val kb = (bitsPerSec / 1000.0).roundToLong()
            if (kb < 1000) return "$kb Kb"
            return "${(bitsPerSec / 1_000_000.0).roundToLong()} Mb"
        }
    }
}
