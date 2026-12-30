# Changelog

## Alpha Remote 1.6.2 · Android (2026-12-30)

- 창을 옮길 때 화면 가장자리의 Android 뒤로 가기와 홈 동작 영역을 피합니다. 양쪽 모서리를 안전하게 잡을 수 있는지 먼저 확인합니다.
- 크기를 바꾼 뒤 잠깐 나타난 시스템 창의 알림이 남아 있어도 기존 앱과 제목 표시줄의 번호, 현재 포커스, 가림과 경계를 다시 확인합니다. 다른 창이나 보호된 화면으로 전환하면 조작을 중지합니다.

## Alpha Remote 1.6.1 · Android (2026-12-30)

- **창 조작**에서 **이동** 또는 **크기**를 선택한 후 화면의 편한 곳을 밀고 놓으면 앞에 있는 팝업 창의 위치와 크기를 바꿉니다. 제목 표시줄과 본문이 분리된 창을 대상으로 합니다.
- 창 번호와 위치를 동작 전후에 다시 확인합니다. 창이 바뀌거나 조작할 수 없는 창이면 중단하고 이유를 안내합니다. 기존의 직접 터치와 정밀 조작은 그대로 이용할 수 있습니다.

## Alpha Remote 1.6.0 · Android (2026-12-30)

- Android 11 이상에서 별도로 **항상 대기**를 켤 수 있습니다. Tailscale과 원격 비밀번호로 인증한 기기가 연결되면 화면과 터치를 전달합니다. 알림과 앱에서 끌 수 있습니다.
- 화면이 꺼지거나 잠기면 연결과 기존 로그인을 끝냅니다. 다시 잠금을 풀면 대기가 재개됩니다. 기기 목록에는 대기 상태와 연결 제한 사유를 표시합니다.
- 일반 앱과 시스템 제목 표시줄이 겹치는 경우 창의 위치·포커스·종류·번호를 비교합니다. 새 접근성 서비스는 선택 사항입니다.
- 1.5.2의 길게 눌러 끌기와 1.5.3의 고속 공유 대기 최적화를 포함합니다.

## Alpha Remote 1.5.3 · Android (2026-12-29)

- 고속 공유가 켜져 있어도 접속자가 없으면 화면을 영상 인코더에서 분리합니다. 인증된 영상 연결이 생기면 새 프레임부터 보냅니다. 알림에서 대기와 접속 중을 구별합니다.
- 이 버전에서 HTTPS 준비를 마치고 고정 비밀번호가 설정된 기기는 VPN이 켜져 있으면 공유 화면을 다시 열 때 연결을 준비합니다. 새 공유의 시스템 승인과 터치 선택은 그대로 유지합니다.

## Alpha Remote 1.5.2 · Android (2026-12-29)

- **직접 터치**로 가만히 누르고 있으면 상대 Android가 손을 움직이기 전부터 누름을 받습니다. 상대 기기가 첫 접촉을 확인하면 **누름 전달됨**이 표시됩니다.
- **정밀 조작**에서는 처음 짚은 점에 십자선을 두고, 두 번째 터치를 길게 눌러 그 지점을 잡을 수 있습니다. 짧은 탭과 바로 미는 동작은 그대로 지원합니다.

## Alpha Remote 1.5.1 · Android (2026-12-29)

- Android 기기를 원격으로 조작할 때 창을 천천히 끌거나 모서리에서 멈추면 끌기가 취소되던 문제를 수정했습니다. 같은 화면 픽셀에 머무는 중복 이동은 합치고, 마지막에 놓는 동작은 항상 전달합니다.

## Alpha Remote 1.5.0 · Android (2026-12-29)

- Android에서 창을 끌 때 손을 떼기 전부터 창이 움직입니다. 대기 중인 이동은 마지막 위치만 남기고, 연결이 끊기면 끌기를 끝냅니다.
- **정밀 조작**으로 창 제목 표시줄이나 작은 모서리를 4배로 확대해 조준한 뒤, 손이 편한 위치에서 끌거나 정확히 한 번 탭할 수 있습니다.
- 공유 창이 앞에 있거나 시스템이 조작을 제한할 때 접속한 기기에 안내를 표시합니다. **홈으로**를 누르면 제어 대상 기기의 홈으로 돌아갑니다.

## Alpha Remote 1.4.1 · Android와 iOS (2026-12-29)

- 모바일 기기에서 공유한 화면을 표시할 때, 수신기가 지원하면 안정적인 연결에서 추가 재생 대기를 줄입니다. 패킷 손실이나 흔들림이 늘면 재생 대기 범위를 넓힙니다.

## Alpha Remote 1.4.0 · Android와 iOS (2026-12-29)

