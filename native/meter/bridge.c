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
