#!/usr/bin/env python3
"""Measure the sounds, because we cannot hear them.

For every WAV it reports peak and RMS level, any DC offset, and whether a loop
meets itself without a click: the step between the last and the first sample,
and the level difference across the 50 ms on each side of the seam. Loops must
join smoothly; events need not. It also fails if anything clips.

    python3 tools/sound/check.py pico/app/src/main/assets/audio
"""

from array import array
import math
import os
import sys
import wave

LOOPS = {'meadow.wav', 'lake.wav', 'snow.wav', 'sand.wav', 'deep_water.wav',
         'chimes.wav', 'sea.wav', 'waves.wav', 'storm.wav', 'rain.wav', 'night.wav', 'night_air.wav', 'snowfall.wav',
         'leaves.wav', 'reeds.wav', 'paper_wind_tail.wav'}
EFFECTS_LIMIT = 18 * 1024 * 1024
MUSIC_LIMIT = 12 * 1024 * 1024


def read(path):
    with wave.open(os.fspath(path), 'rb') as w:
        assert w.getsampwidth() == 2, f'{path} is not 16-bit'
        rate = w.getframerate()
        channels = w.getnchannels()
        samples = array('h', w.readframes(w.getnframes()))
    if sys.byteorder != 'little':
        samples.byteswap()
    return rate, channels, samples


def dbfs(x):
    return -99.0 if x < 1e-9 else 20 * math.log10(x)


def check(path):
    name = os.path.basename(path)
    music = name.startswith('music_')
    rate, channels, samples = read(path)
    if music:
        assert channels in (1, 2) and rate in (32000, 44100), f'{path} has an unsupported music format'
    else:
        # The rods and the paper of the way in move between the two ears.
        assert channels == (2 if name == 'way_paper.wav' else 1), f'{path} has the wrong number of channels'
    buf = [sample / 32768.0 for sample in samples]
    n = len(buf)
    peak = max(abs(s) for s in buf)
    rms = math.sqrt(sum(s * s for s in buf) / n)
    dc = sum(buf) / n
    out = [f'{name:22s} {rate // 1000:>2d}k {n / channels / rate:6.2f}s  '
           f'peak {dbfs(peak):6.1f} dB  rms {dbfs(rms):6.1f} dB  dc {dc:+.4f}']
    ok = True
    if peak >= 0.999:
        out.append('  CLIP: peak at full scale'); ok = False
    if peak > 0.98:
        out.append(f'  WARN: peak {dbfs(peak):.1f} dB is hot')
    if abs(dc) > 0.02:
        out.append(f'  WARN: dc offset {dc:+.3f}')
    if name in LOOPS or music:
        step = max(abs(buf[c] - buf[n - channels + c]) for c in range(channels))
        w = int(0.05 * rate) * channels
        head = math.sqrt(sum(s * s for s in buf[:w]) / w)
        tail = math.sqrt(sum(s * s for s in buf[-w:]) / w)
        join = dbfs(head) - dbfs(tail)
        out.append(f'  loop: step {step:.4f}  seam level diff {join:+.1f} dB')
        if step > 0.08:
            out.append('  WARN: loop seam step may click'); ok = False
        # Music is crossfaded by the two players. The level can shift across the joint.
        if not music and abs(join) > 3.0:
            out.append('  WARN: loud difference across the seam'); ok = False
    return ok, '\n'.join(out)


if __name__ == '__main__':
    d = sys.argv[1] if len(sys.argv) > 1 else 'pico/app/src/main/assets/audio'
    all_ok = True
    effects_bytes = music_bytes = 0
    for name in sorted(os.listdir(d)):
        if not name.endswith('.wav'):
            continue
        path = os.path.join(d, name)
        ok, text = check(path)
        all_ok = all_ok and ok
        print(text)
        if name.startswith('music_'):
            music_bytes += os.path.getsize(path)
        else:
            effects_bytes += os.path.getsize(path)
    print(f'effects {effects_bytes / 2**20:.2f} MiB, music {music_bytes / 2**20:.2f} MiB')
    if effects_bytes > EFFECTS_LIMIT or music_bytes > MUSIC_LIMIT:
        print('  WARN: over budget (18 MiB effects, 12 MiB music)'); all_ok = False
    print('ALL OK' if all_ok else 'PROBLEMS FOUND')
    sys.exit(0 if all_ok else 1)