- 제어받는 모바일 기기에서 원격 비밀번호를 한 번 설정하면 다음 연결부터는 접속하는 쪽에서만 입력합니다. 변경·삭제와 일회용 비밀번호를 지원합니다. 새 화면 공유의 시스템 승인과 공유별 터치 허용은 유지합니다.
- 화면이 잠시 멈춘 뒤 움직일 때 실제 프레임 간격을 기준으로 전송 시각을 맞춥니다. 첫 화면 확인 때문에 후속 프레임을 버리지 않습니다.
- Android 호스트의 영상을 받는 뷰어는 연결 상태에 따라 재생 버퍼를 조절합니다. 1.3.10의 정지 화면 갱신과 1.3.11의 창 전환 수정도 포함합니다.

## Alpha Remote 1.3.11 · Android (2026-12-29)

- 공유 창을 내리는 동안 뒤쪽 앱이 먼저 초점을 얻은 경우, 늦게 도착한 입력 때문에 해당 앱의 터치가 계속 차단되던 경로를 수정했습니다.
- 같은 창의 중복 상태 알림은 진행 중인 탭을 유지합니다. 다른 창으로 바뀌거나 보호된 화면이 열리면 진행 중인 입력을 취소합니다.
- 1.3.10의 첫 영상 갱신도 포함합니다.

## Alpha Remote 1.3.10 · Android (2026-12-29)

- 화면을 공유한 뒤 화면 변화가 없을 때 새로 접속하거나 다시 연결하면 첫 영상이 오지 않던 문제를 수정했습니다.
- 영상이 움직일 때는 기존 인코딩 경로를 유지합니다. 공유를 중지하거나 화면을 회전하면 이전 영상 입력에 예약된 갱신을 취소합니다.

## Alpha Remote 1.3.9 · Android (2026-12-29)

- 폰으로 태블릿을 조작할 때 앞에 뜬 Alpha Remote 공유 창 바깥을 탭하면 해당 창만 내려갑니다. 그 탭은 뒤쪽 앱의 버튼을 누르지 않습니다.
- 공유 중인 기기에서 직접 창을 내릴 수 있습니다. 화면 잠금 제한과 시스템 창 보호, 공유별 터치 승인은 그대로 유지합니다.

## Alpha Remote 1.3.8 (2026-12-29)

- 내 기기와 앱 및 서비스 등록을 나눠 표시합니다. 접힌 목록에서 기기 분류를 바꾸거나 개별 기기를 숨겼다가 복원할 수 있습니다.
- 화면을 공유하는 Android와 iOS 기기는 같은 계정에서 일반 VPN 등록을 확인해 두 등록을 한 줄로 보여 줍니다. 실제 연결은 확인된 공유 주소로만 진행합니다.
- 연결할 수 없는 기기에 설정 안내를 추가하고, 데스크톱 비밀번호 입력 문구와 도움말 링크를 Alpha Remote로 통일했습니다.

## Alpha Remote 1.3.7 (2026-12-28)

- 같은 Tailscale 계정에서 확인되는 내 기기를 표시합니다. 이전에 접속하지 않은 기기와 오프라인 기기도 볼 수 있습니다.
- 제어 가능, 보기 전용, 연결 불가를 따로 표시하고 확인된 사유와 점검 방법을 안내합니다. 등록 만료, 주소·인증서 문제, 상대 앱의 설정 미완료와 응답 시간 초과를 구분합니다.
- 즐겨찾기와 최근에 연 기기를 같은 상태에서 우선 정렬합니다. 원격 비밀번호와 영상 전송 방식은 그대로 유지합니다.
- 모바일은 기존 공유 등록을 재사용합니다. 처음에는 앱에서 같은 Tailscale 계정으로 목록을 연결할 수 있습니다. 목록을 불러올 때 화면 공유나 터치 제어가 시작되지 않습니다.

## Alpha Remote 1.3.6 (2026-12-28)

- Android에서 알림 권한을 거부하거나 화면 공유를 취소한 뒤 원격 터치 허용 선택이 다음 공유에 남지 않도록 했습니다. 원격 터치는 공유할 때마다 선택합니다.
- Android 모의 호스트에서 로그인 만료 후 다시 열린 화면을 검사합니다. 응답이 늦으면 상태 조회만 다시 시도하고 로그인이나 탭을 중복 전송하지 않습니다.
- Windows에서 유니코드 파일 읽기와 사용자가 로그인한 세션에서의 다운로드를 따로 검사합니다. 키 입력 기록과 스페인어·미국식 배열 변환도 나눠 확인합니다.
- Mac 자동 검사에 뷰어 단축키와 로그인 유지 시간을 추가했습니다. 연결 방식과 화면 전송 경로는 1.3.5와 같습니다.

## Alpha Remote 1.3.5 (2026-12-27)

- 연결 목록에서 조작하는 기기와 화면을 공유하는 기기를 구분합니다. 로그인 전에 상대 기기 이름과 방향, 보기 전용 여부를 확인할 수 있습니다.
- Android에서는 폰과 태블릿을 구분하고 같은 이름이 여러 개면 짧은 주소도 표시합니다. 내 기기의 공유 이름과 각 연결 대상의 로컬 별칭을 따로 관리합니다. 정보가 같은 검색 응답이 와도 선택 중인 기기 행을 바꾸지 않습니다.
- Android의 공유가 활성 상태이면 기기 목록에 공유 상태와 중지 버튼이 나타납니다. 기기 자신은 목록에서 제외합니다.
- iPhone과 iPad에는 표시 이름과 보기 전용 정보를, Mac과 Windows 및 Linux에는 방향과 모바일 기기 아이콘을 추가했습니다. 기존 공유 주소, 인증서, 로그인 시간과 영상·입력 경로를 유지합니다.

