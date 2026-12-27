"""Build and verify synthetic X11 video on isolated Xvfb displays."""
import argparse
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import tempfile

LINUX = Path(__file__).resolve().parents[2] / 'linux'
MODES = [(1400, 876, 60), (1920, 1080, 60), (2800, 1752, 60), (3440, 1440, 120)]


def compile_test(out):
    libraries = subprocess.check_output([
        'pkg-config', '--cflags', '--libs', 'x11', 'xtst', 'libportal',
        'gtk+-3.0', 'gstreamer-app-1.0', 'gstreamer-video-1.0', 'x264',
        'libswscale', 'libavutil'], text=True)
    subprocess.run([
        'cc', '-std=gnu11', '-O2', '-Wall', '-Wextra', '-Werror',
        '-DALPHA_DESKTOP_ENABLED=1', '-Iinclude', '-Isrc',
        'tests/test_display_stream.c', 'src/desktop/alpha_desktop.c',
        'src/encoder/tr_software.c', *shlex.split(libraries), '-lm', '-lpthread',
        '-o', str(out)], cwd=LINUX, check=True)


def measure(binary, width, height, fps, env):
    with tempfile.TemporaryDirectory() as workspace:
        stats = subprocess.check_output([
            'xvfb-run', '-a', '-s', f'-screen 0 {width}x{height}x24 -nolisten tcp',
            str(binary), str(width), str(height), str(fps)],
            cwd=workspace, env=env, timeout=35, text=True)
        fields = {k: float(v) if '.' in v else int(v)
                  for k, v in re.findall(r'(\w+)=([0-9.]+)', stats)}
        stream = Path(workspace) / 'synthetic.h264'
        decoded = subprocess.check_output([
            'ffmpeg', '-nostdin', '-v', 'error', '-xerror', '-f', 'h264',
            '-r', str(fps), '-i', str(stream), '-an', '-filter:v', 'scale=80:48,format=gray',
            '-enc_time_base', f'1:{fps}', '-fps_mode', 'passthrough',
            '-f', 'rawvideo', 'pipe:1'], timeout=60)
        step = 80 * 48
        unique = len({decoded[i:i+step] for i in range(0, len(decoded), step)})
        if len(decoded) != fields['frames'] * step or unique <= 15 or fields['failures']:
            raise RuntimeError('Incomplete frame decode or no movement')
        return dict(fields, decoded=len(decoded)//step, different_images=unique,
                    bytes=stream.stat().st_size)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repeat', type=int, default=1)
    args = parser.parse_args()
    env = {k: v for k, v in os.environ.items()
           if k not in ('DISPLAY', 'WAYLAND_DISPLAY', 'XAUTHORITY')}
    env['ALPHA_TEST_ISOLATED'] = 'yes'
    with tempfile.TemporaryDirectory() as build:
        binary = Path(build) / 'stream-check'
        compile_test(binary)
        for _ in range(args.repeat):
            for mode in MODES:
                print(json.dumps(measure(binary, *mode, env)), flush=True)


if __name__ == '__main__':
    main()
