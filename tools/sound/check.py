#!/usr/bin/env python3
"""Measure the sounds, because we cannot hear them.

For every WAV it reports peak and RMS level, any DC offset, and whether a loop
meets itself without a click: the step between the last and the first sample,
and the level difference across the 50 ms on each side of the seam. Loops must
join smoothly; events need not. It also fails if anything clips.

    python3 tools/sound/check.py pico/app/src/main/assets/audio
"""

import math
import os
import sys
import wave

LOOPS = {'meadow.wav', 'lake.wav', 'snow.wav', 'sand.wav', 'deep_water.wav',
         'chimes.wav', 'sea.wav', 'waves.wav', 'storm.wav', 'rain.wav', 'night.wav', 'night_air.wav', 'snowfall.wav',
         'leaves.wav', 'reeds.wav'}


def read(path):
    with wave.open(path, 'rb') as w:
        assert w.getnchannels() == 1, f'{path} is not mono'
        assert w.getsampwidth() == 2, f'{path} is not 16-bit'
        rate = w.getframerate()
        raw = w.readframes(w.getnframes())
    buf = [int.from_bytes(raw[i:i + 2], 'little', signed=True) / 32768.0
           for i in range(0, len(raw), 2)]
    return rate, buf


def dbfs(x):
    return -99.0 if x < 1e-9 else 20 * math.log10(x)


def check(path):
    name = os.path.basename(path)
    rate, buf = read(path)
    n = len(buf)
    peak = max(abs(s) for s in buf)
    rms = math.sqrt(sum(s * s for s in buf) / n)
    dc = sum(buf) / n
    out = [f'{name:16s} {rate // 1000:>2d}k {n / rate:6.2f}s  '
           f'peak {dbfs(peak):6.1f} dB  rms {dbfs(rms):6.1f} dB  dc {dc:+.4f}']
    ok = True
    if peak >= 0.999:
        out.append('  CLIP: peak at full scale'); ok = False
    if peak > 0.98:
        out.append(f'  WARN: peak {dbfs(peak):.1f} dB is hot')
    if abs(dc) > 0.02:
        out.append(f'  WARN: dc offset {dc:+.3f}')
    if name in LOOPS:
        step = abs(buf[0] - buf[-1])
        w = int(0.05 * rate)
        head = math.sqrt(sum(s * s for s in buf[:w]) / w)
        tail = math.sqrt(sum(s * s for s in buf[-w:]) / w)
        join = dbfs(head) - dbfs(tail)
        out.append(f'  loop: step {step:.4f}  seam level diff {join:+.1f} dB')
        if step > 0.08:
            out.append('  WARN: loop seam step may click'); ok = False
        if abs(join) > 3.0:
            out.append('  WARN: loud difference across the seam'); ok = False
    return ok, '\n'.join(out)


if __name__ == '__main__':
    d = sys.argv[1] if len(sys.argv) > 1 else 'pico/app/src/main/assets/audio'
    all_ok = True
    for name in sorted(os.listdir(d)):
        if not name.endswith('.wav'):
            continue
        ok, text = check(os.path.join(d, name))
        all_ok = all_ok and ok
        print(text)
    total = sum(os.path.getsize(os.path.join(d, n)) for n in os.listdir(d))
    print(f'all audio {total / 1e6:.2f} MB')
    if total > 16_000_000:
        print('  WARN: over 16 MB'); all_ok = False
    print('ALL OK' if all_ok else 'PROBLEMS FOUND')
    sys.exit(0 if all_ok else 1)