## 모바일 1.3.4 (2026-12-27)

- Android와 iOS에 없는 데스크톱용 인증서 요청 경로를 모바일 내장 Tailscale의 기기 인증서 기능으로 교체했습니다.
- 화면 공유 전에 기기 이름과 인증서 신뢰 체인을 확인합니다. TLS 연결은 공유 기기 주소에서만 받습니다.
- Android ARM64 환경에서도 격리된 두 노드 간의 영상 패킷과 입력 전달을 검증할 수 있습니다.

## Android 1.3.3 (2026-12-27)

- 기기의 Tailscale 주소와 HTTPS 인증서를 검증한 뒤에만 화면을 공유합니다.
- 발급 횟수 제한, 기기 시간, 주소와 네트워크 오류를 구별합니다. 민감한 응답 본문은 화면에 표시하지 않습니다.

## Windows 1.3.2 (2026-12-27)

- MinGW 빌드에서 누락되던 Common Controls 6 매니페스트를 포함했습니다. Windows 11에서 명령줄과 실행 파일 모두 시작할 수 있도록 수정했습니다.

## Android 1.3.2 (2026-12-27)

- Android의 공유 준비 중 네트워크 초기화 실패와 내부 상태 폴더 오류를 수정했습니다.
- 공유 준비 실패 후 같은 화면에서 다시 시도할 수 있습니다. 별도 시험 앱으로 공유 준비 단계가 Tailscale 로그인에 도달하는지도 검사합니다.

## Alpha Remote 1.3.1 (2026-12-27)

- Mac 빌드 6에서 뷰어 종료 시 Caps Lock 복구를 무기한 기다리는 경우를 수정했습니다.
- 이 기기에서만 표시 배율을 조절합니다. 실제 모니터를 바꿀 때 확인 절차를 추가했습니다.
- macOS 업데이트 전에 기존 앱과의 서명 호환성을 검사합니다.
- Android 백그라운드 복귀, 종료 후 로그인과 모바일 호스트의 재생 시험을 추가했습니다.

## Alpha Remote 1.3 (2026-12-27)

- Android, iPhone, iPad용 앱에서 접속과 화면 공유를 지원합니다. iOS 호스트는 보기 전용입니다.
- Mac, Windows, Linux에서 공유와 접속을 한 앱에 통합했습니다.
- 창 크기에 맞는 해상도와 로그인 유지 시간 선택을 추가했습니다.

## 원본 프로젝트 변경 내역

All notable changes are documented in this file.
Each release section is the single source of truth for GitHub Release notes (extracted via `python3 scripts/extract-changelog.py <version>`).

## CokacRemote 1.4.10 (unreleased)

- **Remote Unlock and remote access at the login window are removed**: nothing of CokacRemote runs as root any more. A locked Mac can still be unlocked remotely: open its address and type the account password. A Mac that has restarted can be reached only after someone has logged in at it. The menu item, the checkbox and `cokacremote login-window` are gone. If an earlier version had turned these on, this one removes the background service and the root-owned files the first time it starts, and says so if it could not.
- **Sound without short gaps**: sound packets over 480 bytes, as dense music makes them, were dropped. Packets of up to 1200 bytes are now sent.
- **A folder drop no longer loses files silently**: if part of a dropped folder cannot be read, the transfer is reported as failed.
- **Media keys are let go when the connection drops**: a volume, play or track key held at that moment stayed pressed on this Mac.
- **Caps Lock no longer holds up the host**: while an app that hangs is asked to switch the input source, the picture and the pointer keep going, and the keys typed meanwhile follow in order.

## CokacRemote 1.4.8 (2026-12-24)

- **Complete key events**: remote keys now carry the HID event that those of a real keyboard carry, with the key that was pressed when Fn turned it into another. macOS needs that to tell `fn⌃←` (window tiling) from `⌃Home`.
- **Force Quit works**: `⌥⌘⎋` now opens the Force Quit window of the remote Mac. macOS ignores it as a posted event, so it is entered through the HID system.
- **No key is dropped**: keys without a web name, such as Mission Control and brightness, are now passed on from the viewer app, and media keys work.

## CokacRemote 1.3.6 (2026-12-23)

- **Caps Lock switches the input source on this Mac**: on a Mac set to "Use the Caps Lock key to switch to and from ABC", Caps Lock pressed on the connecting device did nothing here, because macOS makes that switch only for a real keyboard. The host now asks the app being typed in to switch, as the Input menu does. No key is pressed for it, so it does not depend on the `⌃Space` shortcut. With the setting off, Caps Lock is passed on as before.

## CokacRemote 1.3.2 (2026-12-20)

