# Alpha Remote의 연결과 권한

Alpha Remote는 Tailscale 계정으로 연결하는 개인용 포크입니다. Android와 iOS에서 원격 화면을 전송하려면 기기 소유자가 공유용 Tailscale 노드를 별도로 등록하고 화면 공유를 시작합니다. 휴대기기의 공유 주소로 접속할 때는 같은 계정임을 확인하고 비밀번호로 인증합니다. Android에서 조작하려면 기기에서 직접 터치 접근성을 켜고 고속 공유의 터치 허용이나 항상 대기 사용에 동의해야 합니다. iOS 호스트는 보기 전용입니다.

로그인 유효기간은 선택한 5분·15분·1시간·4시간·12시간입니다. 앱 메모리 이외의 공간에 접속 비밀번호나 로그인 세션을 보관하지 않습니다. 장시간 중지된 미디어 연결은 복귀할 때 새로 맺을 수 있습니다. 거부된 시스템 권한은 호스트 앱에서 다시 요청하며, 설치 시 macOS의 기존 서명을 비교합니다. 자동으로 권한을 부여하지 않습니다.

## Android의 선택 사항

항상 대기는 기본으로 꺼져 있습니다. Android 11 이상에서 별도 접근성 서비스 **Alpha Remote · 대기 화면과 창 구분**을 허용하고 기기 소유자가 앱에서 항상 대기를 켜야 합니다. 앱을 내려놓거나 시스템이 서비스를 다시 연결해도 소유자가 켠 대기 설정이 유지됩니다. 원격에서 대기를 켜거나 권한을 허용하는 명령은 제공하지 않습니다. 상단 알림 또는 앱의 **항상 대기 끄기**로 해제할 수 있습니다.

기기 목록과 고속 공유 준비는 항상 대기를 켜지 않습니다. 고정 비밀번호 검증 정보는 Android Keystore로 보호합니다. 같은 소유자의 Tailscale 연결과 비밀번호 인증, 영상 연결이 모두 확인돼야 대기 화면을 가져옵니다. 알림이나 다른 앱의 내용이 상대방에게 보일 수 있습니다. 앱은 전송한 화면을 저장하지 않습니다. 화면 꺼짐과 잠금으로 대기를 일시 중지하면 기존 접속은 종료되고 새 비밀번호 인증이 필요합니다. 시스템 화면 잠금을 원격으로 해제하지 않습니다.

창 구분을 위한 Android 권한에는 창 콘텐츠 검색 기능이 포함됩니다. 구현은 창의 번호·종류·범위·포커스와 겹친 순서만 비교합니다. 접근성 노드 트리, 창 제목, 텍스트, 입력값은 가져오지 않습니다. 기존 터치 서비스의 창 내용 읽기 권한은 꺼져 있습니다. 고속 공유는 기존처럼 MediaProjection을 사용합니다.

다음은 원본의 별도 기록입니다. 버전, 설치 위치, 시간 제한, 플랫폼, 업데이트와 신고 경로는 원본에 관한 설명입니다.

## 원본 CokacRemote의 보안 정책

## Security Model

CokacRemote is designed around peer-to-peer, end-to-end encrypted remote access:

