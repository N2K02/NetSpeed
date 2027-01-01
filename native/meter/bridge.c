#include <stdlib.h>
#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>

extern int64_t netspeed_pacing(int64_t*,size_t,int64_t,double,bool,int64_t);
extern bool netspeed_observe(int32_t,double,double,int64_t,int64_t,double*,size_t);
JNIEXPORT jlong JNICALL Java_com_netspeed_app_NativeMeter_pacingNative(JNIEnv *env,jclass cls,jlongArray state,jlong chosen,jdouble bps,jboolean saver,jlong now) {
    (void)cls;
    if (!state || (*env)->GetArrayLength(env,state)!=3) return -1;
    jlong in[3]; int64_t s[3];
    (*env)->GetLongArrayRegion(env,state,0,3,in);
    if ((*env)->ExceptionCheck(env)) return -1;
    for (size_t i=0;i<3;i++) s[i]=in[i];
    int64_t delay=netspeed_pacing(s,3,chosen,bps,saver==JNI_TRUE,now);
    if (delay<0) return -1;
    for (size_t i=0;i<3;i++) in[i]=s[i];
    (*env)->SetLongArrayRegion(env,state,0,3,in);
    return delay;
}
JNIEXPORT jdoubleArray JNICALL Java_com_netspeed_app_NativeMeter_observeNative(JNIEnv *env,jclass cls,jint n,jdouble mean,jdouble variance,jlong duration,jlong bytes) {
    (void)cls;
    double result[4];
    if(!netspeed_observe(n,mean,variance,duration,bytes,result,4)) return NULL;
    jdoubleArray out=(*env)->NewDoubleArray(env,4);
    if(out) (*env)->SetDoubleArrayRegion(env,out,0,4,result);
    return out;
}

extern bool netspeed_graph(const double*,const double*,size_t,size_t,size_t,double*,size_t);
JNIEXPORT jdoubleArray JNICALL Java_com_netspeed_app_NativeMeter_graphNative(JNIEnv* env,jclass cls,jdoubleArray down,jdoubleArray up,jint next,jint count){
    (void)cls;
    if(!down||!up)return NULL;
    jsize size=(*env)->GetArrayLength(env,down);
    if(size<=0||size>512||(*env)->GetArrayLength(env,up)!=size||next<0||next>=size||count<0||count>size)return NULL;
    jdouble d[512],u[512],result[1025];
    (*env)->GetDoubleArrayRegion(env,down,0,size,d);
    if((*env)->ExceptionCheck(env))return NULL;
    (*env)->GetDoubleArrayRegion(env,up,0,size,u);
    if((*env)->ExceptionCheck(env))return NULL;
    size_t len=1+(size_t)count*2;
    if(!netspeed_graph(d,u,(size_t)size,(size_t)next,(size_t)count,result,len))return NULL;
    jdoubleArray out=(*env)->NewDoubleArray(env,(jsize)len);
    if(out)(*env)->SetDoubleArrayRegion(env,out,0,(jsize)len,result);
    return out;
}

extern int64_t netspeed_display(double,double,bool);
JNIEXPORT jlong JNICALL Java_com_netspeed_app_NativeMeter_displayNative(JNIEnv *env,jclass cls,jdouble down,jdouble up,jboolean bytes){
    (void)env;(void)cls;return netspeed_display(down,up,bytes==JNI_TRUE);
}

