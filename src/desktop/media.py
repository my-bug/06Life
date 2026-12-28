"""SPDX-License-Identifier: Apache-2.0
Deterministic, synthetic AVC pictures and quiet PCM; no phone content is captured.
"""
from pathlib import Path
import hashlib
import json
import math
import re
import struct
import subprocess
import tempfile

SIZES = ((1280, 720), (960, 540), (1920, 1080), (1920, 720))
TICKS = 8
WIDE_SIZES = ((1280, 480), (960, 360), (1920, 720))

def ticks_for(fps):
    return 60 if fps == 60 else TICKS

FONT = dict(zip('0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-:/ .', [
 '01110/10001/10011/10101/11001/10001/01110', '00100/01100/00100/00100/00100/00100/01110',
 '01110/10001/00001/00010/00100/01000/11111', '11110/00001/00001/01110/00001/00001/11110',
 '00010/00110/01010/10010/11111/00010/00010', '11111/10000/10000/11110/00001/00001/11110',
 '01110/10000/10000/11110/10001/10001/01110', '11111/00001/00010/00100/01000/01000/01000',
 '01110/10001/10001/01110/10001/10001/01110', '01110/10001/10001/01111/00001/00001/01110',
 '01110/10001/10001/11111/10001/10001/10001', '11110/10001/10001/11110/10001/10001/11110',
 '01111/10000/10000/10000/10000/10000/01111', '11110/10001/10001/10001/10001/10001/11110',
 '11111/10000/10000/11110/10000/10000/11111', '11111/10000/10000/11110/10000/10000/10000',
 '01111/10000/10000/10111/10001/10001/01111', '10001/10001/10001/11111/10001/10001/10001',
 '01110/00100/00100/00100/00100/00100/01110', '00001/00001/00001/00001/10001/10001/01110',
 '10001/10010/10100/11000/10100/10010/10001', '10000/10000/10000/10000/10000/10000/11111',
 '10001/11011/10101/10101/10001/10001/10001', '10001/11001/10101/10011/10001/10001/10001',
 '01110/10001/10001/10001/10001/10001/01110', '11110/10001/10001/11110/10000/10000/10000',
 '01110/10001/10001/10001/10101/10010/01101', '11110/10001/10001/11110/10100/10010/10001',
 '01111/10000/10000/01110/00001/00001/11110', '11111/00100/00100/00100/00100/00100/00100',
 '10001/10001/10001/10001/10001/10001/01110', '10001/10001/10001/10001/10001/01010/00100',
 '10001/10001/10001/10101/10101/10101/01010', '10001/10001/01010/00100/01010/10001/10001',
 '10001/10001/01010/00100/00100/00100/00100', '11111/00001/00010/00100/01000/10000/11111',
 '00000/00000/00000/11111/00000/00000/00000', '00000/00100/00100/00000/00100/00100/00000',
 '00001/00010/00010/00100/01000/01000/10000', '00000/00000/00000/00000/00000/00000/00000',
 '00000/00000/00000/00000/00000/00100/00100',
]))


def tile_bounds(width, height):
    return [(int(width * x / 640), int(height * y / 360),
             int(width * (x + 280) / 640), int(height * (y + 90) / 360))
            for x, y in ((30, 100), (330, 100), (30, 205), (330, 205))]


def hit_tile(width, height, x, y):
    for index, (left, top, right, bottom) in enumerate(tile_bounds(width, height), 1):
        if left <= x < right and top <= y < bottom:
            return index
    return 0


def picture(width, height, selected, tick, fps=30):
    """Draw at 640x360, then nearest-neighbour scale with the encoder."""
    w, h = 640, 360
    buf = bytearray(bytes((15, 23, 40)) * (w * h))

    def rect(x, y, rw, rh, color):
        row = bytes(color) * rw
        for py in range(y, y + rh):
            start = (py * w + x) * 3
            buf[start:start + len(row)] = row

    def label(text, x, y, size=2, color=(224, 234, 246)):
        for char in text:
            for py, line in enumerate(FONT[char].split('/')):
                for px, value in enumerate(line):
                    if value == '1':
                        rect(x + px * size, y + py * size, size, size, color)
            x += 6 * size

    label('06LIFE PC TEST', 30, 22, 3)
    label('SIMULATED SOURCE / TAP A TILE', 30, 58)
    for index, (x, y, right, bottom) in enumerate(tile_bounds(w, h), 1):
        active = index == selected
        rect(x, y, right - x, bottom - y, (67, 223, 177) if active else (39, 57, 82))
        label(str(index), x + 18, y + 21, 6, (15, 23, 40) if active else (224, 234, 246))
        label('RECEIVED' if active else 'TOUCH', x + 72, y + 36, 3,
              (15, 23, 40) if active else (158, 180, 204))
    label(f'{width}X{height} {fps}FPS', 30, 316)
    if fps == 60:
        rect(326, 314, 300, 18, (39, 57, 82))
        rect(326 + tick * 4, 314, 24, 18, (67, 223, 177))
    else:
        for step in range(TICKS):
            rect(326 + step * 36, 314, 28, 18, (67, 223, 177) if step == tick else (39, 57, 82))
    return bytes(buf)


