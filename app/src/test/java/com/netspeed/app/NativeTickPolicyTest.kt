package com.netspeed.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.random.Random
import java.lang.management.ManagementFactory

class NativeTickPolicyTest {
    private fun requireNative() {
        if(System.getProperty("netspeed.requireNative")=="true") assertTrue(NativeMeter.AVAILABLE)
        else assumeTrue(NativeMeter.AVAILABLE)
    }
    @Test fun fusedTickMatchesSeparateRenderingAndCadence() {
        requireNative()
        val rng=Random(117)
        val a=AdaptiveRefresh(false)
        val b=AdaptiveRefresh()
        val ad=RateDisplay(false)
        val bd=RateDisplay()
        var now=0L
        var expected="" to ""
        var actual="" to ""
        repeat(15000){ i ->
            val chosen=(rng.nextInt(10)+1)*1000L
            val down=when(i%12){0->Double.NaN;1->0.0;else->rng.nextDouble(1e10)}
            val up=if(i%23==0)Double.NaN else rng.nextDouble(50000.0)
            val saver=i%13==0
            val auto=i%5!=0
            val bytes=i%3==0
            if(i%29==0){a.reset();b.reset()}
            if(i%41==0)now=0
            val delay=a.nextDelayMs(chosen,if(down.isFinite()&&up.isFinite())down+up else Double.NaN,saver,auto,now)
            ad.update(down,up,bytes){d,u->expected=d to u}
            assertTrue(b.planTick(chosen,down,up,bytes,saver,auto,now))
            bd.updatePlanned(down,up,bytes,b.plannedDisplay){d,u->actual=d to u}
            assertEquals(delay,b.plannedDelay);assertEquals(expected,actual)
            now+=chosen
        }
        val invalid=LongArray(5){-1}
        assertFalse(NativeMeter.tickNative(invalid,1000,-1.0,0.0,false,false,true,0))
        assertArrayEquals(LongArray(5){-1},invalid)
        assertFalse(NativeMeter.tickNative(LongArray(4),1000,0.0,0.0,false,false,true,0))
    }
    @Test fun completedScreenOffAccountingMatchesFallbackIncludingOverflowAndReset(){
        requireNative()
        val a=ScreenOffSession(false);val b=ScreenOffSession()
        val rng=Random(43)
        repeat(1000){ i->
            val v=i%2==0
            val before=SpeedMeter.Counter(rng.nextLong(10000),v)
            val after=SpeedMeter.Counter(rng.nextLong(100000),if(i%7==0)!v else v)
            a.begin(100,before);b.begin(100,before)
            val end=if(i%3==0)900 else 900000
            assertEquals(a.finish(end.toLong(),after),b.finish(end.toLong(),after))
            assertFalse(b.pending);assertNull(b.finish(end.toLong(),after))
        }
        for ((rx,tx) in listOf(0L to 0L,1L to 2L,-1L to 2L,Long.MAX_VALUE to 1L,Long.MAX_VALUE-2 to 2L)) {
            assertEquals(CounterAccounting.total(rx,tx,false),CounterAccounting.total(rx,tx,true))
        }
        assertNull(CounterAccounting.total(Long.MAX_VALUE,1))
    }

    @Test fun batchedRawUsageMatchesExistingRanking() {
        requireNative()
        val rng=Random(314)
        repeat(200) { round ->
            val n=if(round==0) 8192 else rng.nextInt(300)
            val raw=LongArray(n*4+4) { -999L }
            val old=LongArray(n*3)
            repeat(n) { i ->
                val uid=rng.nextInt(-3,60).toLong()
                val rx=rng.nextLong(1_000_000)
                val tx=rng.nextLong(1_000_000)
                val mobile=rng.nextBoolean()
                raw[4*i]=uid;raw[4*i+1]=rx;raw[4*i+2]=tx
                raw[4*i+3]=if(mobile)1L else 0L
                old[3*i]=uid;old[3*i+1]=if(mobile)0L else rx+tx
                old[3*i+2]=if(mobile)rx+tx else 0L
            }
            assertArrayEquals(NativeMeter.topUsageNative(old),NativeMeter.topRawUsageNative(raw,n*4))
        }
        assertNull(NativeMeter.topRawUsageNative(longArrayOf(1,-1,0,0),4))
        assertNull(NativeMeter.topRawUsageNative(longArrayOf(-4,Long.MAX_VALUE,1,0),4))
        assertNull(NativeMeter.topRawUsageNative(longArrayOf(1,0,0,2),4))
        assertNull(NativeMeter.topRawUsageNative(LongArray(4),8))
        assertNull(NativeMeter.topRawUsageNative(LongArray(4),3))
        assertArrayEquals(LongArray(0),NativeMeter.topRawUsageNative(LongArray(4),0))
    }

    @Test fun overlayPlacementNativeMatchesManagedAcrossExtremeAndOrdinaryGeometry(){
        requireNative()
        val rng=Random(517)
        repeat(5000){i->
            val args=if(i%3==0)IntArray(11){rng.nextInt()}else intArrayOf(
                rng.nextInt(1,10000),rng.nextInt(1,10000),rng.nextInt(-10,10000),
                rng.nextInt(-10,10000),rng.nextInt(-1000,2000),rng.nextInt(-100,10000),
                rng.nextInt(-10,10000),rng.nextInt(-10,10000),rng.nextInt(-10,10000),
                rng.nextInt(-10,10000),rng.nextInt(-10,10000))
            val (a,b,c,d,e)=args
            val expected=MeterVisibility.placementManaged(a,b,c,d,e,args[5],args[6],args[7],args[8],args[9],args[10])
            val packed=NativeMeter.placementNative(a,b,c,d,e,args[5],args[6],args[7],args[8],args[9],args[10])
            assertEquals(expected,MeterVisibility.Placement((packed ushr 32).toInt(),packed.toInt()))
            assertEquals(expected,MeterVisibility.placement(a,b,c,d,e,args[5],args[6],args[7],args[8],args[9],args[10]))
        }
    }

    @Test fun compareActualJniCallsAndAllocations() {
        requireNative()
        val bean=ManagementFactory.getThreadMXBean()
        val alloc=bean as? com.sun.management.ThreadMXBean
        fun run(fused:Boolean):Triple<Long,Long,Long>{
            val pacing=AdaptiveRefresh();val display=RateDisplay()
            var sum=0L
            val emit:(String,String)->Unit={d,u->sum+=d.length+u.length}
            val t=bean.currentThreadCpuTime;val m=alloc?.currentThreadAllocatedBytes?:-1
            repeat(30000){i->
                val down=(i%17)*1000.0;val up=0.0
                if(fused){
                    check(pacing.planTick(2000,down,up,false,false,true,i*2000L))
                    display.updatePlanned(down,up,false,pacing.plannedDisplay,emit);sum+=pacing.plannedDelay
                }else{
                    display.update(down,up,false,emit);sum+=pacing.nextDelayMs(2000,down,false,true,i*2000L)
                }
            }
            return Triple((bean.currentThreadCpuTime-t)/30000,((alloc?.currentThreadAllocatedBytes?:-1)-m)/30000,sum)
        }
        run(false);run(true)
        val a=run(false);val b=run(true)
        assertEquals(a.third,b.third)
        println("METER_FUSED_HOST_BENCH two JNI CPU ns/op=${a.first} JVM B/op=${a.second}; fused JNI CPU ns/op=${b.first} JVM B/op=${b.second}; not physical power")
    }
}
