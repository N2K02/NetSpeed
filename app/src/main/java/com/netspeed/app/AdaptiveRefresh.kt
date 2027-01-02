package com.netspeed.app

/** Scheduling policy for the existing passive meter. Quiet time, not a count of
 * samples, controls backoff. Unsupported counters use a separate retry streak:
 * they are not evidence of inactivity and cannot promote a later quiet sample. */
internal class AdaptiveRefresh(private val allowNative: Boolean = true) {
    private var lastMs: Long? = null
    private var quietSince: Long? = null
    private var unknownSince: Long? = null
    private val nativeState = LongArray(3)
    private val tickState = LongArray(5)
    var plannedDelay = 0L
        private set
    var plannedDisplay = -1L
        private set

    /** The same borrowed state owns cadence across independent/fused calls.
     * A rejected batch leaves state untouched; managed callers can retry with
     * the original two operations. No work is initiated by native code. */
    fun planTick(chosenMs:Long, down:Double, up:Double, bytes:Boolean,
                 saver:Boolean, automatic:Boolean, now:Long):Boolean {
        if (!allowNative || !NativeMeter.AVAILABLE || chosenMs !in 1..60_000 || now < 0) return false
        tickState[0]=lastMs?:-1
        tickState[1]=quietSince?:-1
        tickState[2]=unknownSince?:-1
        val ok=try { NativeMeter.tickNative(tickState,chosenMs,down,up,bytes,saver,automatic,now) }
            catch (_:LinkageError){false} catch (_:SecurityException){false}
        val display=tickState[3]
        val base=if (saver && automatic) maxOf(chosenMs,SAVER_MS) else chosenMs
        if (!ok || display<0 || display ushr 62 != 0L ||
            !RateDisplay.valid((display ushr 31).toInt(),bytes) ||
            !RateDisplay.valid((display and 0x7fff_ffffL).toInt(),bytes) ||
            tickState[4] !in base..maxOf(base,SLOWEST_MS) ||
            if (automatic) (tickState[0]!=now || tickState[1] !in -1L..now || tickState[2] !in -1L..now ||
                (tickState[1]!=-1L && tickState[2]!=-1L))
            else (tickState[0]!=-1L || tickState[1]!=-1L || tickState[2]!=-1L || tickState[4]!=chosenMs)) return false
        lastMs=tickState[0].takeIf{it>=0}
        quietSince=tickState[1].takeIf{it>=0}
        unknownSince=tickState[2].takeIf{it>=0}
        plannedDelay=tickState[4]
        plannedDisplay=display
        usedRust=automatic
        return true
    }

    var usedRust = false
        private set

    fun reset() {
        usedRust = false
        lastMs = null
        quietSince = null
        unknownSince = null
    }

    fun nextDelayMs(chosenMs: Long, bitsPerSecond: Double, batterySaver: Boolean,
                    automatic: Boolean, nowMs: Long): Long {
        if (!automatic) { reset(); return chosenMs }
        if (allowNative && NativeMeter.AVAILABLE && chosenMs in 1..60_000 && nowMs >= 0 &&
            (lastMs ?: 0L) >= 0 && (quietSince ?: 0L) >= 0 && (unknownSince ?: 0L) >= 0) {
            nativeState[0] = lastMs ?: -1
            nativeState[1] = quietSince ?: -1
            nativeState[2] = unknownSince ?: -1
            val delay = try { NativeMeter.pacingNative(nativeState, chosenMs, bitsPerSecond, batterySaver, nowMs) }
                catch (_: LinkageError) { -1L } catch (_: SecurityException) { -1L }
            val base = if (batterySaver) maxOf(chosenMs,SAVER_MS) else chosenMs
            if (delay >= base && delay <= maxOf(base,SLOWEST_MS) && nativeState[0] == nowMs &&
                nativeState[1] in -1..nowMs && nativeState[2] in -1..nowMs &&
                (nativeState[1] == -1L || nativeState[2] == -1L)) {
                lastMs = nativeState[0]
                quietSince = nativeState[1].takeIf { it >= 0 }
                unknownSince = nativeState[2].takeIf { it >= 0 }
                usedRust = true
                return delay
            }
        }
        usedRust = false
        val previous = lastMs
        if (nowMs < 0 || previous != null && (nowMs < previous || nowMs - previous > MAX_GAP_MS)) reset()
        lastMs = nowMs
        val base = if (batterySaver) maxOf(chosenMs, SAVER_MS) else chosenMs
        val duration = when {
            !bitsPerSecond.isFinite() || bitsPerSecond < 0 -> {
                quietSince = null
                val start = unknownSince ?: nowMs.also { unknownSince = it }
                (nowMs - start).coerceAtLeast(0)
            }
            bitsPerSecond < QUIET_BPS -> {
                unknownSince = null
                val start = quietSince ?: nowMs.also { quietSince = it }
                (nowMs - start).coerceAtLeast(0)
            }
            else -> { quietSince = null; unknownSince = null; 0 }
        }
        val steps = ((duration - QUIET_BEFORE_SLOWING_MS).coerceAtLeast(0) / 2_000L).coerceAtMost(6)
        return maxOf(base, minOf(base + steps * STEP_MS, SLOWEST_MS))
    }

    companion object {
        const val QUIET_BPS = 16_000.0
        const val SLOWEST_MS = 6_000L
        const val SAVER_MS = 4_000L
        private const val STEP_MS = 1_000L
        private const val QUIET_BEFORE_SLOWING_MS = 4_000L
        private const val MAX_GAP_MS = 30_000L
    }
}
