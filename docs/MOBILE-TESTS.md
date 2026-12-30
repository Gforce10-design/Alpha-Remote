# 모바일 빌드와 재검증

이 저장소의 `web/`이 Android 앱과 Mac 호스트용 브라우저 뷰어의 공통 소스입니다. `android/app`에서 생성하는 APK에는 이 뷰어가 정적 리소스로 들어갑니다. `/api/` 요청과 WebRTC 통신은 선택한 호스트와 직접 이뤄집니다. 원격 비밀번호 처리와 영상 송신 코드는 기존 CokacRemote의 것을 사용합니다.

## Android 항상 대기 시험

- `mobile/host`에서 `ALPHA_STANDBY_TEST=1 go test -race -tags integration -run '^TestPrivateNetworkRoundTrip$' -count=1 .`을 실행하면 격리된 Tailscale 시험망에서 초기 차단, 로그인, 영상과 터치, 잠금과 해제, 이전 로그인 거부, 새 접속과 로그아웃을 검증합니다.
- `StandbyPolicyTest`에서 화면 꺼짐, 잠금, 알림, 접근성, VPN과 인증 조건을 확인합니다. `WindowAreasTest`는 제목 표시줄, 보호된 창 겹침, 이전 포커스 상실을 구분합니다.
- 실기기에서는 설치 직후 대기가 꺼져 있는지 먼저 확인합니다. 소유자가 직접 활성화한 뒤 앱을 내려놓고 기기 선택과 비밀번호만으로 접속합니다. 알림의 중지, 화면 끄기, 잠금 해제 후 재인증까지 확인합니다.

## Android 창 조작 회귀 시험

`PopupPlanTest`는 모서리의 시작 좌표와 최종 창 크기를 확인합니다. `PopupMotionTest`는 다른 창으로 전환하거나 연결을 끊었을 때 후속 조작이 실행되지 않는지 검사합니다. `WindowAreasTest`는 일반 앱과 제목 표시줄의 식별자가 바뀌어도 동일한 창인지 확인하는 조건을 검증합니다. 터치용 브라우저 시험은 상대 이동량 전송 순서와 실제 버튼의 전환을 함께 확인합니다.

대기 상태는 `adb shell am instrument -w -e idleTest standby kr.local.alpharemote.test/kr.local.alpharemote.MobileTest`로 시험합니다. 자체 가상 디스플레이에 색을 바꿔 그립니다. 접속자가 없을 때는 인코딩이 멈추고, 접속이 돌아오면 새 키 프레임과 후속 움직임이 도착하는지 네 번 확인합니다. 실제 기기 화면은 캡처하지 않습니다.

가상 태블릿에서 앱과 테스트 APK를 설치한 후 `adb shell am instrument -w -e targetPlatform android kr.local.alpharemote.test/kr.local.alpharemote.MobileTest`로 시험합니다. 앱 안의 합성 화면에서 직접 터치와 정밀 조작의 첫 누름, 이동과 놓기, 연속 탭, 제한 안내, 홈을 검증합니다. 실기기와 계정에 접속하지 않습니다.

로컬 빌드 후 `node --test tests/*.test.mjs`와 Android 단위 시험에서 조준과 놓기, 빠른 연속 탭, 입력 취소를 확인합니다. Android 에뮬레이터의 `sharingWindow` 시험은 Android 연속 제스처 생성까지 검사합니다. 접근성 권한은 켜지 않습니다.

Node와 Playwright가 준비된 환경에서 `cd mobile/host` 후 `ALPHA_BROWSER_TEST=1 go test -race -count=1 -run '^TestMobileViewer$' .`을 실행합니다. 자체 합성 영상으로 첫 이동이 손을 떼기 전에 도착하는지, 제한 안내와 홈 동작이 왕복하는지, 보기 전용 화면에는 조작 도구가 없는지 검사합니다. 실기기에서는 두 기기의 역할을 바꿔 창 이동, 크기 조절, 연속 탭, 보호된 창에서 홈으로 돌아오기를 따로 확인합니다.

## 로컬 빌드

