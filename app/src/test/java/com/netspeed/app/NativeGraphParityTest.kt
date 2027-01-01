package com.netspeed.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.random.Random

class NativeGraphParityTest {
    private fun requireNative() {
        if(System.getProperty("netspeed.requireNative")=="true") assertTrue(NativeMeter.AVAILABLE)
        else assumeTrue(NativeMeter.AVAILABLE)
    }
    @Test fun visibleSnapshotMatchesLegacyRingPeakAndScaleAtEveryWrap() {
        requireNative()
        val rng=Random(981)
        for(capacity in listOf(1,3,60,512)) {
            val h=SpeedHistory(capacity)
            assertEquals(0,h.graphSnapshot().size)
            repeat(capacity*3) { i->
                h.add(if(i%7==0)0.0 else rng.nextDouble(0.0,1_000_000_000.0),rng.nextDouble(0.0,10_000.0))
                val old=h.snapshot()
                val a=h.graphSnapshot(false)
                val b=h.graphSnapshot(true)
                assertTrue(b.usedRust)
                assertEquals(old.size,b.size)
                val peak=old.maxOf{maxOf(it.downBps,it.upBps)}
                assertEquals(peak,a.peak,0.0);assertEquals(peak,b.peak,0.0)
                for(j in old.indices) {
                    val scale=maxOf(peak,100_000.0)
                    assertEquals((old[j].downBps/scale).toFloat().coerceIn(0f,1f),b.normalized(j,false),0f)
                    assertEquals((old[j].upBps/scale).toFloat().coerceIn(0f,1f),b.normalized(j,true),0f)
                    assertEquals(a.normalized(j,false),b.normalized(j,false),0f)
                    assertEquals(a.normalized(j,true),b.normalized(j,true),0f)
                }
            }
        }
    }
    @Test fun fallbackWorksWithoutNativeAndNoReadingObjects() {
        val h=SpeedHistory(3)
        h.add(1000.0,500.0)
        h.add(200000.0,400000.0)
        val graph=h.graphSnapshot(false)
        assertFalse(graph.usedRust)
        assertEquals(2,graph.size)
        assertEquals(400000.0,graph.peak,0.0)
        assertEquals(0.0025f,graph.normalized(0,false),0f)
        assertEquals(1.0f,graph.normalized(1,true),0f)
        assertEquals(graph,h.graphSnapshot(false))
        assertEquals(graph.hashCode(),h.graphSnapshot(false).hashCode())
        if(!NativeMeter.AVAILABLE) {
            val automatic=h.graphSnapshot()
            assertFalse(automatic.usedRust)
            assertEquals(graph.peak,automatic.peak,0.0)
        }
    }
    @Test fun rejectsMalformedRingAndKeepsOversizeFallback() {
        requireNative()
        assertNull(NativeMeter.graphNative(doubleArrayOf(1.0),doubleArrayOf(1.0),1,1))
        assertNull(NativeMeter.graphNative(doubleArrayOf(Double.NaN),doubleArrayOf(1.0),0,1))
        assertNull(NativeMeter.graphNative(DoubleArray(513),DoubleArray(513),0,1))
        val h=SpeedHistory(513)
        h.add(1000.0,500.0)
        assertFalse(h.graphSnapshot().usedRust)
        assertEquals(0.01f,h.graphSnapshot().normalized(0,false),0f)
    }
    @Test fun benchmarkVisibleGraphAgainstLegacySnapshotAndPeakScan() {
        requireNative()
        val h=SpeedHistory()
        repeat(60){h.add((it*10000).toDouble(),(it*5000).toDouble())}
        fun run(native:Boolean):Pair<Long,Double>{
            var check=0.0
            val start=System.nanoTime()
            repeat(10_000){
                if(native){
                    val graph=h.graphSnapshot();check+=graph.peak+graph.normalized(0,false)
                }else{
                    val list=h.snapshot();val scale=list.maxOf{maxOf(it.downBps,it.upBps)}
                    check+=scale+(list.first().downBps/maxOf(scale,100000.0)).toFloat()
                }
            }
            return (System.nanoTime()-start)/10_000 to check
        }
        run(false);run(true)
        val k=run(false);val r=run(true)
        assertEquals(k.second,r.second,0.0)
        println("GRAPH_HOST_BENCH legacy ns/call=${k.first}, Rust JNI ns/call=${r.first}; includes visible snapshot, no physical claim")
    }
}