- **Access log: nothing is deleted any more**: the log used to keep about 2 MB and drop older lines to make room. A full file is now set aside under a name that carries the time (`access.log.20261220-213005-123`) and kept until you remove it, and `cokacremote log` reads back through those files. The same holds for the login window's log.
- **Access log: repeated attempts are counted, not listed**: a sign-in attempt that failed or was refused used to add a line every time, with no limit, so a device on the tailnet could fill the log, and push earlier sign-ins out of it, without knowing the password. Such attempts are now written once and then counted, one line a minute (`repeated=412 within=60s`). Refused requests in the login window's log are counted the same way.

## CokacRemote 1.3.1 (2026-12-20)

- **Requests to other devices are bounded**: when the host asks another device on the tailnet what it is, or passes a wake request on to it, the reply is now limited to 64 KB and a few seconds in total, and a redirect is no longer followed. Before, one device on the tailnet could answer with an endless reply to use up the host's memory and keep the peer list from loading, or redirect the host's request to another address.
- **The login window copy is always the app itself**: if the installed app's path was a symbolic link, the link was copied into the root-only folder instead of the app, and its signature check, which follows links, still passed. The program run as root at the login window would then have stayed in a place that can be changed afterwards. The app behind a link is now what gets copied, and a copy in which the app, its `Contents` or its program is a link is refused.

## CokacRemote 1.3.0 (2026-12-20)

- **Remote access at the login window (macOS, experimental)**: a new option, off by default, makes the Mac reachable after a restart or a logout, before anyone has logged in. Connect with the usual address and remote password to see the login window, then log in with your account password. Turn it on from the menu bar icon (Allow Remote Access at the Login Window) or with `cokacremote login-window on`. It needs Remote Unlock on, FileVault off, and Tailscale running as a system daemon. Before login only the screen, keyboard and mouse are available. Turning it on takes an administrator's password. It runs a restricted, signature-checked copy of the host as root at the login window, and its sign-ins appear in `cokacremote log`; see [SECURITY.md](SECURITY.md). Not yet confirmed on a real Mac.
- **Media is tied to the Tailscale interface**: the UDP socket of a session used to listen on every network interface and drop packets by source address, which a device on the same Wi-Fi could forge to get its packets looked at (not to connect). It is now bound to the Tailscale interface, and a session is refused if that cannot be done.
- **Access log (macOS)**: connections that pass the password check but cannot be started are now recorded as `session-failed` with the reason.
- **macOS only: the Windows and Linux hosts were removed.** They were carried over from upstream and never verified here. Their sources, tests, packaging and the Windows build workflow are no longer in the repository; they remain in upstream TailRemote and in this repository's history up to `cokacremote-v1.1.0`. The web viewer still works from Windows, Linux and mobile browsers.

## CokacRemote 1.1.0 (2026-12-19)

- **Access log (macOS)**: the host now records sign-ins that worked or failed, sign-in attempts that were blocked for too many wrong passwords, sign-outs, password changes, and remote sessions starting and ending, with the time and the other device's tailnet address and name. Read it with `cokacremote log`, or open `~/Library/Logs/CokacRemote/access.log`. It never holds passwords, session tokens, screen or input content, or file names. The Windows and Linux hosts do not have it.
- Removed upstream's release workflow, which this repository cannot run; releases are made with `scripts/make-dmg.sh`.
- The Windows build workflow now runs only when started by hand, because Windows is not a supported platform.
- Removed the last places that still showed upstream's version number.

## CokacRemote 1.0.0 (2026-12-19)

The first release of CokacRemote, a fork of TailRemote v2.3.1. Version numbers start again at 1.0.0 and are unrelated to upstream's; release tags are named `cokacremote-v<version>`.

Everything below this section is the upstream TailRemote changelog, kept for history.

### Changes in this fork
- **Remote password required on all hosts**: macOS, Windows, and Linux hosts refuse remote screen, input, clipboard, and file access until the viewer enters a host password. Set it from the footer of the hub window on each host, or with `cokacremote password`. Verifiers are stored as Argon2id; sessions are bound to the caller's tailnet address, expire when idle, and are revoked on logout or password change. See [SECURITY.md](SECURITY.md).
- **Direct Network (LAN / VPN) mode disabled**: plain HTTP cannot carry the password safely, so the hub no longer shows the LAN / VPN tab and `direct on` / Linux `--direct` are refused.
- **No auto-update**: the hosts no longer contact an update server.
- **Locale packs served by the host** instead of a CDN.
- **Linux**: remote state-changing API requests must carry an `Origin` header, matching macOS and Windows.
- **Only macOS is verified.** The Windows and Linux hosts carry these changes but have not been checked by the maintainer; see the README.
- **Renamed to CokacRemote** (command `cokacremote`, identifier `com.cokacdir.cokacremote`), with links pointing at this repository and a source-code link on the connection screen. Settings from a TailRemote install are not carried over.

## v2.3.1 (2026-12-19)

