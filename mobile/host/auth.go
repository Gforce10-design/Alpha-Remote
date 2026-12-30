package main

/*
#cgo CFLAGS: -DARGON2_NO_THREADS -I../../shared/auth/argon2/include
#include "../../shared/auth/PasswordAuth.h"
#include <stdlib.h>
#include <string.h>
*/
import "C"
import (
	"bytes"
	"net/http"
	"strconv"
	"sync"
	"unsafe"
)

type authentication struct {
	mu sync.RWMutex
	p  *C.tr_auth
}

func passwordRecord(password []byte) []byte {
	if len(password) < 8 || len(password) > 1024 {
		return nil
	}
	var record [C.TR_AUTH_RECORD_CAP]C.char
	defer clear(record[:])
	if !C.tr_password_hash((*C.char)(unsafe.Pointer(&password[0])), C.size_t(len(password)), &record[0]) {
		return nil
	}
	return C.GoBytes(unsafe.Pointer(&record[0]), C.int(C.strlen(&record[0])))
}

// Only a trusted native host setting can enter this path. The HTTP sign-in
// handler always verifies a password, never accepts a persisted record.
func authFromRecord(record []byte) *authentication {
	if len(record) == 0 || len(record) >= C.TR_AUTH_RECORD_CAP || bytes.IndexByte(record, 0) >= 0 {
		return nil
	}
	var c [C.TR_AUTH_RECORD_CAP]C.char
	defer clear(c[:])
	copy(unsafe.Slice((*byte)(unsafe.Pointer(&c[0])), len(c)), record)
	if !C.tr_password_record_valid(&c[0]) {
		return nil
	}
	p := C.tr_auth_create(&c[0])
	if p == nil {
		return nil
	}
	return &authentication{p: p}
}
func newAuth(password []byte) *authentication {
	record := passwordRecord(password)
	defer clear(record)
	return authFromRecord(record)
}

const maxRecordSize = int(C.TR_AUTH_RECORD_CAP)

func (a *authentication) finish() { a.mu.Lock(); defer a.mu.Unlock(); C.tr_auth_free(a.p); a.p = nil }
func (a *authentication) endSessions() {
	a.mu.RLock()
	defer a.mu.RUnlock()
	C.tr_auth_end_sessions(a.p)
}
func (a *authentication) valid(id uint64) bool {
	a.mu.RLock()
	defer a.mu.RUnlock()
	return a.p != nil && bool(C.tr_auth_live(a.p, C.uint64_t(id)))
}
func (a *authentication) authorize(w http.ResponseWriter, r *http.Request, addr string, body []byte) (uint64, bool) {
	a.mu.RLock()
	defer a.mu.RUnlock()
	if a.p == nil {
		http.Error(w, "Sharing ended", 410)
		return 0, false
	}
	peer, verb, path := C.CString(addr), C.CString(r.Method), C.CString(r.URL.Path)
	defer C.free(unsafe.Pointer(peer))
	defer C.free(unsafe.Pointer(verb))
	defer C.free(unsafe.Pointer(path))
	sid, ttl := C.CString(r.Header.Get("X-CokacRemote-Session")), C.CString(r.Header.Get("X-AlphaRemote-Login-Seconds"))
	defer C.free(unsafe.Pointer(sid))
	defer C.free(unsafe.Pointer(ttl))
	var ptr *C.char
	if len(body) > 0 {
		ptr = (*C.char)(unsafe.Pointer(&body[0]))
	}
	var reply C.tr_auth_reply
	status := int(C.ar_auth_route(a.p, peer, verb, path, sid, nil, ttl, ptr, C.size_t(len(body)), &reply))
	id := uint64(reply.id)
	if status == 0 && id != 0 {
		return id, true
	}
	if status == 0 {
		http.Error(w, "Password required", 401)
		return 0, false
	}
	if reply.retry_after > 0 {
		w.Header().Set("Retry-After", strconv.Itoa(int(reply.retry_after)))
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_, _ = w.Write([]byte(C.GoString(&reply.json[0])))
	return id, false
}
