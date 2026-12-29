#!/usr/bin/env python3
"""The sounds of the way in (IW-401), timed to the picture of the growing sheet.

    python3 tools/sound/way_in.py pico/app/src/main/assets/audio

Our own code only: the thud, the rods and the breath are synthesis; the paper is the kit's own recorded movements
(scroll_unroll, sheet_open, paper_wind) laid out again; the note is the kit's guqin pluck with a longer ring.
The times are those of CocoonMotion in content/ScrollWayIn.kt, in seconds after the seal.
"""

import array
import math
import os
import sys
import wave

from dsp import _fft, fade, high, level, low, mix, noise, read_wav, resample, resonate, rng_for, write_wav

# CocoonMotion: the first turn (FIRST_FROM, FIRST_SECONDS), the two ribbons (SECOND_FROM, speed), the soft turns
# (TURN_BORN) and the melting (MELT_FROM, MELTED).
FIRST_FROM, FIRST_SECONDS, EDGE, VIEW_EDGE = 0.55, 1.25, 0.50, 0.9
SECOND_FROM, SECOND_START, SECOND_SPEED = (2.22, 2.38), -1.2, 2.7
TURN_BORN = (3.14, 3.24, 3.66, 3.92, 4.2, 4.5, 4.78, 5.06, 5.34, 5.62, 5.9)
MELT_FROM, MELTED = 3.6, 6.0
# The thud is over by here, then half a second of nothing.
RODS_FROM = 0.75

PAPER_RATE, BREATH_RATE, NOTE_RATE = 16000, 8000, 24000


def smooth(a, b, x):
    t = max(0.0, min(1.0, (x - a) / (b - a)))
    return t * t * (3 - 2 * t)


def write_stereo(path, left, right, rate):
    data = array.array('h', (int(max(-1.0, min(1.0, s)) * 32767) for pair in zip(left, right) for s in pair))
    with wave.open(path, 'wb') as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(data.tobytes())


def thud():
    """A stone seal on paper on wood: one low soft blow, the table's two dry modes and the paper pressed."""
    rate, rng = 24000, rng_for('way_thud')
    n = int(0.32 * rate)
    paper = low(low(noise(n, rng), 900, rate), 900, rate)
    out = []
    for i in range(n):
        t = i / rate
        body = math.sin(2 * math.pi * (82 * t + 1.1 * (1 - math.exp(-30 * t)))) * math.exp(-19 * t)
        wood = (0.34 * math.sin(2 * math.pi * 196 * t) * math.exp(-34 * t)
                + 0.16 * math.sin(2 * math.pi * 417 * t) * math.exp(-60 * t))
        out.append(body + wood + 0.9 * paper[i] * math.exp(-45 * t))
    out = fade(out, 0.003, 0.08, rate)
    peak = max(abs(s) for s in out)
    return [s * 0.30 / peak for s in out], rate


def pan(out_l, out_r, at, samples, where, gain, rate):
    """Add samples at `at` seconds; where(t) is -1 (left) to 1 (right) at second t of the way, equal power."""
    start = int(at * rate)
    for i, s in enumerate(samples[:max(0, len(out_l) - start)]):
        p = max(-1.0, min(1.0, where((start + i) / rate)))
        a = (p + 1) * math.pi / 4
        out_l[start + i] += s * gain * math.cos(a)
        out_r[start + i] += s * gain * math.sin(a)


def rod(rng, seconds, rate):
    """Dry wood sliding: noise through two wooden resonances, broken into small catches."""
    n = int(seconds * rate)
    raw = noise(n, rng)
    a, b = resonate(raw, 640, 5, rate), resonate(raw, 1480, 7, rate)
    out, grip, left, aim = [], 0.0, 0, 0.0
    for i in range(n):
        if left <= 0:
            left = int(rng.uniform(0.012, 0.05) * rate)
            aim = rng.uniform(0.15, 1.0) ** 2
        left -= 1
        grip += 0.02 * (aim - grip)
        out.append((a[i] + 0.6 * b[i]) * grip)
    # The two small knocks of wood: setting off and coming to rest.
    for at, gain in ((0.0, 0.5), (seconds - 0.16, 0.22)):
        knock = [gain * (math.sin(2 * math.pi * 540 * i / rate) + 0.5 * math.sin(2 * math.pi * 1130 * i / rate))
                 * math.exp(-70 * i / rate) for i in range(int(0.08 * rate))]
        mix(out, int(at * rate), fade(knock, 0.002, 0.02, rate))
    return fade(out, 0.05, 0.45, rate)