> macOS hotfix release (Windows and Linux remain on v2.3.0). Native apps for iOS, Android & Steam: [tailremote.com/apps](https://tailremote.com/apps/).

### Fixes
- **macOS Tailscale Serve 403 regression (#188)**: Accepted Mac App Store Tailscale code signatures alongside Developer ID builds in loopback proxy verification, and handled restricted kernel socket table lookups on macOS 27 so both Mac App Store and standalone Tailscale Serve connections work reliably.

## v2.3.0 (2026-12-19)

> Native apps for iOS, Android & Steam: [tailremote.com/apps](https://tailremote.com/apps/) (feedback: [#179](https://github.com/LewisOrton/tailremote/issues/179)).

### Highlights
- **Color-accurate wide-gamut & HDR10 streaming (ITU-T H.273 / CICP)**: Added native Display P3 wide-gamut streaming on macOS, opt-in 10-bit HDR10 (BT.2020 / PQ) streaming on Windows (#12), and accurate sRGB BT.709 VUI colorimetry signaling on Linux NVENC and VA-API encoders.
- **Cross-OS Swap Ctrl / Cmd & fullscreen system key lock**: Added an optional Swap Ctrl / Cmd toggle in Advanced & diagnostics for macOS <-> Windows/Linux workflows (#15), plus full system shortcut locking in fullscreen mode with automatic key release on exit.
- **Per-device multi-window coexistence & automatic takeover**: Multiple viewer windows on the same device now coexist cleanly, while connecting from a different device smoothly takes over the active session (#81).
- **In-app release notes & 8-language native copy polish**: macOS and Windows update prompts now show concise release notes before installing, alongside a full localization polish across all 8 non-English languages and updated READMEs.
- **Opus stereo audio & cross-platform trackpad magnify**: Negotiated stereo Opus audio end-to-end, followed Windows default playback device changes automatically, and added pinch-to-zoom magnify gesture handling on Windows and Linux hosts.
- **Signed installer sizes**: macOS `.dmg` `567 KB` (`550 KB` `.tar.xz` OTA), Windows `setup.exe` `542 KB`, Arch Linux `.pkg.tar.zst` `272 KB`.

### Fixes
- **Windows encoding, capture & Remote Unlock reliability**: Switched Windows MFT encoding to async callbacks with bounded teardown (#157), fixed 120 Hz WGC capture cadence and encoder shutdown crashes (#46, #60), added AMD AMF zero-frame hardware fallback and BT.709 SDR transfer, ran clipboard file reads and downloads in the active session user context under Remote Unlock (#65), and improved locked-session and virtual display driver diagnostics (#147, #148).
- **macOS Tailscale, appearance & app polish**: Preserved active Tailscale Serve routes across transient reconnects (#145), added a main menu so Command+Q quits from the Hub window (#168), aligned the macOS app icon padding to standard squircle bounds (#165), fixed light-mode status badge contrast (#143), restored virtual display modes cleanly after all viewers disconnect, and surfaced non-modal feedback for Launch at Login and Remote Unlock failures.
- **Linux VA-API & Tailscale reliability**: Selected 32x32 default HEVC CTU geometry for Intel Gen9 `EncSlice` VA-API (#117), isolated `tailscale status --json` stderr and logged `tailscale serve` errors (#163, #164), and preserved startup headless display ownership across mode changes.
- **Web & mobile viewer fixes**: Added manual Display Match/Restore controls on phone viewers (#128, #129), auto-resumed unexpectedly paused video on iPadOS/iOS (#149), probed H.264 Main levels in viewer offers (#139), fixed dual-stack ICE/DTLS handshakes for Firefox (#146), resolved `169.254.x.x` link-local Direct Network ICE candidates, and fixed Ctrl+Wheel routing, fractional wheel deltas, and disconnect input release.
- **Security hardening across hosts and transport**: Enforced per-boot loopback management capability keys, verified loopback Tailscale proxy peers on macOS and Linux, enforced macOS session route ownership and console-user validation in the privileged input daemon, hardened Windows service install paths, named pipes, WinHTTP redirects, and uninstaller env passing, stripped bidi control characters from uploaded filenames, and hardened TailRTC SDP, DTLS, SRTCP, and SCTP parsing.

## v2.2.0 (2026-12-17)

### Highlights
- **Phone-matched macOS virtual displays**: Create a dedicated macOS virtual display matched to your iPhone or Android screen aspect ratio straight from your phone browser, giving you a macOS desktop monitor fit to your phone.
- **1-click inline display switcher and iPad/mobile Match Screen polish**: Added a flat inline display switcher in the viewer toolbar for 2 to 4 displays (#28), streamlined the Display popover with aligned action controls, and added orientation-aware and standalone PWA stage matching for iPad and mobile viewers (#91, #92).
- **Default Chromium browser support**: Launch the frameless viewer in your default Chromium-based browser (such as Brave, Edge, Vivaldi, Arc, or Helium) across macOS, Windows, and Linux instead of forcing Chrome (#32).
- **Linux update notifications and 1-click terminal upgrade**: Added automatic update checks, a footer update pill, and a 1-click terminal upgrade launcher to the Linux Wayland panel.
- **Weak-network pacing, on-demand viewer locales, and leaner builds**: Improved low-RTT weak-network congestion pacing and playout delay, switched non-English viewer language packs to load on demand with local caching, simplified user-facing error copy across web, macOS, Windows, and Linux, rendered the app icon in the Windows installer header, and trimmed binary overhead across platforms.
- **Signed installer sizes**: macOS `.dmg` `541 KB` (`524 KB` `.tar.xz` OTA), Windows `setup.exe` `512 KB`, Arch Linux `.pkg.tar.zst` `262 KB`.

### Fixes
- **macOS auto-hide Dock reveal**: Preserve exact screen-edge pointer coordinates and deltas so the macOS auto-hide Dock reveals reliably from remote browsers (#39).
- **macOS display wake after unlock**: Keep the macOS user-activity power assertion alive across display wake and active remote sessions so unlocked displays do not immediately turn off again (#107).
- **macOS Tailscale detection and readiness**: Detect the Tailscale binary inside localized macOS application bundles (#82) and report a clear readiness error when Tailscale is running in userspace networking mode (#84).
- **iPad hardware keyboard shortcuts**: Release modifier-chord keys omitted by Apple browsers and restore stage focus so hardware keyboard shortcuts keep working (#88).
- **International keyboards and IME keys**: Sync the Wayland virtual keyboard keymap and active layout group with the Linux host (#73), map Korean Han/Eng (`Lang1` / `HangulMode`) to `VK_HANGUL` on Windows (#93), and map remaining IME, media, context menu, and `IntlHash` key codes across hosts.
- **Web viewer clipboard and foreground watchdog**: Restore the missing decoded-frame helper in the foreground watchdog (#65) and add HTTP and Safari clipboard sync fallbacks in the web viewer.
- **Windows virtual display and Remote Unlock diagnostics**: Detect when the virtual display driver is disabled in status and display creation (#67), report structured Remote Unlock setup failures including unconfigured stopped services (#69), and refresh secure desktop state cleanly after blocking capture reads.
- **Direct Network custom port visibility**: Keep the Direct Network port editor visible while Direct Network is disabled on macOS and Windows so you can configure a custom port before enabling it (#105).
- **Release, packaging, and security hardening**: Remove Arch package UFW hook mutations and pin `esbuild` across release builds (#56), document plain HTTP transport for LAN and VPN Direct Network mode in `SECURITY.md` (#61), and enforce fail-closed macOS Developer ID signing and notarization in release workflows (#62).

## v2.1.0 (2026-12-15)

### Highlights
- **Faster trans-Pacific WAN and Wi-Fi frame pacing**: Aligned Windows and macOS capture cadence with RTT-adaptive playout delay, PeakConstrainedVBR, and congestion pacing for smoother 60 fps browser streaming with zero freezes.
- **Windows Ctrl+Alt+Del (SAS) support**: Added a Ctrl+Alt+Del button in the viewer toolbar backed by the Windows Remote Unlock service (#24, #51).
- **Native file drag-and-drop and Linux Direct Network persistence**: Improved macOS/Windows drop-target handling and native drag injection, plus Linux Direct Network persistence, Wake-on-LAN relay, and XDG Omarchy theme support.
- **Linux system OpenSSL 3 and leaner binaries**: Switched Linux `tailrtc` builds to system OpenSSL 3 with leaner macOS, Windows, and Arch Linux packages.
- **Signed installer sizes**: macOS `.dmg` `540 KB` (`522 KB` `.tar.xz` OTA), Windows `setup.exe` `512 KB`, Arch Linux `.pkg.tar.zst` `258 KB`.

### Fixes
- **macOS self-updater bundle validation**: Resolve symlinks via `realpath` and verify bundle ID and app structure before replacing the installed app (#27), and fix menu bar update click handling (#19).
- **Linux Xwayland startup crash**: Added XKB lock indicator definitions to the Linux virtual keyboard keymap so `fcitx5` and Xwayland no longer crash on host startup (#30).
- **Windows lock screen and display switching**: Respawn the Windows capture thread on secure desktop switches (#33), preserve virtual display refresh rate across mode changes, and keep WebRTC sessions connected during display mode switches (#42).
- **Direct Network adapter ranking**: Prioritize physical LAN interfaces over virtual/host-only adapters on Windows and exclude `198.18.0.0/15` on macOS (#38).
- **Notch-aware Match Screen and display mode sync**: Use usable fullscreen viewport dimensions on notched MacBooks (#40) and prevent stale status refreshes from overwriting applied display modes.
- **Input and wake reliability**: Forward mouse Back/Forward side buttons instead of triggering browser navigation (#25), preserve physical key forwarding with active CJK IMEs (#26), and recover macOS capture cleanly after sleep/wake.
- **Release pipeline hardening**: Pin build tool and action versions and restrict release asset overwrites to drafts (#56).

## v2.0.0 (2026-12-12)

### Highlights
- **Native Linux / Omarchy (Arch Linux & Hyprland) host**: Pure-C11 host packaged as a `~293 KB` Arch `.pkg.tar.zst` with a native Wayland control panel, hardware VA-API (AMD & Intel) and NVENC H.264/HEVC encoding, PipeWire Opus stereo audio, virtual displays, Wayland drag-and-drop and clipboard sync, automatic DPMS display wake and sleep inhibit, Wake-on-LAN (`/api/wake`), and automatic `ufw` `tailscale0` rule setup on package install.
- **Cross-platform file drag-and-drop & clipboard polish**: Seamless file drag-and-drop, file-manager drop targeting, and clipboard sync across macOS, Windows, and Linux.
- **Streaming, TailHTTP & visual polish**: Streaming and latency improvements, TailHTTP static file and bundled web asset optimizations, automatic system and browser language detection across all 9 locales, updated 3D app icons, and mobile touch viewer refinements (one-handed mouse dock hold-and-slide drag, responsive dock scaling, grouped arrow keys, **Maxxing** and **Data Saver** stream modes, and compact WebRTC stats in **Copy for AI** diagnostics).
- **Reliability & updates**: Windows GPU-less VM software capture and H.264 fallback, more reliable automatic Windows Firewall setup across all network profiles, independent per-platform update version tracking, and improved Hub window stability across platforms.

## v1.2.2 (2026-12-10)

### Fixes
- **macOS launch crash fix**: Fixed an Objective-C runtime crash (`SIGABRT`) that could occur when opening or resizing the TailRemote Hub window in `v1.2.1`. Windows binaries are unchanged from the signed `v1.2.1` release.

## v1.2.1 (2026-12-10)

### Highlights
- **Both installers back under 500 KB**: Trimmed binary and packaging overhead across both platforms and added a strict `< 500 KB` CI size gate on every release.
- **Windows hardware encoder sharpness & bitrate control**: Improved NVIDIA NVENC, Intel Quick Sync, and AMD AMF rate control and post-scroll text refinement across 1080p, 1440p, and 4K.
- **High-RTT weak-network recovery**: Improved TailRTC congestion recovery, NACK/RTX pacing, and static-frame refinement on 150-240 ms links.

### Fixes
- **macOS Spaces & Mission Control shortcuts (#14)**: Preserved native CoreGraphics arrow and function key classification flags so `Ctrl+Arrow` switches Spaces and triggers Mission Control reliably from remote browsers.
- **Windows hybrid-GPU Remote Unlock Lock Screen (#16)**: Hardened secure desktop capture with cross-adapter DXGI output fallback and a safe secure-desktop fallback path on hybrid-GPU laptops running in SYSTEM service mode.

## v1.2.0 (2026-12-10)

### Highlights
- **Razor-sharp 1440p60 / 4K60 text clarity & weak-network recovery**: Overhauled TailRTC pacing, congestion recovery, and post-scroll refinement across macOS and Windows. Cuts 1440p60 HEVC full p99 latency by 85% (17.2 ms vs. 113.0 ms), cuts 4K60 HEVC CPU usage by 50%, snaps dense text sharp within half a second of stopping, and keeps high-RTT / lossy links crisp and responsive.
- **Wake-on-LAN & Tailnet relay wake**: Wake sleeping machines on your LAN directly from the macOS/Windows panel, browser viewer, or `tailremote wake` CLI, automatically relaying magic packets through any online peer on the same network.
- **Self-contained Windows `TailOpus` (128 kbps) & `MiniQr`**: Replaced third-party `libopus` and `qrcodegen` with zero-dependency in-tree encoders for cleaner 128 kbps stereo audio and a leaner Windows host.
- **Folder drag-and-drop & instant clipboard transfer**: Drop full folders recursively with independent transfer jobs, live progress queue, and immediate remote clipboard upload.
- **Windows HDR-to-SDR tone-mapping**: Automatically captures Windows HDR desktops in FP16 and tone-maps to BT.709 SDR so colors stay accurate instead of washed out.
- **Chrome-first frameless Connect**: Clicking Connect on macOS or Windows now prioritizes Chrome (`--app` frameless window) for the best WebRTC hardware HEVC experience, falling back cleanly to Edge, Brave, or the system browser.

### Fixes
- **Non-US keyboards & dead keys**: Inject Windows Set-1 hardware scan codes and forward dead keys accurately across international layouts.
- **Windows reliability**: Skip background Tailscale peer discovery in LAN-only mode (#8), fix WGC `FrameArrivedHandler` COM marshaling (#10), accept Tailscale `/subproc` in non-elevated Serve checks (#11), and fix Win10 WGC stalls and cross-GPU readback.
- **Web & mobile viewer**: Click-to-expand top bar, 120s auto-reconnect across host reboots, iPad Safari pinch-zoom and Magic Keyboard cursor fixes, Android Chrome tab-switcher zoom preservation, English-only diagnostic telemetry, and hardened viewer state transitions.
- **macOS virtual displays & viewport scaling**: Retry virtual display activation cleanly and cap ScreenCaptureKit capture size to the viewer's physical display resolution.
- **Release integrity**: Added SLSA build-provenance attestations and pinned all release workflow actions to immutable commit SHAs.

## v1.1.0 (2026-12-08)

### Highlights
- **Both installers under 500 KB**: Offloaded DTLS/SRTP crypto to native OS libraries (`CommonCrypto`/`Security.framework` on macOS, Windows CNG on Windows), trimmed DTLS client code and unused dependencies, bringing both signed installers below 500 KB (macOS notarized `.dmg` 474 KB, Windows EV-signed `setup.exe` 484 KB, `TailRemote.exe` under 1 MB).
- **10-byte binary input protocol**: Replaced JSON on the high-frequency mouse, wheel, and keyboard DataChannel hot path with fixed-size binary frames (-92% payload size).
- **Streamlined zero-JSON CLI**: Removed `--json`, `devices`, and `open` (run `tailremote` with no arguments to open the window). `tailremote status` now expands version, displays, active sessions, and Tailnet peers in one plain-text view, and `tailremote update` upgrades in place.

### Fixes
- **Android Chrome + Retina macOS**: Probe and upgrade HEVC `level-id` so Android Chrome no longer clamps Retina Mac capture down to 922x598.
- **Windows audio**: Auto-reopen WASAPI loopback on `AUDCLNT_E_DEVICE_INVALIDATED` (display wake / resolution switch) and keep web Sound button state in sync.
- **macOS**: Fixed background Tailscale peer refresh flicker in LAN-only Direct Network mode (#8).
- **Windows**: Fixed physical display adapter resolution via CCD on hybrid-GPU laptops (#7).
- **Windows**: Direct-launch the user's default browser via `AssocQueryStringW(ASSOCF_IS_PROTOCOL)` to avoid the Windows 11 "Select an app to open this 'https' link" prompt with Firefox and other non-Chromium browsers.
- **macOS & Windows**: Added a brief grace window on wake / network switch so transient Tailscale blips do not flash disconnect errors.
- **Web**: Stripped dangling `<link rel="modulepreload">` tags from release bundles (eliminating console 404s on load).

## v1.0.2 (2026-12-07)

### Highlights
- **Instant sharp Frame 0 & overhauled congestion control**: 12 Mbps LAN startup with crisp idle keyframes on macOS, 72% lower P95 queue delay, and eliminated 4K semi-idle bitrate starvation.
- **Native image & rich HTML clipboard**: Preserved images and rich HTML across macOS, Windows, and web viewer paste without breaking remote clipboard ownership.
- **One-click "Copy for AI" troubleshooting**: Concise plain-language error cards across macOS, Windows, and web with a sanitized diagnostic bundle referencing `SKILL.md`.

### Fixes
- **macOS & Web**: Fixed >4K Retina codec negotiation so high-DPI displays no longer fall back to 720p.
- **Windows**: Fixed Tailscale Serve 403 errors for non-admin users via Win32 SCM status checks and `net.selfIps`.
- **Windows**: Restored the fullscreen button in Chromium `--app=` standalone windows and replaced raster badges with crisp Direct2D vectors.
- **macOS**: Handled stale `/usr/local/bin/tailscale` wrapper scripts cleanly.

## v1.0.1 (2026-12-07)

### Highlights
- **Lower end-to-end latency**: Decoupled A/V sync, 1 ms Windows capture/pacing, and split hover mouse movement onto an unreliable unordered DataChannel (`PR-SCTP`) to eliminate head-of-line blocking on lossy Wi-Fi.
- **Smarter large-file transfer pacing**: Dynamically throttles HTTP file uploads (`HTTPTransferPacer`) when TailRTC GCC detects congestion during an active desktop session, restoring full speed once clear.
- **Native image & file paste**: Browser `paste` event now handles images (including TIFF) and Finder/Explorer file paste cleanly.

### Fixes
- **Web**: Instant sharp recovery when returning to a backgrounded browser tab or macOS fullscreen Space.
- **macOS**: Fixed bottom-bar updater layout bounce and refreshed `latest.json` before retrying failed updates.

## v1.0.0 (2026-12-06)

### Highlights
- **Custom pure-C WebRTC engine (`TailRTC`)**: Hardware-accelerated HEVC/H.264 video (`VideoToolbox`, NVENC, AMF, QuickSync), Opus audio, congestion control, and data channels with zero `libwebrtc` dependency.
- **Zero-framework native hosts**: Pure AppKit + `Network.framework` (`TailHTTP`) on macOS (signed & notarized `.dmg`), and pure Win32/Direct2D + Winsock2 (`TailHTTP`) on Windows (GlobalSign EV-signed installer).
- **In-session hot display switching & virtual displays**: Native HiDPI virtual displays on headless Macs, 1-click signed virtual display driver on Windows, and seamless display switching without reconnecting.
- **Desktop & touch viewer**: Frameless desktop app window, GPU local cursor and touch dock on phones/tablets, 3-zone drag-and-drop file transfer, and optional Lock Screen / UAC unlock helper.
- **CLI & AI agent ready**: `tailremote` CLI and `SKILL.md`.
