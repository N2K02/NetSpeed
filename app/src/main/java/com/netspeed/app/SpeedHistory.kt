package com.netspeed.app

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The last readings for the graph on Home; fixed size, no allocation while the app is closed. */
internal class SpeedHistory(private val size: Int = 60) {
    private val down = DoubleArray(size)
    private val up = DoubleArray(size)
    private var next = 0
    private var count = 0

    @Synchronized
    fun add(downBps: Double, upBps: Double) {
        down[next] = downBps
        up[next] = upBps
        next = (next + 1) % size
        if (count < size) count++
    }

    /** Oldest first. Reference accessor for parity tests. */
    @Synchronized
    fun snapshot(): List<SpeedMeter.Reading> = List(count) { i ->
        val at = Math.floorMod(next - count + i, size)
        SpeedMeter.Reading(down[at], up[at])
    }

    /** Only the visible graph requests this batch. No per-reading objects,
     * repeated peak scans or background native work. */
    @Synchronized
    fun graphSnapshot(allowNative: Boolean = true): GraphSnapshot {
        if (allowNative && NativeMeter.AVAILABLE && size in 1..512) {
            val r = try { NativeMeter.graphNative(down,up,next,count) }
                catch (_: LinkageError) { null } catch (_: SecurityException) { null }
            if (r != null && r.size == 1+2*count && r[0].isFinite() && r[0] >= 0.0 &&
                (1 until r.size).all { r[it].isFinite() && r[it] in 0.0..1.0 })
                return GraphSnapshot(r,true)
        }
        // Keep the previous numerical semantics for devices without native
        // support; the visible snapshot stays compact even in fallback.
        return graphSnapshotKotlin()
    }

    private fun graphSnapshotKotlin(): GraphSnapshot {
        val values=DoubleArray(1+2*count)
        var peak=if (count==0) 0.0 else Double.NEGATIVE_INFINITY
        for(i in 0 until count) {
            val at=Math.floorMod(next-count+i,size)
            peak=maxOf(peak,down[at],up[at])
        }
        values[0]=peak
        val scale=maxOf(peak,100_000.0)
        for(i in 0 until count) {
            val at=Math.floorMod(next-count+i,size)
            values[1+2*i]=(down[at]/scale).coerceIn(0.0,1.0)
            values[2+2*i]=(up[at]/scale).coerceIn(0.0,1.0)
        }
        return GraphSnapshot(values,false)
    }
}

/** Immutable graph render data: one contiguous numeric snapshot, not Reading wrappers. */
internal class GraphSnapshot(private val values: DoubleArray, val usedRust: Boolean) {
    val size: Int get()=(values.size-1)/2
    val peak: Double get()=values[0]
    fun normalized(index:Int, upload:Boolean): Float =
        values[1+2*index+if(upload)1 else 0].toFloat()

    // Compose should not redraw when a steady ring yields the same graph.
    override fun equals(other: Any?): Boolean = other is GraphSnapshot &&
        usedRust == other.usedRust && values.contentEquals(other.values)
    override fun hashCode(): Int = 31 * values.contentHashCode() + usedRust.hashCode()
    companion object {
        val EMPTY=GraphSnapshot(doubleArrayOf(0.0),false)
    }
}

internal object DataText {
    /** "850 MB", "3.2 GB". */
    fun bytes(value: Long): String = when {
        value < 1_000_000L -> "${(value.coerceAtLeast(0L) / 1_000.0).roundToLong()} KB"
        value < 1_000_000_000L -> "${(value / 1_000_000.0).roundToLong()} MB"
        else -> "${(value / 100_000_000.0).roundToInt() / 10.0} GB"
    }

    const val UNAVAILABLE = "Unavailable"

    /** A dash until the first reading, then the total, or a plain word when Android can't tell. */
    fun total(read: Boolean, value: Long?): String = when {
        !read -> "–"
        value == null -> UNAVAILABLE
        else -> bytes(value)
    }

    /** "45 min", "3 h 5 min". */
    fun duration(ms: Long): String {
        val minutes = (ms / 60_000L).coerceAtLeast(0L)
        val hours = minutes / 60
        return when {
            hours == 0L -> "$minutes min"
            minutes % 60 == 0L -> "$hours h"
            else -> "$hours h ${minutes % 60} min"
        }
    }
}
