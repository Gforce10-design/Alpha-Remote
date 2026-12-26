"""Run on a dedicated booted iOS simulator. Uses a local TailRTC test peer and synthetic H.264."""
import argparse
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from mimetypes import guess_type
from pathlib import Path
import re
import subprocess
import tempfile
import threading
import time
from urllib.parse import urlsplit

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RTC = ROOT / 'tailrtc'
PROBE = b"""
<script>
document.addEventListener('DOMContentLoaded', () => {
  const video = document.getElementById('screen');
  const start = performance.now();
  let sent = false, first = 0, frames = 0;
  function check(now, metadata) {
    if (!first) { first = now; frames = metadata.presentedFrames; }
    const n = metadata.presentedFrames - frames;
    if (n >= 12 && !sent && document.getElementById('connection').hidden) {
      document.getElementById('remoteKeysButton').click();
      const action = document.querySelector('[data-alias="4"]');
      if (action) { action.click(); sent = true; }
    }
    if (n >= 60 && sent && now - first >= 2500) {
      document.getElementById('remoteKeysButton').click();
      fetch('/complete/' + n + '/' + Math.round(now-first));
    } else if (now - start < 14000) video.requestVideoFrameCallback(check);
  }
  video.requestVideoFrameCallback(check);
});
</script>
"""


def compile_fixture(tmp):
    def run(*args):
        subprocess.run(args, check=True, stdout=subprocess.DEVNULL)

    lib = RTC / '.deps/mbedtls-min'
    run('cmake', '-S', RTC, '-B', tmp / 'build', '-DTAILRTC_BUILD_TESTS=OFF',
        '-DCMAKE_BUILD_TYPE=Release')
    run('cmake', '--build', tmp / 'build', '--parallel', '4')
    run('cc', '-I', RTC / 'include', HERE / 'mobile-tailrtc.c', tmp / 'build/libtailrtc.a',
        *(lib / 'lib' / f'libmbed{name}.a' for name in ('tls', 'x509', 'crypto')),
        '-framework', 'Security', '-framework', 'CoreFoundation', '-o', tmp / 'sender')
    run('ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', 'color=teal:s=960x540:r=60',
        '-frames:v', '1', '-c:v', 'libx264', '-profile:v', 'baseline', '-tune', 'zerolatency',
        '-g', '1', '-f', 'h264', tmp / 'frame.h264')


def exercise(tmp, device, web, screenshot):
    result = {}
    matched = threading.Event()
    senders = []

    class Fixture(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def reply(self, data, mime='application/json', status=200):
            self.send_response(status)
            self.send_header('content-type', mime)
            self.send_header('content-length', str(len(data)))
            self.send_header('cache-control', 'no-store')
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            path = urlsplit(self.path).path
            if self.headers.get('Host') != authority:
                return self.reply(b'{}', status=403)
            if path == '/':
                html = (web / 'index.html').read_bytes().replace(b'</head>', PROBE + b'</head>')
                return self.reply(html, 'text/html; charset=utf-8')
            if path == '/api/status':
                display = dict(id='main', name='Display', width=960, height=540, pixelWidth=960,
                               pixelHeight=540, refreshRate=60, primary=True)
                return self.reply(json.dumps(dict(platform='macos', name='Local test', accessibility=True,
                    screenRecording=True, codecs=['H264'], displays=[display])).encode())
            done = re.fullmatch(r'/complete/(\d+)/(\d+)', path)
            if done:
                result.update(frames=int(done[1]), elapsedMs=int(done[2]))
                return self.reply(b'{}')
            if re.fullmatch(r'/(?:i18n/)?[a-zA-Z0-9.-]+\.(js|css|png|svg|webmanifest|json)', path):
                file = web / path[1:]
                if file.is_file():
                    return self.reply(file.read_bytes(), guess_type(path)[0] or 'application/octet-stream')
            return self.reply(b'{}', status=404)

        def do_POST(self):
            if (self.path != '/api/offer' or self.headers.get('Origin') != 'http://' + authority
                    or self.headers.get('Host') != authority or senders):
                return self.reply(b'{}', status=403)
            data = json.loads(self.rfile.read(min(int(self.headers['content-length']), 131072)))
            sender = subprocess.Popen([tmp / 'sender', tmp / 'frame.h264'],
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE)
            senders.append(sender)
            sender.stdin.write(data['sdp'].encode())
            sender.stdin.close()
            answer = bytearray()
            for line in sender.stdout:
                if line == b'END\n':
                    break
                answer.extend(line)
            self.reply(json.dumps(dict(sdp=answer.decode(), sessionID='local-test')).encode())
            if sender.stdout.readline() == b'MATCH\n':
                matched.set()

    with ThreadingHTTPServer(('127.0.0.1', 0), Fixture) as server:
        authority = '127.0.0.1:' + str(server.server_port)
        server.timeout = 0.25
        try:
            subprocess.run(['xcrun', 'simctl', 'openurl', device, 'http://' + authority + '/'], check=True)
            end = time.monotonic() + 22
            while time.monotonic() < end and not (matched.is_set() and result):
                server.handle_request()
            if screenshot:
                subprocess.run(['xcrun', 'simctl', 'io', device, 'screenshot', screenshot], check=True)
            if not matched.is_set() or not result:
                raise RuntimeError(f'video={result} input={matched.is_set()}')
            print(json.dumps(dict(**result, captureChord='PASS', offers=len(senders))))
        finally:
            for sender in senders:
                if sender.poll() is None:
                    sender.terminate()
                sender.wait()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('device', help='UDID of a disposable, booted iOS simulator')
    parser.add_argument('--web', type=Path, default=ROOT / 'web')
    parser.add_argument('--screenshot', type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        compile_fixture(Path(tmp))
        exercise(Path(tmp), args.device, args.web, args.screenshot)
