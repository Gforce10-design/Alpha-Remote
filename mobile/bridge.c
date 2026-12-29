#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "libalphahost.h"

#define METHOD(name) Java_kr_local_alpharemote_ShareEngine_##name
JNIEXPORT jbyteArray JNICALL METHOD(directory)(JNIEnv *env,jclass type,jstring folder,jstring localIP,jboolean interactive) {
    const char *path=(*env)->GetStringUTFChars(env,folder,NULL);
    if (!path) return NULL;
    const char *ip=(*env)->GetStringUTFChars(env,localIP,NULL);
    char *raw=ip?AlphaDirectory((char*)path,"android",(char*)ip,interactive?1:0):NULL;
    if (ip) (*env)->ReleaseStringUTFChars(env,localIP,ip);
    (*env)->ReleaseStringUTFChars(env,folder,path);
    if (!raw) return NULL;
    jsize n=(jsize)strlen(raw);
    jbyteArray result=(*env)->NewByteArray(env,n);
    if (result) (*env)->SetByteArrayRegion(env,result,0,n,(jbyte*)raw);
    free(raw);
    return result;
}
JNIEXPORT jstring JNICALL METHOD(directoryLogin)(JNIEnv *env,jclass type) {
    char *value=AlphaDirectoryLogin();
    jstring result=(*env)->NewStringUTF(env,value);
    free(value);
    return result;
}
JNIEXPORT void JNICALL METHOD(prepare)(JNIEnv *env,jclass type,jstring folder) {
    const char *path=(*env)->GetStringUTFChars(env,folder,NULL);
    if (path) {
        AlphaPrepare((char*)path,"android");
        (*env)->ReleaseStringUTFChars(env,folder,path);
    }
}
JNIEXPORT jstring JNICALL METHOD(phase)(JNIEnv *env,jclass type) {
    char *value=AlphaPhase();
    jstring result=(*env)->NewStringUTF(env,value);
    free(value);
    return result;
}
JNIEXPORT jstring JNICALL METHOD(link)(JNIEnv *env,jclass type) {
    char *value=AlphaLink();
    jstring result=(*env)->NewStringUTF(env,value);
    free(value);
    return result;
}
JNIEXPORT void JNICALL METHOD(identity)(JNIEnv *env,jclass type,jbyteArray label,jboolean tablet) {
    jsize size=(*env)->GetArrayLength(env,label);
    if (size<1 || size>384) return;
    jbyte bytes[384];
    (*env)->GetByteArrayRegion(env,label,0,size,bytes);
    if (!(*env)->ExceptionCheck(env)) AlphaIdentity(bytes,size,tablet?1:0);
}
JNIEXPORT jboolean JNICALL METHOD(begin)(JNIEnv *env,jclass type,jbyteArray value,jint width,jint height,jboolean control) {
    jsize length=(*env)->GetArrayLength(env,value);
    jbyte *bytes=(*env)->GetByteArrayElements(env,value,NULL);
    if (!bytes) return JNI_FALSE;
    int ok=AlphaShare(bytes,length,width,height,control);
    memset(bytes,0,(size_t)length);
    (*env)->ReleaseByteArrayElements(env,value,bytes,0);
    return ok?JNI_TRUE:JNI_FALSE;
}
JNIEXPORT void JNICALL METHOD(frame)(JNIEnv *env,jclass type,jbyteArray frame,jint width,jint height,jboolean sync) {
    jsize count=(*env)->GetArrayLength(env,frame);
    jbyte *data=(*env)->GetByteArrayElements(env,frame,NULL);
    if (!data) return;
    AlphaFrame(data,count,width,height,sync);
    (*env)->ReleaseByteArrayElements(env,frame,data,JNI_ABORT);
}
JNIEXPORT jbyteArray JNICALL METHOD(actions)(JNIEnv *env,jclass type) {
    char *raw=AlphaActions();
    jsize count=(jsize)strlen(raw);
    jbyteArray result=count?(*env)->NewByteArray(env,count):NULL;
    if (result) (*env)->SetByteArrayRegion(env,result,0,count,(jbyte*)raw);
    free(raw);
    return result;
}
JNIEXPORT jboolean JNICALL METHOD(needsKeyframe)(JNIEnv *env,jclass type) {return AlphaNeedsKeyframe()!=0;}
JNIEXPORT void JNICALL METHOD(stop)(JNIEnv *env,jclass type) {AlphaStop();}

JNIEXPORT void JNICALL METHOD(pairVPN)(JNIEnv *env,jclass type,jstring localIP) {
    const char *ip=(*env)->GetStringUTFChars(env,localIP,NULL);
    if (!ip) return;
    AlphaPairVPN((char*)ip);
    (*env)->ReleaseStringUTFChars(env,localIP,ip);
}
