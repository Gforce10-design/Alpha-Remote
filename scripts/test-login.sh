#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -f "$tmp/test"; rmdir "$tmp"' EXIT
cc -O2 -pthread -DALPHA_AUTH_TEST_CLOCK -DARGON2_NO_THREADS -Ishared/auth -Ishared/auth/argon2/include \
   tests/login_lifetime.c shared/auth/PasswordAuth.c shared/auth/argon2/src/{argon2,core,encoding,ref,blake2/blake2b}.c -o "$tmp/test"
"$tmp/test"
