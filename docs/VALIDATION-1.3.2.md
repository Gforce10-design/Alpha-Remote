# Alpha Remote 검증 절차

실제 화면이나 개인 계정 없이 실행할 수 있는 시험을 먼저 진행합니다. 굵은 글씨로 안내한 제한은 각 시험에서 실제로 확인한 범위를 나타냅니다. 설치 방법은 [모바일 시험 안내](MOBILE-TESTS.md)와 [개발 안내](DEVELOPMENT.md)를 참고하세요.

## 1. Android 공유 준비와 접속

별도의 Android 에뮬레이터를 만들고 아래 명령의 ANDROID_SERIAL을 그 에뮬레이터로 지정합니다. 시험 APK는 대상 앱과 같은 로컬 개발 서명이 필요합니다. 공유 준비 시험은 새 앱 상태에서 Tailscale 로그인 주소를 받을 때까지만 실행합니다. 기기 등록과 화면 공유를 자동 승인하지 않습니다.

```sh
bash scripts/build-mobile.sh android
(cd android && ./gradlew :app:assembleLocal :app:assembleLocalAndroidTest)
adb install -r android/app/build/outputs/apk/local/app-local.apk
adb install -r android/app/build/outputs/apk/androidTest/local/app-local-androidTest.apk
adb shell getconf PAGE_SIZE
adb shell am instrument -w -e checkShareSetup yes kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
for platform in macos windows linux; do
  adb shell am instrument -w -e targetPlatform "$platform" kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
done
adb shell am instrument -w -e fiveMinutes yes kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
```

공유 준비의 기대값은 `setup=login`입니다. 플랫폼별 시험은 기기 목록과 비밀번호 화면, 영상 재생, F8을 눌렀다 놓은 후 4, 화면 버튼, 창 크기, 포커스 해제, 복귀와 재실행을 확인합니다. 키 입력 대상은 로컬 모의 호스트입니다. 5분 시험은 시간을 앞당기지 않고 132초에 로그인과 영상을 확인한 다음, 305초 이후에 새 로그인과 비어 있는 입력란을 확인합니다. 각 시험의 최종 코드는 `-1`이어야 합니다.

## 2. Android 보조 디스플레이

Android Emulator가 제공하는 별도 모니터에서 사용합니다. **실제 Samsung DeX 키보드나 물리 모니터 시험은 별도로 필요합니다.** 다른 앱 화면은 녹화하지 않습니다.

```sh
adb emu multidisplay add 1 1920 1080 160 0
adb shell am instrument -w -e secondaryDisplay yes -e targetPlatform windows kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
```

두 번째 명령이 `fixture=ready-to-resize`를 표시하면, 같은 기기를 선택한 다른 터미널에서 `adb emu multidisplay add 1 1400 876 160 0`을 실행합니다. 종료 후 `adb emu multidisplay del 1`로 이 시험에서 추가한 모니터를 제거합니다. 다른 운영체제를 확인할 때는 대상 값을 macos 또는 linux로 바꿉니다. 시스템 표시줄과 제목 표시줄에 따라 사용 가능한 창 높이가 달라집니다.

## 3. 모바일 호스트의 네트워크, 영상과 입력

`scripts/build-mobile.sh`로 호스트의 정적 파일을 준비합니다. FFmpeg, Node, Playwright와 Chromium을 설치한 다음 아래 명령을 사용합니다.

```sh
(cd mobile/host && ALPHA_BROWSER_TEST=1 go test -race -tags=integration -count=3 -timeout=200s .)
```

로컬 Tailscale 시험 제어 서버와 메모리 내 임시 노드 두 대를 사용합니다. 운영 Tailscale 계정의 로그인 정보와 시스템의 신뢰 저장소를 변경하지 않습니다. 테스트 전용 TLS 인증서의 이름과 신뢰 체인을 검증합니다. 앱의 호스트 코드에서 기기 확인, 시간 선택 로그인, WebRTC 영상 패킷, 터치 좌표 수신, 로그아웃을 검사합니다. 별도 브라우저 시험에서 실제 H.264 디코딩과 Android 제어·보기 전용, iOS 보기 전용을 확인합니다. **운영체제의 화면 공유 승인과 물리적 터치 실행은 별도 단계입니다.**

호스트 쪽의 실제 경과 시간을 확인하려면 다음 시험을 별도로 실행합니다. 105초와 132초에 각각 장시간 유휴 상태인 영상 연결을 확인합니다. 최초 로그인으로 영상을 다시 연결한 뒤 295초까지 주기적으로 상태를 알리고, 305초가 지나면 활성 영상과 로그인 자격이 모두 만료됐는지 확인합니다.

