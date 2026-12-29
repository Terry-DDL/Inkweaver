#!/usr/bin/env python3
"""The way in as the app plays it, as one stereo file and its waveform, for a person to hear and look at (IW-401).

    python3 tools/sound/way_mix.py ANSWER_SECONDS OUT_DIR

Volumes, delays and fades are read from SoundTuning.kt, the files from the assets. The world shown is a meadow with leaves
and one gust, as in the logged run of IW-401; point sounds, distance and direction are not modelled. The desk music is heard before the seal.
"""

import array
import math
import os
import re
import struct
import sys
import wave
import zlib

from dsp import resample
from way_in import FIRST_FROM, MELTED, SECOND_FROM, TURN_BORN, smooth

ROOT = os.path.join(os.path.dirname(__file__), '..', '..')
ASSETS = os.path.join(ROOT, 'pico/app/src/main/assets/audio')
TUNING = open(os.path.join(ROOT, 'pico/app/src/main/java/dev/inkweaver/app/sound/SoundTuning.kt')).read()
RATE, BEFORE, MASTER = 24000, 2.0, 2.0


def tune(name):
    return float(re.search(rf'const val {name} = ([0-9.]+)[fL]?', TUNING).group(1))


def volume(event):
    return float(re.search(rf'SoundEvent\.{event} to ([0-9.]+)f', TUNING).group(1))


def load(name):
    with wave.open(os.path.join(ASSETS, name + '.wav')) as w:
        channels, rate = w.getnchannels(), w.getframerate()
        data = array.array('h', w.readframes(w.getnframes()))
    ears = [[s / 32768.0 for s in data[c::channels]] for c in range(channels)]
    ears = [resample(e, rate, RATE) for e in ears]
    return ears * 2 if channels == 1 else ears


def lay(out, at, name, gain, fade_in=0.0, out_at=None, out_for=0.0, loop=False, upto=None):
    """Lay a file at `at` seconds after the seal; fades in, and from `out_at` fades away over `out_for`."""
    ears = load(name)
    start = int((at + BEFORE) * RATE)
    for ear, src in zip(out, ears):
        for i in range(start, len(ear)):
            k = i - start
            if k >= len(src) and not loop:
                break
            t = i / RATE - BEFORE
            g = gain * (smooth(0, fade_in, t - at) if fade_in else 1.0)
            if out_at is not None:
                g *= 1.0 - smooth(out_at, out_at + out_for, t)
            ear[i] += src[k % len(src)] * g


def mix(answer):
    seconds = BEFORE + answer + 12.0
    out = [[0.0] * int(seconds * RATE) for _ in range(2)]
    lay(out, -BEFORE, 'music_gold_thread', tune('MUSIC_DESK_LEVEL'), 0.5, 0.0, tune('MUSIC_SEAL_FADE_MS') / 1000)
    lay(out, 0.0, 'way_seal', volume('WAY_SEAL'))
    lay(out, 0.0, 'way_paper', volume('WAY_PAPER'), out_at=answer, out_for=tune('WAY_PAPER_FADE_MS') / 1000)
    if answer > 6.2:
        lay(out, 6.2, 'way_wait', volume('WAY_WAIT'), out_at=answer, out_for=tune('WAY_WAIT_FADE_MS') / 1000)
    lay(out, answer, 'way_note', volume('WAY_NOTE'))
    lay(out, answer + tune('WORLD_NEAR_SEC'), 'leaves', tune('MIDDLE_VOLUME'), tune('MIDDLE_FADE_IN_MS') / 1000, loop=True)
    lay(out, answer + tune('WORLD_VOICE_SEC'), 'gust_1', volume('GUST'))
    lay(out, answer + tune('WORLD_FAR_SEC'), 'meadow', tune('AMBIENT_VOLUME'), tune('AMBIENT_FADE_IN_MS') / 1000, loop=True)
    return [[s * MASTER for s in ear] for ear in out]


# 3 by 5 letters, one octal digit (three dots) for each row.
GLYPHS = {k: [int(d) for d in v] for k, v in {
    '0': '75557', '1': '26227', '2': '71747', '3': '71717', '4': '55711', '5': '74717', '6': '74757', '7': '71111',
    '8': '75757', '9': '75717', '.': '00002', 'A': '25755', 'B': '65656', 'C': '74447', 'D': '65556', 'E': '74747',
    'I': '72227', 'L': '44447', 'M': '57755', 'N': '65555', 'O': '75557', 'R': '75655', 'S': '74717', 'T': '72222',
    'U': '55557', ' ': '00000'}.items()}


def picture(out, answer, path):
    width, lane, top = 1600, 190, 70
    height = top + 2 * lane + 20
    px = bytearray([245, 241, 232] * (width * height))

    def dot(x, y, c):
        if 0 <= x < width and 0 <= y < height:
            px[3 * (y * width + x):3 * (y * width + x) + 3] = bytes(c)

    def text(x, y, word):
        """The word in a 3 by 5 letter, twice its size; each digit of a glyph row is three bits."""
        for ch in word:
            for row, value in enumerate(GLYPHS[ch]):
                for col in range(3):
                    if value >> (2 - col) & 1:
                        for dx in range(2):
                            for dy in range(2):
                                dot(x + 2 * col + dx, y + 2 * row + dy, (35, 40, 48))
            x += 8

    n = len(out[0])
    total = n / RATE
    marks = [(0.0, 'SEAL'), (FIRST_FROM, 'RODS'), (SECOND_FROM[0], 'RIBBONS'), (TURN_BORN[0], 'TURNS'), (MELTED, 'MIST'),
             (answer, 'COLOUR')]
    for k, (t, name) in enumerate(marks):
        x = int((t + BEFORE) / total * width)
        line = 6 + 22 * (k % 3)
        for y in range(line, height):
            dot(x, y, (178, 58, 44))
        text(x + 4, line, f'{name} {t:.2f}')
    for c, ear in enumerate(out):
        mid = top + lane * c + lane // 2
        for x in range(width):
            part = ear[x * n // width:(x + 1) * n // width]
            # A square root scale, so that the quiet breath can still be seen.
            hi, lo = max(part), min(part)
            a = int(math.sqrt(max(0.0, hi)) * lane / 2)
            b = int(math.sqrt(max(0.0, -lo)) * lane / 2)
            for y in range(mid - a, mid + b + 1):
                dot(x, y, (35, 40, 48))
    raw = b''.join(b'\x00' + bytes(px[3 * width * y:3 * width * (y + 1)]) for y in range(height))

    def chunk(kind, body):
        return struct.pack('>I', len(body)) + kind + body + struct.pack('>I', zlib.crc32(kind + body))

    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
                + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))


if __name__ == '__main__':
    answer, out_dir = float(sys.argv[1]), sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    out = mix(answer)
    peak = max(abs(s) for ear in out for s in ear)
    assert peak < 10 ** (-1 / 20), peak
    with wave.open(os.path.join(out_dir, 'way-in.wav'), 'wb') as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(array.array('h', (int(s * 32767) for pair in zip(*out) for s in pair)).tobytes())
    picture(out, answer, os.path.join(out_dir, 'wave.png'))
    print(f'peak {20 * math.log10(peak):.1f} dBFS, seconds {len(out[0]) / RATE:.1f}')
