"""Independently decode the synthetic Android test fixture. No captured screen is used."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def verify(path):
    frames, keyframes = [], []
    with path.open("rb") as stream:
        require(stream.read(15) == b"ALPHA-TEST-AVC1", "expected an AndroidVideoFixture file")
        require(path.stat().st_size < 32 << 20, "unexpected file size")
        for i in range(90):
            header = stream.read(5)
            require(len(header) == 5 and header[4] in (0, 1), "invalid sample header")
            size, sync = struct.unpack(">I?", header)
            require(5 <= size <= 4 << 20, "invalid sample size")
            sample = stream.read(size)
            require(len(sample) == size, "truncated sample")
            frames.append(sample)
            if sync:
                keyframes.append(i)
        require(stream.read(1) == b"", "unexpected trailing sample")
    require(keyframes and keyframes[0] == 0, "missing initial keyframe")
    require(any(26 <= i <= 36 for i in keyframes), "no sync frame near the request")
    data = b"".join(frames)

    def decode(tool, *args):
        return subprocess.run([tool, "-v", "error", "-f", "h264", "-i", "pipe:0", *args],
                              input=data, stdout=subprocess.PIPE, timeout=35, check=True).stdout

    fmt = "stream=profile,codec_name,width,height,nb_read_frames,pix_fmt,level,has_b_frames"
    info = json.loads(decode("ffprobe", "-count_frames", "-show_entries", fmt, "-of", "json"))["streams"][0]
    require((info["width"], info["height"], info["has_b_frames"], int(info["nb_read_frames"])) ==
            (1920, 1200, 0, 90), "unexpected format or decoded frame count")
    pixels = decode("ffmpeg", "-vf", "crop=1920:2:0:600", "-pix_fmt", "rgb24", "-f", "rawvideo", "pipe:1")
    require(len(pixels) == 1920 * 2 * 3 * 90, "missing decoded frames")
    left = []
    for i in range(90):
        row = pixels[i * 2 * 1920 * 3:(i * 2 + 1) * 1920 * 3]
        require(row[0] < 90 and row[2] >= 50, "missing blue field")
        edges = [j for j, (r, g, b) in enumerate(struct.iter_unpack("BBB", row))
                 if r > 170 and g > 120 and b < 145]
        require(252 <= len(edges) <= 260 and abs(edges[0] - (64 + 17 * i)) <= 2, f"unexpected marker at frame {i}")
        left.append(edges[0])
    require(sorted(left) == left and len(set(left)) == 90, "frozen or reordered frames")
    return {"source": "synthetic moving rectangle, private EGL surface", "requestedSyncAtFrame": 30,
            "keyFrameIndices": keyframes, "stream": info, "decodedFrames": 90, "motion": "left to right",
            "distinctColumnsOf1920": len(set(left)), "sha256OfFixture": hashlib.sha256(path.read_bytes()).hexdigest()}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", type=Path)
    print(json.dumps(verify(parser.parse_args().file), indent=2))
