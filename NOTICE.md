# Notice

## Alpha Remote 1.6.2 for Android, 30 December 2026

The host now takes the system gesture insets into account and rechecks the original focused popup and its title strip after a resize. No new permission or change in enrollment is required.

## Alpha Remote 1.6.1 for Android, 30 December 2026

Adds explicit move and resize controls for the currently focused popup on compatible Android devices. Window geometry stays on the host. The authenticated viewer sends a relative change only. Existing permissions and standby enrollment are unchanged.

## Alpha Remote 1.6.0 for Android, 30 December 2026

Adds an opt-in, low-rate standby mode for Android 11 and later with a separate owner-enabled accessibility service, notification controls, authenticated video and session revocation on lock. The existing high-frame-rate MediaProjection mode keeps its system consent flow. The optional service uses window geometry to distinguish a popup caption from a change of foreground app.

## Alpha Remote 1.5.3 for Android, 29 December 2026

An active, user-approved projection detaches its encoder surface while no authorized viewer is connected. Opening the host panel again can prepare HTTPS on a previously configured host. It does not itself start screen capture or remote input.

## Alpha Remote 1.5.2 for Android, 29 December 2026

Direct and precision touch can send a stationary press before a drag. The Android host acknowledges the initial contact on the authenticated input channel. Both sides keep the existing controls for disconnects, foreground changes and restricted windows.

## Alpha Remote 1.5.1 for Android, 29 December 2026

The Android host now combines small drag updates at the same screen pixel. A stationary final release still ends the gesture.

## Alpha Remote 1.5.0 for Android, 29 December 2026

Interactive Android sharing uses continued accessibility strokes for live dragging. The touch viewer includes local magnification, a precise tap action and notices for restricted or interrupted input. These changes use the existing per-session control consent and do not request window contents.

## Alpha Remote 1.4.1 for Android and iOS, 29 December 2026

Mobile hosts send the negotiated RTP playout-delay extension, adapting the maximum delay to receiver-reported video jitter and packet loss. Receivers that omit the extension keep their normal playback path.

## Alpha Remote 1.4.0 for Android and iOS, 29 December 2026

Mobile hosts can keep a device-local password verifier using Android Keystore or the iOS Keychain. Viewer sessions and temporary passwords remain transient. The mobile sender timestamps each H.264 access unit at emission and distinguishes video acknowledgement from refresh requests. Android-host playback adapts its queue to current network conditions.

## Alpha Remote 1.3.11 for Android, 29 December 2026

The Android host keeps the current eligible window through repeated focus events and rejects stale presses on actual window changes. Only window-state notifications are requested. Protected screens remain blocked and no window contents are read.

## Alpha Remote 1.3.10 for Android, 29 December 2026

The Android host refreshes the existing virtual display surface when the connected viewer needs a keyframe and the display is idle. The original user consent and capture lifetime are preserved. No previous frame is stored for replay.

## Alpha Remote 1.3.9 for Android, 29 December 2026

A single remote tap outside a focused, floating Alpha Remote sharing window can move the sharing task to the back. The tap is consumed. No new permissions or window-content access are required.

## Alpha Remote 1.3.8, 29 December 2026

The client distinguishes physical devices, app registrations and locally hidden entries. Active mobile hosts can provide the same owner's matching Tailscale VPN node ID as a display hint. The native lists retain the verified sharing origin and display setup guidance. Desktop password prompts and support links now use the fork's name.

## Alpha Remote 1.3.7, 28 December 2026

The native device lists retain visible, same-owner Tailscale registrations and distinguish verified remote control, view-only sessions and unavailable devices. Mobile apps reuse their embedded Tailscale registration for a local status query independent of capture and certificate issuance. Favorites and recent selections are stored on the viewer.

## Alpha Remote 1.3.6, 28 December 2026

Android clears the remote touch choice after each screen sharing request and after notification denial. Windows keeps the user session check separate from the file and stream checks. Regression tests cover WebView reloads, keyboard layouts, and Unicode file transfers.

## Alpha Remote 1.3.5, 27 December 2026

The connection list and login UI distinguish the device operating the viewer from the host sharing its screen. Mobile hosts publish a display name, device kind and existing permission mode through their private, same-owner device endpoint. The change does not rename Tailscale nodes. Android adds local aliases and a sharing indicator on the device list. Apple, Windows and Linux clients display connection direction and role.

## Alpha Remote 1.3.4 for Android and iOS, 27 December 2026

The mobile host uses the embedded node's Tailscale certificate provider and Go's TLS listener over the node's private network. It validates the device name and trust chain before screen sharing. The test fixture also runs on Android ARM64.

## Alpha Remote 1.3.3 for Android, 27 December 2026

Check the Tailscale HTTPS certificate before requesting screen projection. Only a fixed status category is shown on failure. No certificate material or challenge values are displayed.

