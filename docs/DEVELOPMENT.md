# Alpha Remote 개발과 검증

현재 포크의 Android, iOS, macOS 빌드와 테스트는 [MOBILE-TESTS.md](MOBILE-TESTS.md)에 정리되어 있습니다. 시스템에 설치하기 전에 기존 앱과 새 앱에 대해 `bash macos/check-update.sh`를 실행하세요. 이 명령은 개인정보 보호 설정을 변경하지 않고 서명 호환성을 검사합니다.

## Windows

Windows x64 개발 환경에서 Visual Studio C++ 빌드 도구, Windows SDK, CMake, Python과 PowerShell을 준비합니다. 저장소 루트에서 `./windows/build.ps1 -UnitTests`로 빌드합니다. 실행 파일과 Web 폴더, WebView2Loader.dll을 함께 둡니다.

## Linux

GTK 3, WebKitGTK 4.1, OpenSSL 3, PipeWire, GStreamer, libportal, X11, XTest, libx264, libswscale, Wayland와 프로토콜의 개발 패키지가 필요합니다. 빌드된 실행 파일 옆의 web 디렉터리에서 공통 뷰어와 소스를 제공합니다.

```sh
cmake -S linux -B out/linux -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build out/linux --parallel 4
ctest --test-dir out/linux --output-on-failure
cmake -E copy_directory web out/linux/web
python3 scripts/source-archive.py out/linux/web/source.zip
```

공유와 입력은 사용자가 선택한 그래픽 세션에서 확인하세요. Xvfb 테스트는 실제 데스크톱의 권한 대화상자나 GPU 가속을 검증하지 않습니다.

## 별도 벤치마크

### Slim WebRTC Source Build (macOS Benchmark / Receiver Harness Only)
The production build uses the in-tree C `tailrtc/` engine. If you want to run the macOS head-to-head `MediaTransport` benchmark against libwebrtc M158 as a reference receiver:

```sh
# macOS: build slim WebRTC.xcframework for the reference receiver / benchmark harness
./scripts/webrtc/build-macos.sh
ALPHAREMOTE_WEBRTC_LOCAL_PATH=/path/to/WebRTC.xcframework swift test --package-path macos
```

---