def nals(data):
    starts = list(re.finditer(b'\x00\x00(?:\x00)?\x01', data))
    for i, match in enumerate(starts):
        end = starts[i + 1].start() if i + 1 < len(starts) else len(data)
        if match.end() >= end:
            raise ValueError('Empty AVC NAL')
        yield match.start(), data[match.end()] & 31


def access_units(data):
    cuts = [start for start, kind in nals(data) if kind == 9]
    if not cuts or cuts[0] != 0:
        raise ValueError('AVC fixture must start with an access-unit delimiter')
    units = [data[a:b] for a, b in zip(cuts, cuts[1:] + [len(data)])]
    for unit in units:
        kinds = {kind for _, kind in nals(unit)}
        if not {5, 7, 8, 9}.issubset(kinds) or len(unit) > 4 * 1024 * 1024:
            raise ValueError('Each fixture picture must contain SPS, PPS and an IDR')
    return units


def verify_encoder(path, root):
    path = Path(path).resolve()
    expected = json.loads((root / 'tooling/media.lock.json').read_text())
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    if digest != expected['sha256']:
        raise ValueError('FFmpeg 与 tooling/media.lock.json 不一致；请审核版本和来源后更新工具锁。')
    version = subprocess.run([str(path), '-version'], capture_output=True, text=True,
                             check=True, timeout=10).stdout.splitlines()[0]
    if not version.startswith('ffmpeg version ' + expected['version'] + ' '):
        raise ValueError('FFmpeg version mismatch')
    return path, digest


def prepare(root, ffmpeg, fps=30, wide=False):
    ffmpeg, digest = verify_encoder(ffmpeg, root)
    out = root / 'build/desktop-media' / str(fps)
    out.mkdir(parents=True, exist_ok=True)
    fingerprint = hashlib.sha256(Path(__file__).read_bytes()).hexdigest() + ':' + digest
    result = {}
    ticks = ticks_for(fps)
    for width, height in (WIDE_SIZES if wide else SIZES):
        dest = out / f'{width}x{height}.h264'
        meta = dest.with_suffix('.json')
        if not dest.exists() or not meta.exists() or json.loads(meta.read_text()).get('input') != fingerprint:
            with tempfile.TemporaryDirectory(dir=out) as temp:
                raw = Path(temp) / 'pictures.rgb'
                with raw.open('wb') as stream:
                    for selection in range(5):
                        for tick in range(ticks):
                            stream.write(picture(width, height, selection, tick, fps))
                subprocess.run([str(ffmpeg), '-hide_banner', '-loglevel', 'error', '-y',
                    '-f', 'rawvideo', '-pixel_format', 'rgb24', '-video_size', '640x360',
                    '-framerate', str(fps), '-i', str(raw), '-an', '-vf', f'scale={width}:{height}:flags=neighbor',
                    '-c:v', 'libx264', '-preset', 'ultrafast', '-tune', 'zerolatency',
                    '-profile:v', 'baseline', '-pix_fmt', 'yuv420p', '-crf', '20', '-g', '1', '-bf', '0',
                    '-x264-params', 'aud=1:repeat-headers=1', '-f', 'h264', str(dest)],
                    check=True, timeout=90)
            meta.write_text(json.dumps({'input': fingerprint, 'ffmpeg_sha256': digest,
                           'sha256': hashlib.sha256(dest.read_bytes()).hexdigest()}, indent=2) + '\n')
        data = dest.read_bytes()
        if hashlib.sha256(data).hexdigest() != json.loads(meta.read_text())['sha256']:
            raise ValueError('Fixture cache checksum mismatch; remove build/desktop-media and retry')
        units = access_units(data)
        if len(units) != 5 * ticks:
            raise ValueError('Unexpected fixture frame count')
        result[width, height] = units
    return result


def pcm(frequency, packet_index):
    """20 ms, stereo signed 16-bit LE, 48 kHz, peak -24 dBFS."""
    result = bytearray()
    for i in range(960):
        sample_index = packet_index * 960 + i
        # Fade the first and last 40 ms of each two-second tone.
        envelope = max(0, min(1, sample_index / 1920, (96000 - sample_index) / 1920))
        sample = round(2000 * envelope * math.sin(2 * math.pi * frequency * sample_index / 48000))
        result.extend(struct.pack('<hh', sample, sample))
    return bytes(result)