- **Tailscale mode (default)**: All signaling and media run directly over your private Tailscale WireGuard tailnet via Tailscale Serve HTTPS (`7443`) and WebRTC DTLS/SRTP, with no third-party relay servers and no CokacRemote account.
- **Nothing listens on any other network**: the web and control service listens on the loopback address only and is reached through Tailscale Serve, whose requests are checked to come from the Tailscale process. The media socket of each session is tied to the Tailscale network interface (`IP_BOUND_IF`), so macOS does not deliver to it anything that arrives on Wi-Fi, Ethernet or another VPN, and packets whose source is not a Tailscale address are dropped as well. If the socket cannot be tied to that interface, the session is refused rather than opened on all interfaces. Requests arriving through Tailscale Funnel are refused.
- **Remote password**: Every remote connection must enter a host password before it can view the screen, send input, use the clipboard, or transfer files. Set it on the host from the footer of the CokacRemote hub window, from the menu bar, or with `cokacremote password`; until one is set, remote access is refused.
  - The host stores only a salted Argon2id verifier (64 MiB, 3 passes). The Android app encrypts it with a device-local Android Keystore key and keeps it outside backups. The iOS app uses a device-only, unlocked Keychain item. A temporary mobile password does not replace the saved verifier. Stopping mobile sharing discards all login sessions. Changing or deleting the persistent setting is available when sharing is off. The native mobile forms require at least eight characters and at most 1024 bytes of UTF-8.
  - A successful login issues a random 256-bit session token that lives only in the page's memory, is bound to the caller's tailnet address, expires after 2 minutes without contact or 12 hours in total, and is revoked on logout. Reloading the page or opening another tab asks for the password again.
  - Changing the password closes every remote session. Five wrong passwords from one address start an increasing wait (up to 64 seconds); 25 across all addresses apply the wait to everyone.
  - Without a password, tailnet peers can still read `GET /api/device` (device name, type, LAN interface addresses used for Wake-on-LAN) use `/api/control-state` (which only reports or ends the caller's own sessions), and `POST /api/wake` (which makes this host send a Wake-on-LAN packet on its own LAN). Other CokacRemote hosts need these for peer discovery, reverse control, and relayed wake. The static web UI files are also served without a password.
  - **Direct Mode is disabled**, because it would carry the password over plain HTTP. The description below applies to upstream TailRemote builds only.
- **Direct Mode (LAN / VPN)**: Serves the web UI, authentication, and signaling over plain HTTP (no built-in TLS) using a host-generated access token, per-IP rate limiting, and `HttpOnly`/`SameSite` session cookies, with WebRTC DTLS/SRTP for media and data. Because HTTP authentication and WebRTC signaling are unencrypted, an active or passive attacker on an untrusted LAN can intercept the access token or session cookie, or perform a man-in-the-middle attack on signaling SDP (including DTLS fingerprints). Use Direct Mode only on a trusted private LAN or inside an encrypted VPN/mesh tunnel, and never expose the Direct Mode port to the public internet or untrusted networks.
- **Nothing runs as root**: the host is an ordinary app of the logged-in user. Versions up to 1.4.8 could install a root daemon (Remote Unlock) and a root copy of the host for the login window; this version removes both when it starts, and says so if it could not. Their old log, if any, stays in `/Library/Logs/CokacRemote` (delete it with `sudo rm -r /Library/Logs/CokacRemote`).

## Access Log (macOS)

The macOS host keeps a record of who reached it and when, so that sign-in attempts you did not make are visible. Read it with `cokacremote log [N]`, in Console.app under Log Reports, or directly at `~/Library/Logs/CokacRemote/access.log`.

- **Recorded**: the host starting; each sign-in that worked (`login-ok`) or failed (`login-failed`); attempts refused while too many wrong passwords are being counted (`login-blocked`) or because no password is set (`login-refused`); sign-outs; password changes; connections that passed the password check but could not be started (`session-failed`, with the reason); and each remote session starting and ending, with its length and, when it was closed because the sign-in ended, the reason. Each line has the local time and the other device's tailnet address, and for sessions its Tailscale name.
- **Never recorded**: passwords (right or wrong), session tokens, anything shown on the screen or typed, clipboard contents, and file names.
- **Storage**: a text file readable only by your user (`0600`, in a `0700` folder). Nothing in it is ever deleted: when the file reaches about 1 MB it is set aside in the same folder under a name that carries the time (`access.log.20261220-213005-123`) and a new one is started. The files set aside stay until you remove them yourself, and `cokacremote log` reads back through them. Nothing is sent anywhere.
- **Repeated attempts are counted, not listed**: a sign-in attempt that fails or is refused can be made without limit by any device on the tailnet, so only the first from an address is written at once; while they continue, one line a minute gives their number (`login-blocked peer=... repeated=412 within=60s`). Otherwise such attempts could make the log grow without limit. Sign-ins that worked, sign-outs and sessions are always written one by one.
- **Limits**: someone with access to your user account on the host can read, edit or delete the file, so it is evidence against remote intruders, not against a compromised host. Requests that never try to sign in, such as a peer listing this device, are not recorded.

## Platform Coverage

CokacRemote is a macOS host only, and everything above describes that host. The Windows and Linux hosts of upstream TailRemote are not part of this project; their sources were removed in 1.3.0.

## Releases, Updates & Privacy

- CokacRemote has no update feed: the host never contacts an update server. Builds are published as GitHub releases of `https://github.com/kstost/cokactail`, signed with a Developer ID certificate and notarized by Apple, with SHA-256 checksums in `SHA256SUMS.txt` and the git tag they were built from.
- CokacRemote collects zero telemetry, analytics, or user data. All video, audio, and input stays peer-to-peer on your own network.

## Reporting a Vulnerability

Please do not report security vulnerabilities through public issues. Use **[GitHub Private Vulnerability Reporting](https://github.com/kstost/cokactail/security/advisories/new)** on this repository, and include a clear description, the impact, and steps to reproduce. Do not attach memory dumps to public issues; they can contain clipboard contents or session data.

If the problem also exists in upstream TailRemote, please report it there as well: `https://github.com/LewisOrton/tailremote/security`.

## Security Acknowledgments (upstream TailRemote)

Thanks to the following community members for responsibly reporting security improvements:

- **v2.3.0**: @ATTILA-KRB, @BenjaminJornet, @gavinmcfall, @imateusdev, @Laertees, @Liam-G, @sancri430-dev, @stilwellj1983, @sudoBrandino