def paper_track(assets):
    rate = PAPER_RATE

    def take(name, start=0.0, seconds=None, speed=1.0):
        src, buf = read_wav(os.path.join(assets, name + '.wav'))
        buf = buf[int(start * src):None if seconds is None else int((start + seconds * speed) * src)]
        return resample(buf, src, int(round(rate / speed)))

    def even(buf, db):
        return level(buf, db, rate, window=0.3)

    end = MELTED + 0.2
    left, right = [0.0] * int(end * rate), [0.0] * int(end * rate)
    rng = rng_for('way_rods')

    def rod_at(t):
        # As the picture's heads go, but wider: each rod is clearly in its own ear from the start.
        p = max(0.0, (t - FIRST_FROM) / FIRST_SECONDS)
        az = EDGE + (VIEW_EDGE - EDGE) * p ** 1.7
        return 0.75 + 0.25 * smooth(EDGE, math.pi / 2, az)

    # The rods slide away, one in each ear, and the paper opens under them.
    for side in (-1, 1):
        pan(left, right, RODS_FROM, even(rod(rng, 1.45, rate), -31.0), lambda t, s=side: s * rod_at(t), 1.0, rate)
    for side, name, speed, at in ((-1, 'scroll_unroll', 0.82, RODS_FROM), (1, 'sheet_open', 0.78, RODS_FROM + 0.12)):
        pan(left, right, at, fade(even(high(take(name, speed=speed), 180, rate), -27.0), 0.25, 0.6, rate),
            lambda t, s=side: s * rod_at(t), 1.0, rate)

    # The two ribbons: the rustle goes with each from one ear to the other; denser than the first turn, and lighter.
    for i, (born, way, gain) in enumerate(zip(SECOND_FROM, (1, -1), (1.0, 0.7))):
        body = high(take('paper_wind', 2.2 + 1.3 * i, 1.5, 1.05), 600, rate)
        pan(left, right, born, fade(even(body, -25.0), 0.2, 0.55, rate),
            lambda t, b=born, w=way: w * math.sin(max(-math.pi / 2, min(math.pi / 2, SECOND_START + SECOND_SPEED * (t - b)))),
            gain, rate)

    # The soft turns, each quicker and thinner than the one before, until the paper is mist.
    for k, born in enumerate(TURN_BORN):
        thin = smooth(TURN_BORN[0], MELTED, born)
        long = min(1.1 - 0.04 * k, end - born)
        body = take('paper_wind', 0.6 + 0.43 * k, long, 1.0 + 0.25 * thin)
        body = high(body, 700 + 1800 * thin, rate)
        way = 1 if k % 2 == 0 else -1
        pan(left, right, born, fade(even(body, -31.0), long * 0.3, long * 0.5, rate),
            lambda t, b=born, w=way, d=long: w * 0.9 * (2 * (t - b) / d - 1), 1.0 - 0.8 * thin, rate)

    # The mist takes the last of it.
    for i in range(len(left)):
        g = 1.0 - smooth(MELT_FROM + 0.8, MELTED + 0.1, i / rate)
        left[i] *= g
        right[i] *= g
    return fade(left, 0.002, 0.3, rate), fade(right, 0.002, 0.3, rate), rate


def breath(seconds=52.0):
    """A breath of air, hardly there: soft noise that swells and sinks at uneven times. It plays once, never looped."""
    rate, rng = BREATH_RATE, rng_for('way_breath')
    n = int(seconds * rate)
    air = high(low(low(noise(n, rng), 700, rate), 700, rate), 160, rate)
    env, at, was = [], 0, 0.6
    while at < n:
        long = int(rng.uniform(2.3, 6.1) * rate)
        to = rng.uniform(0.3, 1.0)
        env += [was + (to - was) * (0.5 - 0.5 * math.cos(math.pi * i / long)) for i in range(long)]
        at, was = at + long, to
    out = [s * e for s, e in zip(air, env)]
    return fade(level(out, -40.0, rate, window=2.0), 2.5, 8.0, rate), rate


def note(assets):
    """One guqin string, left to ring: the kit's pluck from where it is struck, and under it its own strongest
    partials dying away slowly."""
    rate, pluck = read_wav(os.path.join(assets, 'guqin_pluck_1.wav'))
    assert rate == NOTE_RATE
    loudest = max(abs(s) for s in pluck)
    onset = next(i for i, s in enumerate(pluck) if abs(s) > 0.2 * loudest)
    pluck = pluck[max(0, onset - int(0.012 * rate)):]

    size = 8192
    start = int(0.15 * rate)
    window = [complex(v * (0.5 - 0.5 * math.cos(2 * math.pi * i / size)), 0)
              for i, v in enumerate(pluck[start:start + size])]
    spec = [abs(v) * 4 / size for v in _fft(window)[:size // 2]]
    peaks = sorted(((spec[i], i * rate / size) for i in range(5, size // 2 - 1)
                    if spec[i] > spec[i - 1] and spec[i] >= spec[i + 1]), reverse=True)[:6]
    n = int(4.6 * rate)
    ring = []
    for i in range(n):
        t = i / rate
        s = sum(a * math.sin(2 * math.pi * f * t) * math.exp(-(0.7 + f / 1500) * t) for a, f in peaks)
        ring.append(s * smooth(0.1, 0.6, t))

    def rms(buf, a, b):
        part = buf[int(a * rate):int(b * rate)]
        return math.sqrt(sum(s * s for s in part) / len(part))

    # Where the pluck has nearly gone, the ring carries on at its level.
    gain = rms(pluck, 0.45, 0.65) / rms(ring, 0.6, 0.8)
    out = [s * gain for s in ring]
    mix(out, 0, pluck)
    return fade(out, 0.003, 1.5, rate), rate


def build(assets):
    buf, rate = thud()
    write_wav(os.path.join(assets, 'way_seal.wav'), buf, rate)
    left, right, rate = paper_track(assets)
    write_stereo(os.path.join(assets, 'way_paper.wav'), left, right, rate)
    buf, rate = breath()
    write_wav(os.path.join(assets, 'way_wait.wav'), buf, rate)
    buf, rate = note(assets)
    write_wav(os.path.join(assets, 'way_note.wav'), buf, rate)


if __name__ == '__main__':
    build(sys.argv[1])
