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

`test_input.exe --recorded-only`는 합성 입력의 Windows 키 코드와 키 해제 순서를 검사합니다. `test_input.exe`는 이와 별개로 언어별 키보드 배열 변환까지 검사합니다. 서비스 환경에서 배열을 불러오지 못하면 일반 사용자 환경에서 다시 실행해야 합니다. 파일 시험 역시 임시 사용자 파일의 열기·내용 비교를 포함합니다. 비대화형 서비스에서의 실패를 데스크톱 통과로 기록하지 않습니다.
