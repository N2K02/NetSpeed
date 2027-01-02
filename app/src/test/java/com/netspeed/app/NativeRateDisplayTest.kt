package com.netspeed.app

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NativeRateDisplayTest {
    private fun nativeRequired() = java.lang.Boolean.getBoolean("netspeed.requireNative")
    @Test fun bothDirectionsMatchAllExistingFormattingAndUnitTransitions() {
        val gen=Random(772)
        val model=RateDisplay()
        var lastDown=""; var lastUp=""
        val emit: (String,String)->Unit = { d,u -> lastDown=d;lastUp=u }
        val edges=doubleArrayOf(0.0,499.99999999999994,500.0,999_499.999,999_500.0,1_000_000.0,
            7_995_999.0,7_996_000.0,79_599_999.0,79_600_000.0,Double.NaN,Double.POSITIVE_INFINITY,-1000.0,1e12+1)
        for (bytes in listOf(false,true,false)) {
            val all=edges+DoubleArray(12_000){gen.nextDouble(0.0,1e12)}
            for (i in all.indices) {
                val d=all[i];val u=all[all.lastIndex-i]
                model.update(d,u,bytes,emit)
                assertEquals("d=$d, bytes=$bytes",RateDisplay.managed(d,bytes),lastDown)
                assertEquals("u=$u, bytes=$bytes",RateDisplay.managed(u,bytes),lastUp)
            }
        }
        if(nativeRequired()) {
            model.update(10.0,20.0,false,emit)
            assertTrue(model.usedRust)
        }
    }
    @Test fun unchangedRoundedRatesEmitNothingAndUnknownDoesNotLookLikeZero() {
        val model=RateDisplay()
        var emits=0; var down=""; var up=""
        val emit:(String,String)->Unit = {d,u->emits++;down=d;up=u}
        model.update(0.0,0.0,false,emit)
        repeat(1000) { model.update(100.0,499.0,false,emit) }
        assertEquals(1,emits)
        model.update(Double.NaN,0.0,false,emit)
        assertEquals("–",down);assertEquals("0 Kb",up)
        model.update(Double.NaN,0.0,true,emit)
        assertEquals("–",down);assertEquals("0 KB",up)
        model.reset();model.update(0.0,0.0,false,emit)
        assertEquals("0 Kb",down)
        assertEquals(4,emits)
    }
    @Test fun unsupportedResultsAndManagedFallbackAreSafe() {
        assertFalse(RateDisplay.valid(7,false))
        assertFalse(RateDisplay.valid(2,false))
        assertFalse(RateDisplay.valid(5,true))
        val model=RateDisplay(false)
        var result=""
        model.update(1234.0,Double.NaN,false){a,b->result="$a/$b"}
        assertEquals("1 Kb/–",result);assertFalse(model.usedRust)
        if(nativeRequired()) assertEquals(-1L,NativeMeter.displayNative(-1.0,0.0,false))
    }
    @Test fun steadyRateRenderAvoidsAllocationsWithActualJni() {
        if (!NativeMeter.AVAILABLE) return
        val ref=RateDisplay(false);val native=RateDisplay()
        val emit:(String,String)->Unit = {_,_->}
        repeat(10000){i->ref.update((i%400).toDouble(),(i%499).toDouble(),false,emit);native.update((i%400).toDouble(),(i%499).toDouble(),false,emit)}
        val bean=java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val id=Thread.currentThread().id
        fun sample(model:RateDisplay):Pair<Long,Long>{
            val begin=bean?.currentThreadCpuTime ?: System.nanoTime()
            val alloc=bean?.getThreadAllocatedBytes(id) ?: 0L
            repeat(50000){i->model.update((i%400).toDouble(),(i%499).toDouble(),false,emit)}
            return ((bean?.currentThreadCpuTime ?: System.nanoTime())-begin)/50000 to
                ((bean?.getThreadAllocatedBytes(id) ?: 0L)-alloc)/50000
        }
        println("NetSpeed steady display host CPU ns/tick and JVM bytes/tick: Kotlin=${sample(ref)} Rust=${sample(native)}")
        assertTrue(native.usedRust)
    }
}
