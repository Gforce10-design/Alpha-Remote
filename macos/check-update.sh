#!/bin/bash
# Compare both macOS designated requirements without printing signer information.
# This checks signing compatibility only. It never changes privacy preferences.
set -eu
proposal=${1:-"$(dirname "$0")/.build/Alpha Remote.app"}
installed=${2:-"$HOME/Applications/Alpha Remote.app"}
check_bundle() {
    [[ -d "$1" && ! -L "$1" ]] || return 1
    [[ "$(plutil -extract CFBundleIdentifier raw "$1/Contents/Info.plist")" = kr.local.alpharemote ]] || return 1
    codesign --verify --deep --strict "$1" >/dev/null 2>&1
}
requirement() {
    codesign --display -r - "$1" 2>&1 | sed -n 's/^designated => //p'
}
if ! check_bundle "$proposal"; then
    echo 'Alpha Remote 설치 파일의 서명 또는 식별자를 확인하세요.' >&2
    exit 1
fi
if [[ ! -e "$installed" ]]; then
    if [[ -z "$(requirement "$proposal")" ]]; then
        echo '임시 서명입니다. 다음 업데이트에서 화면 기록과 손쉬운 사용 권한을 다시 요청할 수 있습니다.' >&2
    fi
    exit 0
fi
if ! check_bundle "$installed"; then
    echo '기존 설치본의 서명 또는 식별자를 확인할 수 없습니다.' >&2
    exit 1
fi
old=$(requirement "$installed")
new=$(requirement "$proposal")
if [[ -z "$old" ]]; then
    echo '기존 설치본은 임시 서명을 사용했습니다. 새 서명으로 전환할 때 권한을 다시 요청할 수 있습니다.' >&2
elif [[ -z "$new" ]] ||
     ! codesign --verify --strict --deep "-R=$old" "$proposal" >/dev/null 2>&1 ||
     ! codesign --verify --strict --deep "-R=$new" "$installed" >/dev/null 2>&1; then
    echo '기존 앱과 다른 서명입니다. 기존 인증서로 다시 빌드한 뒤 설치하세요.' >&2
    exit 2
else
    echo '기존 앱과 새 앱의 서명 호환성을 양방향으로 확인했습니다.'
fi
