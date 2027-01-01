package com.netspeed.app

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MeterUpdateAdmissionTest {
    @Test fun enabledOverlayPendingServiceAndUsageAllBlockUntilActualTeardown() = runBlocking {
        var enabled = true
        var attached = false
        val gate = MeterUpdateAdmission({ enabled }, { attached })
        assertNull(gate.tryAcquireInstallLease())
        val first = requireNotNull(gate.beginStart())
        val second = requireNotNull(gate.beginStart())
        val service = requireNotNull(gate.begin("foreground-service"))
        gate.finishStart(first)
        assertTrue(gate.writeEnabled(false) { enabled = false })
        assertNull(gate.tryAcquireInstallLease())
        gate.finishStart(second)
        attached = true
        assertNull(gate.tryAcquireInstallLease())
        attached = false
        assertNull(gate.tryAcquireInstallLease()) // actual service still owns ticket
        val uid = requireNotNull(gate.begin("uid-reading"))
        service.close()
        assertNull(gate.tryAcquireInstallLease())
        uid.close()
        assertTrue(gate.isIdleForAutomaticUpdate())
        val lease = requireNotNull(gate.tryAcquireInstallLease())
        assertFalse(gate.writeEnabled(true) { enabled = true })
        assertFalse(enabled)
        assertNull(gate.beginStart())
        assertNull(gate.begin("foreground"))
        assertNull(gate.begin("usage-summary"))
        assertTrue(lease.isStillIdle())
        lease.close()
        assertFalse(lease.isStillIdle())
        assertTrue(gate.writeEnabled(true) { enabled = true })
        assertNotNull(gate.beginStart())
    }

    @Test fun unknownPendingOrStateNeverBecomesIdleWithoutAcknowledgement() = runBlocking {
        var enabled = true
        val gate = MeterUpdateAdmission({ enabled }, { false })
        val pending = requireNotNull(gate.beginStart())
        assertTrue(gate.writeEnabled(false) { enabled = false })
        gate.finishStart(pending + 1)
        assertFalse(gate.isIdleForAutomaticUpdate())
        gate.stoppedRequests()
        assertTrue(gate.isIdleForAutomaticUpdate())
        val unknown = MeterUpdateAdmission({ error("unknown") }, { false })
        assertFalse(unknown.isIdleForAutomaticUpdate())
        assertNull(unknown.beginStart())
        assertNull(unknown.tryAcquireInstallLease())
    }

    @Test fun concurrentEnableAndInstallHaveExactlyOneWinner() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(100) {
                var enabled = false
                val gate = MeterUpdateAdmission({ enabled }, { false })
                val start = CountDownLatch(1)
                val enable = pool.submit<Boolean> { start.await(); gate.writeEnabled(true) { enabled = true } }
                val lease = pool.submit<AutoCloseable?> { start.await(); runBlocking { gate.tryAcquireInstallLease() } }
                start.countDown()
                val a = enable.get(); val b = lease.get()
                assertTrue(a xor (b != null))
                b?.close()
            }
        } finally { pool.shutdownNow() }
    }

    private fun source(name: String) = listOf(File("app/src/main/java/com/netspeed/app/$name"),
        File("src/main/java/com/netspeed/app/$name")).first { it.isFile }.readText()

    @Test fun productionGateAtActualEnableServiceAndUidBoundaries() {
        assertTrue(source("Prefs.kt").contains("MeterUpdateAdmission.shared.writeEnabled"))
        val service=source("SpeedService.kt")
        assertTrue(service.contains("MeterUpdateAdmission.shared.beginStart()"))
        assertTrue(service.contains("MeterUpdateAdmission.shared.begin(\"foreground-service\")"))
        val destroy=service.substringAfter("override fun onDestroy")
        assertTrue(destroy.indexOf("SpeedOverlay.stop()") < destroy.indexOf("serviceTicket?.close()"))
        assertTrue(service.contains("MeterUpdateAdmission.shared.finishStart"))
        assertTrue(source("MainActivity.kt").contains("MeterUpdateAdmission.shared.begin(\"uid-reading\")"))
        assertTrue(source("MainActivity.kt").contains("MeterUpdateAdmission.shared.begin(\"usage-summary\")"))
        assertTrue(source("LiveUpdater.kt").contains("configureAutoInstall(MeterUpdateAdmission.shared)"))
        assertTrue(source("NetSpeedApplication.kt").contains("MeterUpdateAdmission.init(this)"))
    }
}