extern bool netspeed_tick(int64_t*,size_t,int64_t,double,double,bool,bool,bool,int64_t);
JNIEXPORT jboolean JNICALL Java_com_netspeed_app_NativeMeter_tickNative(JNIEnv *env,jclass cls,jlongArray state,jlong chosen,jdouble down,jdouble up,jboolean bytes,jboolean saver,jboolean automatic,jlong now){
    (void)cls;if(!state||(*env)->GetArrayLength(env,state)!=5)return JNI_FALSE;
    jlong copy[5];int64_t input[5];
    (*env)->GetLongArrayRegion(env,state,0,5,copy);
    if((*env)->ExceptionCheck(env))return JNI_FALSE;
    for(size_t i=0;i<5;i++)input[i]=copy[i];
    if(!netspeed_tick(input,5,chosen,down,up,bytes==JNI_TRUE,saver==JNI_TRUE,automatic==JNI_TRUE,now))return JNI_FALSE;
    for(size_t i=0;i<5;i++)copy[i]=input[i];
    (*env)->SetLongArrayRegion(env,state,0,5,copy);
    return (*env)->ExceptionCheck(env)?JNI_FALSE:JNI_TRUE;
}
extern int64_t netspeed_counter_total(int64_t,int64_t);
JNIEXPORT jlong JNICALL Java_com_netspeed_app_NativeMeter_counterTotalNative(JNIEnv *env,jclass cls,jlong rx,jlong tx){
    (void)env;(void)cls;return netspeed_counter_total(rx,tx);
}
extern int64_t netspeed_counter_interval(int64_t,int64_t,int64_t,int64_t,bool,bool);
JNIEXPORT jlong JNICALL Java_com_netspeed_app_NativeMeter_counterIntervalNative(JNIEnv *env,jclass cls,jlong before,jlong after,jlong start,jlong end,jboolean bv,jboolean av){
    (void)env;(void)cls;return netspeed_counter_interval(before,after,start,end,bv==JNI_TRUE,av==JNI_TRUE);
}

extern int32_t netspeed_top_usage(int64_t *, size_t);
JNIEXPORT jlongArray JNICALL Java_com_netspeed_app_NativeMeter_topUsageNative(
    JNIEnv *env, jclass cls, jlongArray rows) {
    (void)cls;
    if (!rows) return NULL;
    jsize len = (*env)->GetArrayLength(env, rows);
    if (len < 0 || len > 8192 * 3 || len % 3) return NULL;
    if (!len) return (*env)->NewLongArray(env, 0);
    jlong *copy = malloc((size_t)len * sizeof(jlong));
    if (!copy) return NULL;
    (*env)->GetLongArrayRegion(env, rows, 0, len, copy);
    if ((*env)->ExceptionCheck(env)) { free(copy); return NULL; }
    int32_t n = netspeed_top_usage((int64_t *)copy, (size_t)len);
    jlongArray out = NULL;
    if (n >= 0 && n <= 15 && n <= len) {
        out = (*env)->NewLongArray(env, n);
        if (out && n) (*env)->SetLongArrayRegion(env, out, 0, n, copy);
    }
    free(copy);
    return out;
}


extern int32_t netspeed_top_raw_usage(int64_t *, size_t);
JNIEXPORT jlongArray JNICALL Java_com_netspeed_app_NativeMeter_topRawUsageNative(
    JNIEnv *env, jclass cls, jlongArray rows, jint len) {
    (void)cls;
    if (!rows || len < 0 || len > 8192 * 4 || len % 4 ||
        len > (*env)->GetArrayLength(env, rows)) return NULL;
    if (!len) return (*env)->NewLongArray(env, 0);
    jlong *copy = malloc((size_t)len * sizeof(jlong));
    if (!copy) return NULL;
    (*env)->GetLongArrayRegion(env, rows, 0, len, copy);
    if ((*env)->ExceptionCheck(env)) { free(copy); return NULL; }
    int32_t n = netspeed_top_raw_usage((int64_t *)copy, (size_t)len);
    jlongArray out = NULL;
    if (n >= 0 && n <= 15 && n % 3 == 0 && n <= len) {
        out = (*env)->NewLongArray(env, n);
        if (out && n) (*env)->SetLongArrayRegion(env, out, 0, n, copy);
    }
    free(copy);
    return out;
}


extern int64_t netspeed_placement(int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t);
JNIEXPORT jlong JNICALL Java_com_netspeed_app_NativeMeter_placementNative(
    JNIEnv*env,jclass cls,jint width,jint height,jint text,jint row,jint position,jint vertical,
    jint left,jint right,jint cutout_left,jint cutout_right,jint cutout_bottom){
    (void)env;(void)cls;
    return netspeed_placement(width,height,text,row,position,vertical,left,right,cutout_left,cutout_right,cutout_bottom);
}
