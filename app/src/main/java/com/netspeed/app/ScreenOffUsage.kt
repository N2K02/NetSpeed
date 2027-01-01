package com.netspeed.app

import kotlin.math.ln
import kotlin.math.sqrt

/** One stretch with the screen off. */
internal data class ScreenOffPeriod(val durationMs: Long, val bytes: Long, val unusual: Boolean)

/**
 * Learns on the phone how much data normally flows while the screen is off, and points out a
 * stretch that is far above it. Such traffic comes from apps in the background and drains the
 * battery. The model is three numbers: how many stretches it has seen, and the usual level and
 * spread of the hourly rate on a logarithmic scale, with recent stretches counting more.
 */
internal data class ScreenOffModel(val count: Int = 0, val mean: Double = 0.0, val variance: Double = 0.0) {

    internal data class Observation(val updated: ScreenOffModel, val unusual: Boolean, val usedRust: Boolean)

    /** One native transition for the completed stretch; compare before learning. */
    fun observe(durationMs: Long, bytes: Long, allowNative: Boolean = true): Observation {
        if (allowNative && NativeMeter.AVAILABLE && counts(durationMs,bytes)) {
            val r = try { NativeMeter.observeNative(count,mean,variance,durationMs,bytes) }
                catch (_: LinkageError) { null } catch (_: SecurityException) { null }
            if (r != null && r.size == 4 && r[0].isFinite() && r[0] == r[0].toInt().toDouble() &&
                r[0].toInt() in 1..1000 && r[1].isFinite() && r[2].isFinite() && r[2] >= 0 &&
                (r[3] == 0.0 || r[3] == 1.0))
                return Observation(ScreenOffModel(r[0].toInt(),r[1],r[2]),r[3] == 1.0,true)
        }
        return Observation(learnKotlin(durationMs,bytes), unusualKotlin(durationMs,bytes),false)
    }

    fun isUnusual(durationMs: Long, bytes: Long): Boolean = observe(durationMs,bytes).unusual
    fun learn(durationMs: Long, bytes: Long): ScreenOffModel = observe(durationMs,bytes).updated

    private fun unusualKotlin(durationMs: Long, bytes: Long): Boolean {
        if (count < MIN_STRETCHES || bytes < MIN_BYTES || !counts(durationMs, bytes)) return false
        return level(durationMs, bytes) > mean + 2.5 * maxOf(sqrt(variance), MIN_SPREAD)
    }

    private fun learnKotlin(durationMs: Long, bytes: Long): ScreenOffModel {
        if (!counts(durationMs, bytes)) return this
        val value = level(durationMs, bytes)
        if (count == 0) return ScreenOffModel(1, value, 0.0)
        // Average over all stretches at first, then lean on the recent ones.
        val weight = maxOf(1.0 / (count + 1), MIN_WEIGHT)
        val difference = value - mean
        return ScreenOffModel(
            count = (count + 1).coerceAtMost(1_000),
            mean = mean + weight * difference,
            variance = (1 - weight) * (variance + weight * difference * difference),
        )
    }

    companion object {
        const val MIN_DURATION_MS = 10 * 60_000L
        const val MIN_BYTES = 20_000_000L
        const val MIN_STRETCHES = 8
        private const val MIN_WEIGHT = 0.08
        private const val MIN_SPREAD = 0.6

        /** Short pauses, and counters that restarted with the phone, say nothing. */
        fun counts(durationMs: Long, bytes: Long) = durationMs >= MIN_DURATION_MS && bytes >= 0L

        private fun level(durationMs: Long, bytes: Long): Double =
            ln(1.0 + bytes / 1_000.0 / (durationMs / 3_600_000.0))

        fun restored(count: Int, mean: Float, variance: Float): ScreenOffModel =
            if (count <= 0 || !mean.isFinite() || !variance.isFinite() || variance < 0f) ScreenOffModel()
            else ScreenOffModel(count, mean.toDouble(), variance.toDouble())
    }
}

/** Whole screen-off accounting session, with Android reading counters only on
 * the existing two screen events. No background poll or native timer. */
internal class ScreenOffSession(private val allowNative:Boolean=true) {
    private var before:SpeedMeter.Counter?=null
    private var start=0L
    val pending:Boolean get()=before!=null
    fun reset(){before=null;start=0L}
    fun begin(now:Long,counter:SpeedMeter.Counter?){start=now;before=counter}
    fun finish(now:Long,counter:SpeedMeter.Counter?):ScreenOffPeriod?{
        val old=before?:return null
        val from=start
        reset()
        if(counter==null||from<0||now<from)return null
        val duration=now-from
        val used = if(allowNative&&NativeMeter.AVAILABLE) {
            try { NativeMeter.counterIntervalNative(old.bytes,counter.bytes,from,now,old.vpn,counter.vpn) }
            catch (_:LinkageError){null} catch (_:SecurityException){null}
        }else null
        val value=used?:if(old.bytes<0||counter.bytes<old.bytes||counter.vpn!=old.vpn)null
            else counter.usedSince(old)
        if(value==null||!ScreenOffModel.counts(duration,value))return null
        return ScreenOffPeriod(duration,value,false)
    }
}

/** One checked cumulative counter sum used by passive and usage-stat paths. */
internal object CounterAccounting {
    fun total(rx:Long,tx:Long,allowNative:Boolean=true):Long?{
        if(allowNative&&NativeMeter.AVAILABLE) {
            val value=try {NativeMeter.counterTotalNative(rx,tx)}
                catch (_:LinkageError){null} catch (_:SecurityException){null}
            if(value!=null)return value.takeIf{it>=0}
        }
        return if(rx<0||tx<0||rx>Long.MAX_VALUE-tx)null else rx+tx
    }
}
