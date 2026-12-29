package main

import (
	"bytes"
	"testing"
)

func TestHostPasswordPersistsWithoutViewerSessions(t *testing.T) {
	h := testHost(t, true)
	first := signIn(t, h)
	record := passwordRecord([]byte("a fixture value"))
	defer clear(record)
	if len(record) < 32 || bytes.Contains(record, []byte("a fixture value")) {
		t.Fatal("invalid verifier")
	}
	h.auth.finish()
	h.auth = authFromRecord(record)
	if h.auth == nil {
		t.Fatal("cannot reopen host password")
	}
	if serve(h, "GET", "/api/status", first, nil).Code != 401 {
		t.Fatal("prior session was restored")
	}
	if serve(h, "POST", "/api/auth/password", "", record).Code != 401 {
		t.Fatal("verifier treated as a password")
	}
	fresh := signIn(t, h)
	if fresh == first || serve(h, "GET", "/api/status", fresh, nil).Code != 200 {
		t.Fatal("new login did not work")
	}
	h.auth.finish()
	changed := passwordRecord([]byte("a different fixture"))
	defer clear(changed)
	h.auth = authFromRecord(changed)
	if h.auth == nil || serve(h, "GET", "/api/status", fresh, nil).Code != 401 {
		t.Fatal("old login retained")
	}
	if serve(h, "POST", "/api/auth/password", "", []byte("a fixture value")).Code != 401 {
		t.Fatal("previous password accepted")
	}
}
func TestInvalidOrCorruptHostSecretRejected(t *testing.T) {
	if passwordRecord([]byte("short")) != nil || passwordRecord(make([]byte, 1025)) != nil {
		t.Fatal("secret size")
	}
	record := passwordRecord([]byte("a fixture value"))
	defer clear(record)
	for _, invalid := range [][]byte{nil, []byte("unverified input"), record[:8], append(bytes.Clone(record), 0), make([]byte, 300)} {
		if a := authFromRecord(invalid); a != nil {
			a.finish()
			t.Fatal("invalid record")
		}
	}
}
