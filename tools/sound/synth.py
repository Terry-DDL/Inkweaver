#!/usr/bin/env python3
"""Make Inkweaver's own sounds with the Python standard library only.

    python3 tools/sound/synth.py pico/app/src/main/assets/audio

Every file it writes is our own work under CC0 and is the same on every run. The files cut from recordings are made by
refine.py; this script never touches them.
"""

import math
import os
import sys

from dsp import (RATE, band, fade, high, level, loopify, low, mix, noise, resample, resonate, rng_for, silence,
                 sweep_low, write_wav)

TAU = 2 * math.pi

# Felt loudness of each kind of file, in dB. SoundTuning then places them in the room.
EVENT_DB = -20.0
LOOP_DB = -24.0


def tone(seconds, freq_at, rate=RATE):
    """A sine whose frequency follows freq_at(seconds)."""
    phase = 0.0
    out = []
    for i in range(int(seconds * rate)):
        phase += TAU * freq_at(i / rate) / rate
        out.append(math.sin(phase))
    return out


def struck(seconds, base, partials):
    """Decaying partials (ratio, gain, decay per second), each with a slow partner a hair away."""
    out = silence(seconds)
    for ratio, gain, decay in partials:
        for detune, share in ((1.0, 0.75), (1.0035, 0.25)):
            f = base * ratio * detune
            for i in range(len(out)):
                t = i / RATE
                out[i] += math.sin(TAU * f * t) * gain * share * math.exp(-decay * t)
    return out


# --- short sounds ------------------------------------------------------------

def enter(rng, v):
    """Ink spreading into wet paper: a soft opening breath over two low strings."""
    seconds = 2.6
    n = int(seconds * RATE)
    air = sweep_low(noise(n, rng), lambda t: 130 + 900 * math.sin(math.pi * min(1.0, t * 1.5)) ** 2)
    air = high(air, 70)
    root = (98.0, 110.0, 87.3)[v]
    out = []
    for i in range(n):
        t = i / RATE
        env = min(1.0, t / 0.7) ** 2 * math.exp(-1.7 * max(0.0, t - 0.8))
        warm = math.sin(TAU * root * t) * 0.10 + math.sin(TAU * root * 1.5 * t) * 0.06 + math.sin(TAU * root * 2 * t) * 0.03
        out.append((air[i] * 0.9 + warm) * env)
    return fade(out, 0.25, 0.7)


def leave(rng, v):
    """Leaving: the same breath drawn back in."""
    s = list(reversed(enter(rng, v)))[int(0.2 * RATE):]
    return fade(s, 0.4, 0.3)


def bubble(rng, v):
    """One to three small bubbles climbing."""
    out = silence(0.55)
    at = 0.03
    for _ in range(1 + v % 3):
        length = rng.uniform(0.07, 0.13)
        f0 = rng.uniform(320, 640)
        blip = tone(length, lambda t: f0 * (1 + 1.3 * (t / length) ** 2))
        blip = [s * math.exp(-4.0 * i / len(blip)) for i, s in enumerate(blip)]
        mix(out, int(at * RATE), fade(blip, 0.012, 0.035), rng.uniform(0.5, 0.9))
        at += rng.uniform(0.08, 0.14)
    return fade(low(out[:int(0.55 * RATE)], 2600), 0.01, 0.1)


def chime(rng, v):
    """A small bronze bell, softly struck."""
    base = (587.33, 659.25, 880.0)[v]
    out = struck(2.6, base, [(1.0, 1.0, 1.8), (2.0, 0.22, 2.6), (2.76, 0.16, 3.4), (4.07, 0.05, 5.0)])
    return fade(out, 0.014, 0.9)


def voiced(seconds, rng, pitch_at, formants, breath=0.05, rough=0.0, rough_hz=30.0):
    """A throat: a soft pulse of harmonics through a few resonances."""
    phase = 0.0
    src = []
    n = int(seconds * RATE)
    for i in range(n):
        t = i / RATE
        phase += TAU * pitch_at(t) * (1 + rng.uniform(-0.004, 0.004)) / RATE
        s = sum(math.sin(k * phase) / k ** 1.3 for k in range(1, 8))
        am = 1.0 - rough * (0.5 + 0.5 * math.sin(TAU * rough_hz * t + 1.7 * math.sin(TAU * 5.3 * t)))
        src.append(s * am + rng.uniform(-1, 1) * breath)
    out = [0.0] * n
    for freq, q, gain in formants:
        for i, s in enumerate(resonate(src, freq, q)):
            out[i] += s * gain
    return out