```sh
(cd mobile/host && ALPHA_REAL_TIME_LOGIN=1 go test -race -tags=integration -count=1 -timeout=380s -run '^TestPrivateNetworkRoundTrip$' -v .)
```

## 4. iPhone과 iPad 앱 내부 뷰어

Xcode, esbuild, 부팅된 Apple Silicon용 일회용 iPhone과 iPad 시뮬레이터가 필요합니다. esbuild가 기본 경로에 없으면 ESBUILD 환경 변수로 경로를 지정합니다.

```sh
python3 tests/e2e/native-apple.py "$IPHONE_SIM" "$IPAD_SIM"
```

실제 SwiftUI 연결 화면과 WKWebView 구성에 시험용 페이지를 주입합니다. 앱 UI, 비영구 데이터 저장소, 재생, 키 조합, 화면 채우기, 백그라운드와 재실행을 검사합니다. 실제 네트워크 연결과 iOS 기기 서명은 이 시험 범위에서 제외됩니다. 운영 앱에는 시험 페이지를 넣지 않습니다.

## 5. Linux 합성 화면 인코딩

Linux 개발 라이브러리, FFmpeg, Xvfb, xauth와 GStreamer의 X11 캡처 플러그인이 필요합니다. 화면을 캡처하는 코드는 빈 Xvfb 화면에서만 사용합니다. 이 시험은 X11과 소프트웨어 인코더의 실제 코드를 호출하고, 합성 이미지만 디코딩합니다.

```sh
python3 tests/linux/verify_display_stream.py --repeat 3
```

해상도별로 4.5초씩 움직이는 창을 렌더링합니다. 캡처 시각을 기준으로 프레임 속도를 측정하고 키프레임 수, 인코딩 시간과 디코딩한 프레임 수를 비교합니다. 네트워크 지연과 원격 화면의 표시 속도는 별도로 측정해야 합니다.

## 6. Windows 실기기와 가상 머신

일반 사용자의 Windows 바탕화면에서 Windows 시험용 묶음의 Run-Checks.cmd를 실행합니다. 결과는 같은 폴더의 Alpha-Remote-result.txt에 남습니다. 자동 전송하지 않습니다. 실제 키를 보내는 옵션은 사용하지 않습니다.

아래 검사는 이 소스에서 새로 빌드한 Windows 시험 실행 파일을 사용합니다. 기존 1.3.5 시험용 ZIP에는 새 명령이 들어 있지 않습니다. 한 검사가 다른 검사의 결과를 가리지 않도록 각각 실행합니다.

```powershell
./test_input.exe --recorded-only
./test_input.exe --layout-es
./test_input.exe --layout-us
./test_transfer_download.exe
./test_transfer_download.exe --registered-only
```

- `--recorded-only`는 모의 입력 기록으로 키 코드와 누름·해제 순서를 확인합니다. 실제 키는 보내지 않습니다.
- `--layout-es`와 `--layout-us`는 Windows가 해당 배열을 실제로 불러온 경우에만 문자 변환을 검사합니다. 스페인어에는 악센트 조합과 AltGr가 포함됩니다.
- 파일 시험은 직접 만든 유니코드 파일 두 개의 이름·크기·HTTP 응답 내용을 검사합니다. 비대화형 LocalSystem 환경에서는 등록된 경로가 사용자 세션 없이 열리지 않는지도 확인합니다. `--registered-only`는 일반 로그인 환경에서 등록된 파일을 열어 전송하는 별도 검사입니다.
- 종료 코드 0은 통과, 1은 실패입니다. 비대화형 Windows 세션 0으로 확인되고 해당 기능을 실행할 수 없는 경우 77을 반환합니다. CTest에서 이를 미실행으로 분류합니다. 로그인된 Windows 바탕화면에서 77이 나온 항목을 다시 확인합니다. 강제로 권한을 변경하거나 서비스에 대화형 데스크톱을 부여하지 않습니다.

## 6.1 Android 모의 호스트 응답과 공유 선택

일회용 Android 에뮬레이터에 이 소스에서 빌드한 앱과 시험 APK를 설치합니다. `EMULATOR`에는 해당 에뮬레이터의 일련번호를 지정합니다. 첫 요청부터 시험 페이지 하나만 사용합니다. 프로덕션 앱에는 응답을 지연시키는 옵션이 없습니다.

```sh
runner=kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
adb -s "$EMULATOR" shell am instrument -w -e targetPlatform windows "$runner"
adb -s "$EMULATOR" shell am instrument -w -e targetPlatform windows -e callbackProbe late-read "$runner"
adb -s "$EMULATOR" shell am instrument -w -e targetPlatform windows -e callbackProbe lost-read "$runner"
adb -s "$EMULATOR" shell am instrument -w -e targetPlatform windows -e callbackProbe lost-action "$runner"
adb -s "$EMULATOR" shell am instrument -w -e reloadDisplay yes "$runner"
adb -s "$EMULATOR" shell am instrument -w -e checkShareForm yes "$runner"
```