## Alpha Remote 1.3.2 for Windows, 27 December 2026

The MinGW build embeds the supplied Common Controls manifest for Windows startup. Windows tests use an isolated fixture with no live keyboard or screen capture.

## Alpha Remote 1.3.2 for Android, 27 December 2026

Mobile hosting uses Tailscale’s Android interface support and the app’s private state directory. Users can retry sharing setup after an error without leaving the screen.

## Alpha Remote 1.3.1, 27 December 2026

Mac build 6 monitors keyboard mapping helper completion before launch to prevent a race when the viewer closes. It also avoids starting another remap during pending restoration.

The viewer separates local fitting and cropping from physical monitor changes, adds explicit confirmation for monitor adjustments, and keeps the Apple signing identity compatible across local updates. Extra tests cover Android lifecycle events and H.264 playback from the mobile host.

## Alpha Remote 1.3, 27 December 2026

This build adds a standalone Tailscale and WebRTC mobile sharing engine, owner-initiated screen sharing on Android and iOS, optional Android touch control, native Apple and Windows viewers, additional Linux desktop backends, window-specific display choices and time-limited, in-memory login sessions. The application identity, packaging and user interface differ from both upstream projects.

## Alpha Remote, 27 December 2026

This independent AGPL-3.0 fork combines the CokacRemote macOS host (c3b677f) and CokacRemote Viewer (2adb4be) by Seungtae Kim, plus the Windows and Linux hosts from the cokacremote-v1.1.0 tag. Changes include independent app identities, integrated viewer launch, an Android client, per-platform shortcuts, foreground device discovery, cross-build support and local test fixtures. No endorsement by upstream is implied. Source is offered via the bundled source.zip and the Android export button. Earlier notices follow.

## Cokac Mobile modifications, 26 December 2026

This local fork is based on kstost/cokactail c3b677f (CokacRemote 1.4.10).
It adds a resizable Android viewer, alternate remote shortcuts, a local practice
screen, WebKit playback handling and tests. The mobile WebKit SDP adjustment
in web/codec.js adapts StreamMonitor.swift from kstost/cokactail-viewer
2adb4be under AGPL-3.0. The Mac host, WebRTC transport and the separate Mac
viewer's physical key routing retain their original roles.

This build offers its exact source archive at /source.zip on the host and
through the Android start screen. The repository references below describe
the upstream projects.

## Origin

CokacRemote is a modified version of **TailRemote**
(<https://github.com/LewisOrton/tailremote>), created by Lewis Orton and the
TailRemote contributors and released under the GNU Affero General Public License,
version 3. The complete upstream commit history, with its authorship, is preserved
in this repository's version control history. The fork was taken from upstream
commit `fcf3144` (TailRemote v2.3.1).

    TailRemote      Copyright (C) Lewis Orton and TailRemote Contributors
    CokacRemote     Copyright (C) 2026 CokacRemote Contributors (modifications)

CokacRemote is not the official TailRemote, and is not affiliated with or endorsed
by its author. "TailRemote" is used here only to state where this work comes from.
TailRTC, TailHTTP and TailOpus are the names of upstream components that this fork
still contains.

## Modifications

This work was modified from TailRemote starting on **19 December 2026**. In summary:

- A remote password is required before any remote screen, input, clipboard or file
  access (`shared/auth/`, the three hosts, and the web viewer).
- Direct Network (LAN / VPN) mode is disabled and its tab is hidden.
- Automatic updates are disabled; the hosts contact no update server.
- Locale packs are served by the host instead of a content delivery network.
- The program was renamed (name, command, identifiers, icon) and its links point at
  this repository.
- Upstream's marketing pages, translated READMEs, artwork, funding file and
  issue/pull-request automation were removed.

The exact changes are the commits after `fcf3144` in this repository, and are
summarized in [CHANGELOG.md](CHANGELOG.md).

The modified program is a macOS host only. The Windows and Linux hosts of the
original program were removed from this repository in version 1.3.0.

## License

This program is free software: you can redistribute it and/or modify it under the
terms of the GNU Affero General Public License as published by the Free Software
Foundation, version 3 of the License.

This program is distributed in the hope that it will be useful, but WITHOUT ANY
WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
PARTICULAR PURPOSE. See the GNU Affero General Public License for more details.

The full license text is in [LICENSE](LICENSE). Notices for third-party code are in
[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

## Source code

The base version came from:
<https://github.com/kstost/cokactail>.

The optional macOS viewer app, CokacRemote Viewer, is a separate program with its
own repository and the same license: <https://github.com/kstost/cokactail-viewer>.

Section 13 of the license applies to this program: if you run a modified version
and let others interact with it over a network, you must offer those users the
corresponding source of your version. The connection screen of the web viewer
carries a "Source code" link for that purpose (`web/index.html`). The archive is built by scripts/source-archive.py.
