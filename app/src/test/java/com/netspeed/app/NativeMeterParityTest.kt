package com.netspeed.app

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeMeterParityTest {

    @Test fun usageBridgeGroupsAndBoundsRowsWithoutEditingInput() {
        nativeRequired()
        val rows = longArrayOf(12, 10, 0, 11, 1, 0, 12, 0, 12)
        val saved = rows.copyOf()
        assertArrayEquals(longArrayOf(12, 10, 12, 11, 1, 0), NativeMeter.topUsageNative(rows))
        assertArrayEquals(saved, rows)
        assertNull(NativeMeter.topUsageNative(longArrayOf(1)))
        assertNull(NativeMeter.topUsageNative(LongArray(8193 * 3)))
        assertArrayEquals(longArrayOf(), NativeMeter.topUsageNative(longArrayOf()))
    }

    private fun nativeRequired() {
        if(System.getProperty("netspeed.requireNative")=="true") assertTrue(NativeMeter.AVAILABLE)
        else assumeTrue(NativeMeter.AVAILABLE)
    }

    @Test fun pacingMatchesReferenceAcrossLongQuietUnknownBusyRollbackAndManual() {
        nativeRequired()
        val rng=Random(119)
        val native=AdaptiveRefresh()
        val reference=AdaptiveRefresh(false)
        var time=0L
        repeat(20_000) { i ->
            val rate=when((i / 23)%4) {0->0.0;1->Double.NaN;2->15_999.9;else->65_000.0}
            val chosen=(1+rng.nextInt(10))*1000L
            val saver=rng.nextBoolean()
            val automatic=i%31!=0
            if(i%47==0)time=0
            if(i%61==0)time+=60_000
            if(i%71==0){native.reset();reference.reset()}
            assertEquals(reference.nextDelayMs(chosen,rate,saver,automatic,time),
                native.nextDelayMs(chosen,rate,saver,automatic,time))
            assertEquals(automatic,native.usedRust)
            time+=chosen
        }
        val invalid=longArrayOf(0,0,0)
        assertEquals(-1L,NativeMeter.pacingNative(invalid,1000,0.0,false,1000))
        assertArrayEquals(longArrayOf(0,0,0),invalid)
        assertEquals(-1L,NativeMeter.pacingNative(LongArray(2),1000,0.0,false,1000))
    }

    @Test fun learnerMatchesOriginalAndComparesBeforeLearning() {
        nativeRequired()
        val rng=Random(312)
        var reference=ScreenOffModel()
        var native=ScreenOffModel()
        repeat(4000) { i ->
            val bytes=if(i%39==0)-1L else rng.nextLong(0,500_000_000)
            val duration=if(i%17==0)1000L else rng.nextLong(600_000,86_400_000)
            val a=reference.observe(duration,bytes,false)
            val b=native.observe(duration,bytes,true)
            assertEquals(a.unusual,b.unusual)
            assertEquals(a.updated.count,b.updated.count)
            assertEquals(a.updated.mean,b.updated.mean,1e-10)
            assertEquals(a.updated.variance,b.updated.variance,1e-10)
            assertEquals(ScreenOffModel.counts(duration,bytes),b.usedRust)
            reference=a.updated
            native=b.updated
        }
        assertNull(NativeMeter.observeNative(1,Double.NaN,0.0,600000,0))
        assertNull(NativeMeter.observeNative(1,1.0,-1.0,600000,0))
        assertNull(NativeMeter.observeNative(1,1.0,0.0,600000,-1))
    }

    @Test fun benchmarkIncludesJniBoundaryAndStateUpdates() {
        nativeRequired()
        fun run(allow:Boolean):Pair<Long,Long>{
            val p=AdaptiveRefresh(allow)
            var checksum=0L
            val start=System.nanoTime()
            repeat(40_000) { i->checksum+=p.nextDelayMs(2000,if(i/25%2==0)0.0 else 20000.0,false,true,i*2000L)}
            return (System.nanoTime()-start)/40_000 to checksum
        }
        run(false);run(true)
        val k=run(false);val r=run(true)
        assertEquals(k.second,r.second)
        println("PACING_HOST_BENCH Kotlin ns/call=${k.first}, RustJNI ns/call=${r.first}; no physical gain claim")
    }
}
