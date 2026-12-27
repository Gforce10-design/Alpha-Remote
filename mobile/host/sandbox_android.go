//go:build android && integration && alphatest

package main

/*
#include <jni.h>

static const char *testDir(JNIEnv *env, jstring path) {
    return (*env)->GetStringUTFChars(env, path, NULL);
}

static void releaseDir(JNIEnv *env, jstring path, const char *p) {
    (*env)->ReleaseStringUTFChars(env, path, p);
}
*/
import "C"

import (
	"io"
	"log"
	"os"
	"runtime"
)

var runAndroidTest func() int

// JNI entry point in the separate Android test library only. The production
// host, its state directory and Android screen permissions are not needed.
//
//export Java_kr_local_alpharemote_MobileTest_testTransport
func Java_kr_local_alpharemote_MobileTest_testTransport(env *C.JNIEnv, clazz C.jclass, path C.jstring) C.jint {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	p := C.testDir(env, path)
	if p == nil {
		return -2
	}
	dir := C.GoString(p)
	C.releaseDir(env, path, p)
	if runAndroidTest == nil || dir == "" || os.Setenv("TMPDIR", dir) != nil {
		return -3
	}
	log.SetOutput(io.Discard)
	return C.jint(runAndroidTest())
}