macOS에서 Xcode, Python 3, CMake, JDK 17, Go 1.27.4, Android SDK 36, NDK 28.2.13676358을 준비합니다. 새 파일은 Git에 추가한 후 빌드하세요. `scripts/source-archive.py`가 Git이 추적하는 파일 목록을 사용해 현재 작업본을 묶습니다. 압축 파일로 받은 소스에서는 `SOURCE-FILES.txt`를 사용합니다. 배포용 소스에 민감한 파일을 추가하지 마세요.

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
bash scripts/build-mobile.sh android
(cd android && ./gradlew :app:assembleLocal :app:lintLocal :app:testLocalUnitTest)
bash tailrtc/scripts/build_mbedtls_min.sh
bash macos/build.sh --release
bash macos/check-update.sh
```

앱은 `android/app/build/outputs/apk/local/app-local.apk`와 `macos/.build/Alpha Remote.app`에 생성됩니다. Mac 뷰어는 앱에 통합되어 있습니다. 개발용 빌드에서는 기존 설치 앱의 서명 인증서를 그대로 사용합니다. 다른 서명으로 교체하면 macOS에서 권한을 다시 요청할 수 있습니다. 이 명령은 Mac에 앱을 설치하지 않습니다.

## 자동 시험

```sh
node --test tests/*.test.mjs
ALPHAREMOTE_SKIP_WEBRTC=1 swift test --package-path macos --filter 'BinaryInputTests|HEVCLimitsTests|AudioEncoderTests|SessionOwnershipTests|testStaticRoutesMIMETypesHEADAndTraversal'
```

별도 시험 환경에 Playwright와 Chromium을 준비합니다. Node가 Playwright를 찾지 못하면 설치된 모듈 디렉터리를 `NODE_PATH`로 지정합니다. `web_smoke.py`에는 Chrome 또는 Chrome Headless Shell 실행 파일 위치를 `CHROME`으로 지정할 수 있습니다.

```sh
python3 tests/web_smoke.py
node tests/e2e/mobile-web.mjs
node tests/e2e/lifetime-resolution.mjs
ALPHA_WINDOWS=1 ALPHA_DESKTOP=1 node tests/e2e/lifetime-resolution.mjs
(cd mobile/host && ALPHA_BROWSER_TEST=1 go test -race -count=1 ./...)
node tests/e2e/frame-compare.cjs /path/to/upstream/web
```

`MOBILE_RESULTS`를 지정하면 각 화면의 스크린샷을 저장합니다. `VIEWER_DIR`를 지정하면 그 디렉터리의 빌드된 뷰어로 점검합니다. `frame-compare.cjs`는 960×540, 60fps를 목표로 움직이는 캔버스 영상을 만듭니다. 같은 기기 안의 두 WebRTC 피어와 1920×1080 Chromium 뷰포트를 씁니다. 약 1초 준비 후 5초 동안 브라우저가 합성기로 보낸 프레임 수 차이와 수신부의 디코딩·드롭 통계를 기록합니다. 원본과 수정본을 각 3회 측정합니다. 실제 포터블 모니터의 출력 주사율이나 인터넷 지연을 측정하지 않습니다.

## Android 에뮬레이터

전용 시험 기기에서만 실행하세요. 아래 명령은 시험용 앱 두 개를 지정된 에뮬레이터에 설치합니다. 테스트 APK는 실제 로그인, 외부 접속, 키 주입 서비스를 사용하지 않고 합성 영상과 수신 결과를 검사합니다.

```sh
cd android
./gradlew :app:assembleLocal :app:assembleLocalAndroidTest
adb -s "$EMULATOR" install -r app/build/outputs/apk/local/app-local.apk
adb -s "$EMULATOR" install -r app/build/outputs/apk/androidTest/local/app-local-androidTest.apk
adb -s "$EMULATOR" shell am instrument -w kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
```

출력에 `mobile=PASS`와 `INSTRUMENTATION_CODE: -1`이 모두 있어야 합니다. 초기 화면과 로그인 입력 보호, H.264 또는 플랫폼 협상 코덱으로 재생, F8 후 4, 화면 버튼 5, 창 크기 변경, 포커스 해제, 백그라운드에서 복귀했을 때의 로그인, 종료 후 재인증을 확인합니다.

## iPhone과 iPad 시뮬레이터

위의 Mbed TLS 빌드 후 FFmpeg와 libx264를 준비합니다. 전용 iOS 시뮬레이터를 부팅하고 저장소 루트에서 실행합니다.

```sh
python3 tests/e2e/mobile-safari.py "$SIMULATOR_UDID" --screenshot preview.png
```

시뮬레이터 Safari가 루프백 HTTP 시험 페이지에 접속합니다. 실제 호스트나 Mac의 화면·키보드는 사용하지 않습니다. 이 시험은 TailRTC가 합성 H.264 프레임을 보내고 Safari 페이지가 영역 캡처 버튼을 선택했을 때, TailRTC 수신부에 정상적인 6개 키 프레임이 도착하는지와 영상이 진행되는지 확인합니다. 결과에서 `captureChord` 값이 `PASS`이고 `offers`가 1이어야 합니다. 시험용 로컬 서버와 송신기는 시험이 끝나면 닫힙니다.


## iOS 앱

Xcode와 XcodeGen을 설치하고 저장소 루트에서 실행합니다. 시뮬레이터는 Apple Silicon용입니다. iOS 27용 공유 선택기를 빌드하려면 해당 SDK가 필요합니다.

```sh
bash scripts/build-mobile.sh iphoneos
bash scripts/build-mobile.sh iphonesimulator
(cd ios && xcodegen generate)
xcodebuild -project ios/AlphaRemote.xcodeproj -scheme AlphaRemote -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' -configuration Debug -derivedDataPath ios/DerivedData CODE_SIGNING_ALLOWED=NO ARCHS=arm64 build
```

실기기용은 프로젝트의 Signing & Capabilities에서 본인의 개발 팀과 기기에 맞는 서명 프로필을 사용합니다. 서명하지 않은 IPA는 실기기에 바로 설치할 수 없습니다.

## Android 공유 창 겹침 시험

개인 데이터가 없고 계정 등록과 화면 공유를 하지 않은 API 36 태블릿 에뮬레이터에서만 진행합니다. 2560×1600 가로 화면에서 시계 앱을 멀티윈도우 모드로 열고 시계 앱의 창에 (300, 620)이 포함되게 합니다. 본문에 나온 로컬 빌드와 계측 APK를 설치합니다.

```sh
adb shell am instrument -w -e sharingWindow yes kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
```

계측 APK에서만 원격 탭의 좌표와 공유 상태를 모의합니다. 보기 전용, 창 내부, 가장자리 탭은 창을 유지해야 합니다. 정상 외부 탭에서 공유 작업이 종료되지 않고 초점이 뒤쪽 시계 앱으로 옮겨 가야 합니다. Android 화면 캡처나 접근성 권한 승인은 사용하지 않습니다. 물리 기기의 영상 전송과 터치 시험은 별도입니다.

## 정지 화면 첫 영상 시험

API 36 태블릿 에뮬레이터에서 본문에 나온 로컬 앱과 계측 APK를 설치한 뒤 두 방향을 확인합니다.

```sh
adb shell am instrument -w -e idleTest landscape kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
adb shell am instrument -w -e idleTest portrait kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
```

계측 앱은 외부 앱이나 실제 화면이 포함되지 않는 단색 가상 디스플레이를 만듭니다. 영상 버퍼가 멈춘 것을 확인한 뒤 운영 앱의 프레임 갱신 코드를 사용해 매번 새 H.264 기준 프레임이 생성되는지 확인합니다. 종료 직전의 갱신 요청이 취소되는지도 검사합니다. 입력에서 인코더 출력까지 측정하며 인터넷 연결 시간은 포함하지 않습니다.

## 고정 비밀번호와 화면 전송 시각

사용자 계정과 원격 비밀번호를 설정한 적이 없는 전용 Android 에뮬레이터에서만 실행합니다. 임의의 시험 입력으로 보호된 로컬 저장소에 기록하고, 프로세스를 닫은 뒤 같은 기기에서 다시 읽습니다. 변경과 삭제, 손상된 데이터 거부도 검사합니다. 실제 화면 공유는 열지 않습니다.

```sh
adb shell am instrument -w -e hostPasswordTest save kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
adb shell am force-stop kr.local.alpharemote
adb shell am instrument -w -e hostPasswordTest reopen kr.local.alpharemote.test/kr.local.alpharemote.MobileTest
cd mobile/host
go test -race ./...
```

모바일 호스트의 테스트에서는 비밀번호를 재설정하지 않아도 새 공유에 다시 로그인할 수 있는지, 이전 로그인은 거부되는지 확인합니다. H.264 시험은 루프백에서 프레임을 불규칙하게 보내고 수신 측 RTP 타임스탬프와 실제 전송 간격을 비교합니다.
