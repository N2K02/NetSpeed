package com.netspeed.app

import android.content.Context
import dev.n2k02.updater.UpdateAutoInstallGuard
import dev.n2k02.updater.UpdateAutoInstallLease

/**
 * Automatic replacement is safe only after the owner stopped the meter, its
 * foreground service actually tore down, and no start or visible/usage work is
 * pending. The same lock admits enabling, FGS requests and final install.
 * Unknown pending starts deliberately fail closed, never time out to idle.
 */
internal class MeterUpdateAdmission(
    private val enabled: () -> Boolean,
    private val overlayAttached: () -> Boolean,
    private val diagnostic: (String) -> Unit = {},
) : UpdateAutoInstallGuard {
    private val lock = Any()
    private var next = 0L
    private var reserved: Long? = null
    private val active = mutableMapOf<Long, String>()
    private val pendingStarts = mutableSetOf<Long>()

    internal fun writeEnabled(wanted: Boolean, write: () -> Unit): Boolean = synchronized(lock) {
        if (wanted && reserved != null) return@synchronized false
        write()
        true
    }

    internal fun begin(label: String): AutoCloseable? = synchronized(lock) {
        if (reserved != null) return@synchronized null
        val id = ++next
        active[id] = label
        diagnostic("BEGIN $label active=${active.size}")
        AutoCloseable { synchronized(lock) {
            if (active.remove(id) != null) diagnostic("END $label active=${active.size} idle=${idleLocked()}")
        } }
    }

    internal fun beginStart(): Long? = synchronized(lock) {
        if (reserved != null || !runCatching { enabled() }.getOrDefault(false)) return@synchronized null
        val id = ++next
        pendingStarts.add(id)
        diagnostic("BEGIN service-start pending=${pendingStarts.size}")
        id
    }

    /** Only the rejected caller or actual accepted service callback consumes
     * its own request. A different request must remain protected. */
    internal fun finishStart(id: Long) = synchronized(lock) {
        if (pendingStarts.remove(id)) diagnostic("END service-start pending=${pendingStarts.size}")
    }

    /** Android has accepted stopService; active service ticket still holds until onDestroy. */
    internal fun stoppedRequests() = synchronized(lock) { pendingStarts.clear() }

    private fun idleLocked(): Boolean =
        active.isEmpty() && pendingStarts.isEmpty() && runCatching { !enabled() && !overlayAttached() }.getOrDefault(false)

    override suspend fun isIdleForAutomaticUpdate(): Boolean = synchronized(lock) {
        reserved == null && idleLocked()
    }

    override suspend fun tryAcquireInstallLease(): UpdateAutoInstallLease? = synchronized(lock) {
        if (reserved != null || !idleLocked()) return@synchronized null
        val id = ++next
        reserved = id
        object : UpdateAutoInstallLease {
            override suspend fun isStillIdle(): Boolean = synchronized(lock) { reserved == id && idleLocked() }
            override fun close() { synchronized(lock) { if (reserved == id) reserved = null } }
        }
    }

    companion object {
        private lateinit var processGate: MeterUpdateAdmission
        val shared: MeterUpdateAdmission get() = processGate
        @Synchronized fun init(context: Context) {
            if (::processGate.isInitialized) return
            val app = context.applicationContext
            processGate = MeterUpdateAdmission({ Prefs.enabled(app) }, { SpeedOverlay.isRunning }) {
                AppLog.add("UPDATE-GUARD", it)
            }
        }
        const val WAIT_MESSAGE = "Installing an app update. Retry after installation finishes."
    }
}