def creature(rng, v):
    """A friendly two-syllable hum, rising or falling."""
    out = silence(0.75)
    base = (392.0, 440.0, 349.2)[v]
    turns = ((1.0, 1.25), (1.2, 0.95), (0.95, 1.3))[v]
    at = 0.02
    for k, turn in enumerate(turns):
        length = 0.20 if k == 0 else 0.34
        start = base * (1.0 if k == 0 else turns[0])
        syl = voiced(length, rng, lambda t: start * (1 + (turn - 1) * t / length), [(620, 3, 1.0), (1300, 5, 0.35)])
        mix(out, int(at * RATE), fade(syl, 0.05, length * 0.5), 1.0)
        at += length + 0.03
    return fade(out, 0.02, 0.1)


def fx_soft(rng, v):
    """A cushioned step or landing."""
    f = 105.0 * (1 + 0.12 * (v - 1))
    nz = low(noise(int(0.24 * RATE), rng), 300)
    out = []
    for i, x in enumerate(nz):
        t = i / RATE
        out.append((0.55 * math.sin(TAU * (f * math.exp(-5.0 * t) + 42.0) * t) + 0.9 * x) * math.exp(-22.0 * t))
    return fade(out, 0.012, 0.05)


def fx_wood(rng, v):
    """A warm hollow wooden knock."""
    out = struck(0.24, (290.0, 262.0, 325.0)[v], [(1.0, 0.85, 22.0), (1.58, 0.35, 32.0), (2.41, 0.12, 48.0)])
    nz = band(noise(len(out), rng), 350, 1400)
    out = [s + 0.2 * nz[i] * math.exp(-42.0 * i / RATE) for i, s in enumerate(out)]
    return fade(out, 0.004, 0.05)


def fx_stone(rng, v):
    """A dry, muted pebble crunch."""
    nz = band(noise(int(0.26 * RATE), rng), 450, 2400)
    out = silence(0.26)
    at = 0.0
    for k in range(3 + v):  # a few grains, not one click
        grain = [nz[i] * math.exp(-60.0 * i / RATE) for i in range(int(0.07 * RATE))]
        mix(out, int(at * RATE), fade(grain, 0.004, 0.02), 1.0 / (1 + 0.6 * k))
        at += rng.uniform(0.012, 0.035)
    return fade(out[:int(0.26 * RATE)], 0.004, 0.06)


def fx_metal(rng, v):
    """A muted bronze tap."""
    out = struck(0.5, (520.0, 466.0, 588.0)[v], [(1.0, 0.7, 9.0), (2.06, 0.28, 14.0), (3.18, 0.12, 20.0)])
    return fade(out, 0.006, 0.15)


def fx_whoosh(rng, v):
    """A sweep of silk through air."""
    n = int((0.42 + 0.05 * v) * RATE)
    top = (1500, 1150, 1900)[v]
    nz = high(sweep_low(noise(n, rng), lambda t: 300 + top * math.sin(math.pi * t)), 250)
    return fade([x * math.sin(math.pi * i / n) ** 1.8 for i, x in enumerate(nz)], 0.04, 0.1)


# --- loops -------------------------------------------------------------------

def chimes(rng, seconds):
    """A lantern's bells: a few far, soft strikes with long air between them."""
    out = silence(seconds)
    at = 0.6
    while at < seconds - 1.0:
        bell = chime(rng, rng.randrange(3))
        mix(out, int(at * RATE), bell, rng.uniform(0.35, 1.0), wrap=True)
        at += rng.uniform(2.8, 5.6)
    return out


# name -> (maker, seconds, rate, loudness). A maker of noise cross-fades its own seam.
LOOPS = {
    'chimes': (chimes, 14.0, 24000, LOOP_DB),
}


# name -> (maker, how many variants, loudness)
SHORT = {
    'enter': (enter, 3, EVENT_DB - 2),
    'return': (leave, 3, EVENT_DB - 2),
    'bubble': (bubble, 4, EVENT_DB),
    'chime': (chime, 3, EVENT_DB),
    'creature': (creature, 3, EVENT_DB),
    'fx_soft': (fx_soft, 3, EVENT_DB),
    'fx_wood': (fx_wood, 3, EVENT_DB),
    'fx_stone': (fx_stone, 3, EVENT_DB),
    'fx_metal': (fx_metal, 3, EVENT_DB),
    'fx_whoosh': (fx_whoosh, 3, EVENT_DB),
}


def build(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    for name, (maker, count, db) in SHORT.items():
        for v in range(count):
            label = f'{name}_{v + 1}'
            buf = maker(rng_for(label), v)
            write_wav(os.path.join(out_dir, label + '.wav'), level(buf, db, window=0.1))
    for name, (maker, seconds, rate, db) in LOOPS.items():
        buf = resample(maker(rng_for(name), seconds), RATE, rate, wrap=True)
        write_wav(os.path.join(out_dir, name + '.wav'), level(buf, db, rate), rate)


if __name__ == '__main__':
    build(sys.argv[1] if len(sys.argv) > 1 else 'pico/app/src/main/assets/audio')