| 시험 | 기대 결과 |
| --- | --- |
| 기본 실행 | 결과 코드 −1, 로그인과 영상·입력·복귀 확인 |
| late-read | 첫 읽기 응답만 3.35초 늦춥니다. 원래 12초 제한 안에서 다시 확인하고 −1을 반환합니다. `readTimeouts`는 1 이상입니다 |
| lost-read | 계속 응답이 없으면 `condition timeout at local only`와 조회·누락 횟수를 출력하고 결과 코드 0으로 실패합니다 |
| lost-action | 로그인 응답이 없으면 `action timeout at login submit`으로 한 번 실패합니다. 로그인·탭은 다시 보내지 않습니다 |
| reloadDisplay | 모의 호스트에 로그인하고 `/display/main`에서 새로고침합니다. 새 모의 호스트와 빈 로그인 창을 확인합니다. 5분 만료 시험은 1절에서 따로 실행합니다 |
| checkShareForm | 실제 공유 화면에 알림 거부, 공유 취소, 공유 데이터 누락 결과를 모의로 전달합니다. 터치 선택이 해제되고 공유가 시작되지 않아야 합니다. 시스템 권한은 요청하지 않습니다 |

누락 시험 두 건은 실패를 의도적으로 유발합니다. 일반 회귀 시험 통과 건수에 합산하지 않습니다. 실제 최초 시간 초과의 발생 단계는 이전 기록에 남아 있지 않습니다.

## 7. 모바일 1.3.4 HTTPS·브라우저 조합 시험

Android와 iOS에서는 데스크톱 전용 LocalAPI 인증서 요청 대신 앱에 내장한 Tailscale 노드가 자기 주소에 대해 발급한 인증서를 씁니다. 실제 네트워크와 별도로, 기기 두 대를 모사한 시험 제어 서버와 HTTPS 테스트를 실행합니다. 호스트명·인증서 신뢰 체인이 맞아야만 미디어를 열 수 있습니다. 기기 인증서와 개인 키는 시험 기록에 포함하지 마세요.

일치하는 Playwright와 브라우저를 설치하고 아래 명령을 실행합니다. WEBKIT_BIN을 지정할 경우 같은 브라우저 버전에 맞는 playwright-core가 필요합니다. WebKit 데스크톱 시험은 실제 Mac 뷰어의 StreamMonitor.swift에서 영상 처리 스크립트를 가져옵니다. 시험용 HTTPS 요청은 임시 서버 인증서를 검증하는 테스트 전용 경로로 전달됩니다. 실제 앱의 기기 등록·실제 네트워크 전송은 따로 확인합니다.

```sh
cd mobile/host
for webkit in 0 1; do
  for desktop in 0 1; do
    ALPHA_BROWSER_TEST=1 ALPHA_TABLET_STREAM=1 ALPHA_WEBKIT=$webkit ALPHA_DESKTOP=$desktop \
      go test -race -count=2 -run '^TestMobileViewer$' -timeout=240s -v .
  done
done
```

브라우저 엔진 2종, 데스크톱·터치 구성 2종, Android 제어·Android 보기·iOS 보기 3종을 각각 두 번 실행합니다. 합성 화면 1920×1200의 H.264 디코딩, 제어 모드에 한정된 탭과 홈 명령 수신, 종료 후 로그인 화면을 확인합니다. iOS 기기 자체를 외부에서 조작하는 시험은 포함하지 않습니다.

## 8. Android 인코더에서 Mac 뷰어까지

Android 36 ARM64 시험용 에뮬레이터와 설치된 로컬 앱을 사용합니다. 위 1번 절차처럼 Android SDK, NDK, JDK, Go와 모바일 호스트 빌드를 준비하세요. 아래에서 EMULATOR는 전용 에뮬레이터 일련번호입니다. 실제 기기에서는 실행하지 않습니다.

```sh
bash tests/e2e/build-android-transport.sh
adb -s "$EMULATOR" install -r android/app/build/outputs/apk/androidTest/local/app-local-androidTest.apk
adb -s "$EMULATOR" shell am instrument -w -e sandboxTransport yes kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
adb -s "$EMULATOR" shell am instrument -w -e syntheticVideo yes kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
work="$(mktemp -d)"
adb -s "$EMULATOR" pull /sdcard/Android/data/kr.local.alpharemote/files/AlphaSynthetic.avc "$work/AlphaSynthetic.avc"
python3 tests/e2e/verify-android-video.py "$work/AlphaSynthetic.avc"
```

