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
    @Test fun screenOffAccountingRejectsInvalidIntervalsAndOverflowWithoutNative() {
        val session=ScreenOffSession()
        fun period(before:Long,after:Long,from:Long,to:Long,bv:Boolean=false,av:Boolean=false):ScreenOffPeriod? {
            session.begin(from,SpeedMeter.Counter(before,bv))
            val result=session.finish(to,SpeedMeter.Counter(after,av))
            assertFalse(session.pending)
            assertNull(session.finish(to,SpeedMeter.Counter(after,av)))
            return result
        }
        assertEquals(ScreenOffPeriod(600000,401,false),period(100,501,0,600000))
        assertEquals(ScreenOffPeriod(600000,200,false),period(100,501,0,600000,true,true))
        assertNull(period(100,501,0,599999))
        assertNull(period(501,100,0,600000))
        assertNull(period(100,501,0,600000,false,true))
        assertNull(period(-1,501,0,600000))
        assertNull(period(0,1,-1,600000))
        assertNull(period(0,1,600000,0))
        assertEquals(0L,CounterAccounting.total(0,0))
        assertEquals(30L,CounterAccounting.total(10,20))
        assertEquals(Long.MAX_VALUE,CounterAccounting.total(Long.MAX_VALUE-2,2))
        assertNull(CounterAccounting.total(-1,1))
        assertNull(CounterAccounting.total(1,-1))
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
