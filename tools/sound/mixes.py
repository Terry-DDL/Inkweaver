#!/usr/bin/env python3
"""Render the listenable demos for the handoff folder.

The app ships short seamless loops; these demos play them for 30 to 40 seconds
so a person can judge them by ear, and lay the events over a bed for the story
mix. They are plain mono WAV at 48 kHz that open with a double click. They are
demos, not shipped assets, so they are written outside the asset folder.

    python3 tools/sound/mixes.py <asset_dir> <out_dir>
"""

import math
import os
import sys
import wave

OUT_RATE = 48000


def read(path):
    with wave.open(path, 'rb') as w:
        rate = w.getframerate()
        raw = w.readframes(w.getnframes())
    buf = [int.from_bytes(raw[i:i + 2], 'little', signed=True) / 32768.0
           for i in range(0, len(raw), 2)]
    return rate, buf


def resample(buf, src, dst):
    if src == dst:
        return list(buf)
    n = int(len(buf) * dst / src)
    out = []
    for i in range(n):
        x = i * src / dst
        a = int(x)
        b = min(a + 1, len(buf) - 1)
        f = x - a
        out.append(buf[a] * (1 - f) + buf[b] * f)
    return out


def loop_for(buf, seconds):
    want = int(seconds * OUT_RATE)
    out = []
    while len(out) < want:
        out.extend(buf)
    return out[:want]


def mix(into, start, samples, gain=1.0):
    end = start + len(samples)
    if end > len(into):
        into.extend([0.0] * (end - len(into)))
    for i, s in enumerate(samples):
        into[start + i] += s * gain


def soft_clip(buf, ceiling=0.95):
    return [ceiling * math.tanh(s / ceiling) for s in buf]


def write(path, buf):
    buf = soft_clip(buf)
    data = bytearray()
    for s in buf:
        v = int(max(-1.0, min(1.0, s)) * 32767)
        data += int(v).to_bytes(2, 'little', signed=True)
    with wave.open(path, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(OUT_RATE)
        w.writeframes(bytes(data))


def load(asset_dir, name):
    rate, buf = read(os.path.join(asset_dir, name))
    return resample(buf, rate, OUT_RATE)


def bed(asset_dir, loop_name, seconds, gain):
    return [s * gain for s in loop_for(load(asset_dir, loop_name), seconds)]


def main(asset_dir, out_dir):
    os.makedirs(out_dir, exist_ok=True)

    # Early deliverables: the guqin phrase, and 30 s of meadow.
    write(os.path.join(out_dir, 'guqin.wav'), load(asset_dir, 'guqin.wav'))
    write(os.path.join(out_dir, 'meadow.wav'),
          bed(asset_dir, 'meadow.wav', 30, 0.9))

    # One 30 to 40 s mix per ground, the loop with its point sounds over it.
    grounds = {
        'mix_meadow.wav': ('meadow.wav', 35, [('creature.wav', 8.0, 0.4),
                                              ('chime.wav', 20.0, 0.25)]),
        'mix_lake.wav': ('lake.wav', 35, [('bubble.wav', 12.0, 0.3),
                                          ('bubble.wav', 24.0, 0.3)]),
        'mix_sea.wav': ('deep_water.wav', 35, [('bubble.wav', 9.0, 0.4),
                                               ('creature.wav', 22.0, 0.3)]),
        'mix_snow.wav': ('snow.wav', 35, []),
        'mix_sand.wav': ('sand.wav', 35, []),
    }
    for out_name, (loop_name, secs, events) in grounds.items():
        buf = bed(asset_dir, loop_name, secs, 0.85)
        for ev, at, g in events:
            mix(buf, int(at * OUT_RATE), load(asset_dir, ev), g)
        write(os.path.join(out_dir, out_name), buf)

    # The whole story: brush, Enter, bloom, meadow, Return.
    story = bed(asset_dir, 'meadow.wav', 22, 0.0)  # start silent, fill in later
    t = 0.5
    for v in (1, 2, 3):
        mix(story, int(t * OUT_RATE), load(asset_dir, f'brush_{v}.wav'), 0.8)
        t += 0.8
    mix(story, int(t * OUT_RATE), load(asset_dir, 'enter.wav'), 0.9)
    t += 1.6
    # The meadow fades in as the world appears.
    meadow = loop_for(load(asset_dir, 'meadow.wav'), 14)
    fade = int(1.5 * OUT_RATE)
    for i in range(len(meadow)):
        g = min(1.0, i / fade) * 0.7
        meadow[i] *= g
    mix(story, int(t * OUT_RATE), meadow, 1.0)
    mix(story, int((t + 0.3) * OUT_RATE), load(asset_dir, 'bloom.wav'), 0.85)
    # Return near the end.
    mix(story, int((t + 11.0) * OUT_RATE), load(asset_dir, 'return.wav'), 0.85)
    write(os.path.join(out_dir, 'mix_story.wav'), story)


if __name__ == '__main__':
    asset = sys.argv[1] if len(sys.argv) > 1 else 'pico/app/src/main/assets/audio'
    out = sys.argv[2] if len(sys.argv) > 2 else 'handoff-mixes'
    main(asset, out)
    for name in sorted(os.listdir(out)):
        if name.endswith('.wav'):
            print(name, f'{os.path.getsize(os.path.join(out, name)) / 1024:.1f} KiB')