두 시험은 모두 `PASS`와 최종 코드 `-1`을 확인합니다. 첫 시험은 일반 Android 앱 권한에서 인증서와 전송을 함께 검사합니다. 시험 전용 JNI 라이브러리가 메모리에 구성한 Tailscale 노드 두 대를 연결합니다. 움직이는 도형을 Android의 MediaCodec으로 인코딩합니다. 전송한 H.264 영상 90프레임을 WebRTC 수신단에서 다시 조립하고, 원본과 프레임마다 바이트를 비교합니다. 이어서 원격 탭의 누름·뗌 좌표를 검사하고 로그아웃합니다. **실제 사용자 계정, 화면 공유, 접근성, 시스템 인증서 변경은 필요하지 않습니다.**

두 번째 시험에서 인코딩한 파일은 별도로 꺼내 FFmpeg와 FFprobe로 검증합니다. 1920×1200 영상에서 화면 중앙부의 색과 도형의 위치를 90프레임 모두 검사합니다. 앱의 화면 전송 설정과 동일하게 초당 60프레임을 요청하고 30번째 프레임 부근에서 새 기준 화면을 요청합니다. 이는 실제 화면 표시 속도를 측정하는 시험과 다릅니다.

```sh
export ALPHA_ANDROID_TEST_STREAM="$work/AlphaSynthetic.avc"
(cd mobile/host && go test -race -tags=integration -count=3 -v -run '^TestPrivateNetworkRoundTrip$' .)
```

이 환경 변수로 7번을 다시 실행하면 데스크톱과 터치 브라우저가 Android 인코더에서 만든 영상을 받습니다. 브라우저에는 같은 도형이 여섯 곳 이상의 위치에 나타나야 합니다. 각 연결은 시험 전용 로컬 호스트에서 시작하며, 별도 네트워크 시험과 합산해 실물 기기의 연결로 판정하지 않습니다.

Apple Silicon Mac에서는 다음 명령으로 macOS 자체의 WKWebView를 사용합니다. 작은 합성 영상 창이 열렸다가 닫힙니다. 이 시험 실행 파일은 로컬 주소, 해당 시험 인증서와 이름이 맞을 때만 요청을 받아들입니다. 로그인과 로그아웃, 실제 영상 통계, 도형의 이동, 제어·보기 모드별 입력 허용을 검사합니다.

```sh
swiftc -parse-as-library -target arm64-apple-macos14.0 tests/e2e/mac-mobile-viewer.swift \
  macos/Sources/AlphaViewer/StreamMonitor.swift -o "$work/MacViewerCheck"
(cd mobile/host && ALPHA_BROWSER_TEST=1 ALPHA_MAC_TEST_RUNNER="$work/MacViewerCheck" \
  go test -race -count=2 -v -timeout=240s -run '^TestMobileViewer$' .)
unset ALPHA_ANDROID_TEST_STREAM
```

**실물 검증 조건**은 갤럭시 탭에서 사용자가 공유와 터치를 허용한 시각, Mac 로그인 이후 영상 디코딩 통계, 시험 버튼에 대응하는 실제 입력입니다. 로그인 화면이 뜨기 전 발생한 직접 터치는 제외합니다. 시험 뒤 공유자는 태블릿에서 공유를 중지하고, 다른 기기에서는 뷰어를 닫습니다. 비밀번호와 개인 화면은 증빙 자료에 포함하지 않습니다.

## 9. 내 기기 목록과 공유 상태

- Android 전용 시험 APK에서 `-e routePreview inventory`를 사용하면 실제 Tailscale 등록 없이 6개 모의 기기를 표시합니다. 제어 2대, 보기 전용 1대, 응답 없음·오프라인·주소 없음 각 1대를 확인하고, 공유 권한 상태가 바뀌면 기존 연결 동작이 사라지는지 검사합니다.
- iOS 디버그 시뮬레이터에서 `--directory-preview`로 같은 상태 구성을 확인합니다. 이 미리보기는 배포 빌드에 들어가지 않습니다.
- macOS의 `DeviceInventoryTests`와 Windows 및 Linux의 `test_device_inventory`는 상태 해석과 이전 응답 처리를 검사합니다. Linux의 `test_tailscale`은 64개를 초과하는 등록과 소유자 필터도 확인합니다. Windows의 `test_device_directory`는 인터넷 연결 없이 목록에서 빠지는 항목이 없는지 확인합니다.
- 모바일 공통 모듈의 `go test -race -tags=integration -run '^TestDirectory' .`는 로컬 시험망에서 모바일 앱, VPN과 상대 등록을 분리하고 화면 공유 없이 목록만 읽는 동작을 확인합니다. `mobile/host`에서 실행하며 먼저 정적 파일을 준비해야 합니다.
