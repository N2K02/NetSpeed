package dev.n2k02.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.util.Log;

/** Separate test-only APK. No product dependencies or privileged simulated data. */
public final class NativeProbe extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    private static void check(boolean ok,String reason) { if(!ok)throw new AssertionError(reason); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            android.content.Context target=getTargetContext();
            check("com.netspeed.app".equals(target.getPackageName()),"target package");
            check((target.getApplicationInfo().flags&ApplicationInfo.FLAG_DEBUGGABLE)==0,"minified target");
            check(!target.getApplicationInfo().sourceDir.equals(getContext().getApplicationInfo().sourceDir),"separate APKs");
            ClassLoader loader=target.getClassLoader();
            Class<?> bridge=Class.forName("com.netspeed.app.NativeMeter",true,loader);
            check(bridge.getClassLoader()==loader&&bridge.getField("AVAILABLE").getBoolean(null),"loaded target JNI");
            java.lang.reflect.Method pacing=bridge.getMethod("pacingNative",long[].class,long.class,double.class,boolean.class,long.class);
            long[] state={-1,-1,-1};
            long now=0;
            for(long expected:new long[]{2000,2000,2000,3000,4000,6000}){
                long next=(Long)pacing.invoke(null,state,2000L,0.0,false,now);
                check(next==expected,"quiet ramp");now+=next;
            }
            check((Long)pacing.invoke(null,state,2000L,Double.NaN,false,now)==2000L,"unknown resets quiet");
            check((Long)pacing.invoke(null,new long[2],2000L,0.0,false,0L)==-1,"bounded array");
            java.lang.reflect.Method observe=bridge.getMethod("observeNative",int.class,double.class,double.class,long.class,long.class);
            double[] m={0,0,0,0};
            for(int i=0;i<12;i++)m=(double[])observe.invoke(null,(int)m[0],m[1],m[2],3600000L,3000000L);
            double[] next=(double[])observe.invoke(null,(int)m[0],m[1],m[2],3600000L,400000000L);
            check(next[0]==13.0&&next[3]==1.0,"unusual detected before learning");
            check(observe.invoke(null,1,1.0,-1.0,3600000L,0L)==null,"damaged model rejected");
            java.lang.reflect.Method graph=bridge.getMethod("graphNative",double[].class,double[].class,int.class,int.class);
            double[] snap=(double[])graph.invoke(null,new double[]{100000,200000,300000},new double[]{0,400000,500000},1,3);
            check(java.util.Arrays.equals(snap,new double[]{500000,0.4,0.8,0.6,1.0,0.2,0.0}),"wrapped native graph");
            check(graph.invoke(null,new double[]{1},new double[]{1},1,1)==null,"bad ring index");
            java.lang.reflect.Method display=bridge.getMethod("displayNative",double.class,double.class,boolean.class);
            check((Long)display.invoke(null,1000.0,999500.0,false)==((9L<<31)|10),"batched display rounding");
            check((Long)display.invoke(null,Double.NaN,0.0,true)==3L,"unknown remains distinct from zero");
            check((Long)display.invoke(null,-1.0,0.0,true)==-1L,"invalid display rejected");

            java.lang.reflect.Method tick=bridge.getMethod("tickNative",long[].class,long.class,double.class,double.class,boolean.class,boolean.class,boolean.class,long.class);
            long[] combined={-1,-1,-1,-1,-1};
            check((Boolean)tick.invoke(null,combined,2000L,1000.0,0.0,false,false,true,0L),"fused tick");
            check(combined[3]==(9L<<31|1L)&&combined[4]==2000L,"fused rate and delay");
            check((Boolean)tick.invoke(null,combined,1000L,0.0,0.0,false,true,false,1000L)&&combined[0]==-1L&&combined[4]==1000L,"manual reset");
            long[] saved=combined.clone();
            check(!(Boolean)tick.invoke(null,combined,0L,0.0,0.0,false,false,true,1000L)&&java.util.Arrays.equals(saved,combined),"invalid tick transactional");
            java.lang.reflect.Method total=bridge.getMethod("counterTotalNative",long.class,long.class);
            check((Long)total.invoke(null,Long.MAX_VALUE,1L)==-1L,"counter total overflow");
            java.lang.reflect.Method interval=bridge.getMethod("counterIntervalNative",long.class,long.class,long.class,long.class,boolean.class,boolean.class);
            check((Long)interval.invoke(null,100L,501L,0L,600000L,true,true)==200L,"completed VPN window");
            check((Long)interval.invoke(null,100L,501L,0L,600000L,true,false)==-1L,"incomparable VPN window");
            // Existing shared consumer rules preserve the actual private JNI entry. This
            // separate signed probe exercises it without adding a test hook to production.
            Class<?> scanner=Class.forName("dev.n2k02.updater.NativeMetadataScanner",true,loader);
            check(scanner.getClassLoader()==loader,"packaged updater scanner");
            java.lang.reflect.Method scan=scanner.getDeclaredMethod("nativeScan",String.class,int.class,java.nio.ByteBuffer.class);
            scan.setAccessible(true);
            java.nio.ByteBuffer offsets=java.nio.ByteBuffer.allocateDirect(800).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            String feed="[{}, {\"prerelease\":true}]";
            check((Integer)scan.invoke(null,feed,1,offsets)==2,"updater native array");
            check(offsets.getInt(0)==1&&offsets.getInt(4)==3&&offsets.getInt(8)==5&&offsets.getInt(12)==feed.length()-1,"updater array offsets");
            check((Integer)scan.invoke(null,"{\"stable\":true}",0,offsets)==0,"updater native object");
            check((Integer)scan.invoke(null,"[{},]",1,offsets)<0,"updater malformed array rejected");
            result.putString("stream","\nNATIVE_METER_ASSERTIONS_PASSED\nNATIVE_UPDATER_ASSERTIONS_PASSED\n");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable failure) {
            result.putString("stream",Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
