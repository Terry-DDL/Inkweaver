#!/usr/bin/env python3
"""Make Inkweaver's own sounds with the Python standard library only.

    python3 tools/sound/synth.py pico/app/src/main/assets/audio
    python3 tools/sound/synth.py pico/app/src/main/assets/audio --silk

Every file it writes is our own work under CC0 and is the same on every run. The files cut from recordings are made by
refine.py; this script never touches them.
"""

import math
import os
import sys

from dsp import (RATE, band, best_seam, fade, high, level, loopify, low, mix, noise, resample, resonate, rng_for, silence,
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


def sun(rng, v):
    """The sun comes last: one low warm tone that swells and stays a moment."""
    out = silence(4.0)
    for f, gain in ((146.8, 0.6), (220.0, 0.35), (293.7, 0.22), (440.0, 0.06)):
        for detune in (0.998, 1.002):
            for i in range(len(out)):
                out[i] += gain * math.sin(TAU * f * detune * i / RATE)
    n = len(out)
    out = [s * min(1.0, i / (1.3 * RATE)) ** 2 * math.exp(-0.9 * max(0.0, i / RATE - 1.5)) for i, s in enumerate(out[:n])]
    return fade(out, 0.3, 1.2)


def wet_edge(rng, seconds):
    """The wet edge running outward over paper: it swells, opens, then thins away into the distance."""
    n = int(seconds * RATE)

    def cutoff(t):
        return 220 + 2600 * math.sin(math.pi * min(1.0, t * 1.15)) ** 2 * (1 - 0.6 * t)

    air = high(sweep_low(noise(n, rng), cutoff), 110)
    out = [s * math.sin(math.pi * min(1.0, (i / n) ** 0.7)) ** 1.5 for i, s in enumerate(air)]
    specks(out, rng, 30, 0.014, 900, 3200, 0.03)
    return fade(out, 0.5, seconds * 0.3)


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


def roar(rng, v):
    """A large open throat, far enough off not to frighten."""
    base = (105.0, 90.0)[v]
    call = voiced(1.5, rng, lambda t: base * (1 + 0.45 * math.sin(math.pi * min(1.0, t / 1.3))),
                  [(380, 2.5, 1.0), (820, 3, 0.55), (2100, 4, 0.1)], breath=0.5, rough=0.6, rough_hz=27.0)
    return fade(call, 0.18, 0.7)


def growl(rng, v):
    """A low rattle held in the throat."""
    base = (72.0, 62.0)[v]
    call = voiced(1.0, rng, lambda t: base * (1 - 0.12 * t), [(260, 3, 1.0), (640, 4, 0.4)], breath=0.25, rough=0.95,
                  rough_hz=23.0)
    return fade(call, 0.15, 0.4)


def hiss(rng, v):
    """Breath through the teeth, softened."""
    n = int(0.9 * RATE)
    air = high(low(noise(n, rng), (6200, 5200)[v]), (2400, 1900)[v])
    return fade([s * math.sin(math.pi * min(1.0, (i / n) ** 0.55)) ** 1.5 for i, s in enumerate(air)], 0.09, 0.35)


def squeak(rng, v):
    """A small high voice: two quick rising chirrups."""
    out = silence(0.4)
    base = (1250.0, 1500.0)[v]
    for k, at in enumerate((0.02, 0.17)):
        call = voiced(0.11, rng, lambda t: base * (1 + 0.12 * k) * (1 + 1.8 * t), [(2300, 3, 1.0), (3600, 5, 0.3)])
        mix(out, int(at * RATE), fade(call, 0.02, 0.05), 1.0 - 0.25 * k)
    return fade(out, 0.01, 0.08)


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


def world_blow(rng, v):
    """The blow that makes the world: a low, wide drum with an earth rumble and a long tail."""
    seconds = 3.4 + 0.4 * v
    n = int(seconds * RATE)
    base = (62.0, 54.0)[v]
    body = tone(seconds, lambda t: base * (1.0 + 0.9 * math.exp(-9.0 * t)))
    rumble = low(noise(n, rng), 120)
    out = []
    for i in range(n):
        t = i / RATE
        hit = math.exp(-1.7 * t) * min(1.0, t / 0.012)
        out.append(body[i] * 0.8 * hit + rumble[i] * 1.6 * math.exp(-1.1 * t) * min(1.0, t / 0.05))
    return fade(out, 0.004, 0.9)


def seal_strike(rng, v):
    """A brief, damped wood contact with a little paper compression."""
    out = struck(0.32, (325.0, 348.0)[v], [(1.0, 0.15, 65.0), (1.68, 0.05, 90.0)])
    paper = band(noise(len(out), rng), 380, 1800)
    for i, sample in enumerate(paper):
        t = i / RATE
        out[i] += sample * 0.7 * (1 - math.exp(-t * 120)) * math.exp(-t * 42)
    return fade(out, 0.011, 0.11)


def paper_wind(rng, _):
    """A circling paper edge whose passes grow closer and then settle."""
    out = silence(6.4)
    air = noise(len(out), rng)
    movement = [math.sin(math.pi * i / len(out)) ** 1.6 for i in range(len(out))]
    soft = high(sweep_low(air, lambda _: 660), 150)
    edge = high(sweep_low(air, lambda t: 800 + 1050 * math.sin(math.pi * t) ** 2), 540)
    phase = 0.0
    for i, speed in enumerate(movement):
        phase += TAU * (0.55 + 2.2 * speed) / RATE
        turn = (0.5 + 0.5 * math.sin(phase)) ** 2
        out[i] = (soft[i] + (0.20 + 0.33 * speed) * edge[i]) * (0.23 + 0.77 * speed) * (0.57 + 0.43 * turn)
    return fade(out, 0.40, 0.85)


def paper_wind_tail(rng, seconds):
    """A quiet continuation with a crossfaded seam and no discrete flutter hits."""
    air = airy(seconds, rng, 155, 740, 0.32, cycles=(2, 3, 5), overlap=0.55)
    fiber = airy(seconds, rng, 520, 1350, 0.21, cycles=(1, 4), overlap=0.55)
    return [a + 0.23 * b for a, b in zip(air, fiber)]


def brush_stroke(rng, v):
    """Wet bristle drag, from first contact through a broad sweep to a fine lifted tip."""
    seconds = (1.10, 1.45, 1.85, 2.35)[v]
    src = noise(int(seconds * RATE), rng)
    wet = high(sweep_low(src, lambda t: 620 + 700 * math.sin(math.pi * t)), 155)
    fiber = band(src, 690, 2050)
    drag = waver(seconds, rng, cycles=(2, 5, 9, 15))
    out = []
    for i, (body, edge, texture) in enumerate(zip(wet, fiber, drag)):
        p = i / len(wet)
        pressure = min(1.0, p / 0.26) * (1.0 - p) ** 0.85
        out.append((body + edge * (0.11 + 0.15 * p) * texture) * pressure * (0.54 + 0.46 * texture))
    return fade(out, 0.055, 0.20)


def jade_crack(rng, _):
    """Brittle, irregular ticks that gather as the fissure spreads."""
    out = silence(0.60)
    for i, at in enumerate((0.04, 0.17, 0.29, 0.38, 0.45, 0.50, 0.55)):
        tick = struck(0.036, rng.uniform(1700, 3100), [(1.0, 1.0, 180.0), (1.54, 0.36, 260.0)])
        mix(out, round(at * RATE), fade(tick, 0.002, 0.010), 0.16 + 0.11 * i)
    return out


# Pitch classes shared with Lotus Pond (A minor), using original chime and string gestures.
def note(midi):
    return 440.0 * 2 ** ((midi - 69) / 12)


def jade_break(rng, _):
    """One short glass break scattering into A-minor dust chimes."""
    out = silence(2.20)
    attack = band(noise(int(0.075 * RATE), rng), 1450, 4700)
    mix(out, 0, fade(attack, 0.003, 0.065), 0.40)
    for at, pitch, gain in ((0.02, 81, 0.62), (0.064, 88, 0.48), (0.12, 84, 0.40),
                            (0.25, 93, 0.28), (0.42, 88, 0.17), (0.63, 81, 0.11)):
        bell = struck(1.45, note(pitch), [(1.0, 0.6, 4.4), (2.0, 0.15, 11.0), (2.73, 0.07, 26.0)])
        mix(out, round(at * RATE), fade(bell, 0.012, 0.23), gain)
    return fade(out, 0.004, 0.24)


def colour_comes(_, __):
    """Soft harmonics of two implied guqin strings opening upward."""
    out = silence(3.0)
    for at, pitch, harmonic, gain in ((0.0, 45, 2, 0.45), (0.37, 52, 2, 0.62), (0.86, 45, 4, 0.48),
                                       (1.28, 52, 4, 0.35), (1.64, 45, 8, 0.19)):
        string = struck(3.0 - at, harmonic * note(pitch),
                        [(1.0, 1.0, 2.1), (2.0, 0.32, 4.0), (3.0, 0.13, 7.0), (5.0, 0.04, 11.0)])
        mix(out, round(at * RATE), fade(string, 0.16, 0.35), gain)
    return fade(out, 0.06, 0.42)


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


def waver(seconds, rng, cycles=(1, 2, 3, 5)):
    """A slow swell between 0 and 1 that comes back to where it began at the end of the loop."""
    parts = [(c, rng.uniform(0, TAU), rng.uniform(0.5, 1.0) / c ** 0.5) for c in cycles]
    total = sum(g for _, _, g in parts)
    n = int(seconds * RATE)
    return [0.5 + 0.5 * sum(g * math.sin(TAU * c * i / n + ph) for c, ph, g in parts) / total for i in range(n)]


def airy(seconds, rng, lo, hi, depth, cycles=(1, 2, 3, 5), overlap=1.5):
    """Filtered noise that swells and sinks: wind, far water."""
    base = loopify(band(noise(int((seconds + overlap) * RATE), rng), lo, hi), overlap)
    return [s * (1 - depth + depth * w * w * 2) for s, w in zip(base, waver(len(base) / RATE, rng, cycles))]


def specks(out, rng, per_second, length, lo, hi, gain):
    """Many tiny resonant ticks scattered round the loop: drops, flakes, leaf touching leaf."""
    for _ in range(int(per_second * len(out) / RATE)):
        f = math.exp(rng.uniform(math.log(lo), math.log(hi)))
        n = max(8, int(rng.uniform(0.4, 1.0) * length * RATE))
        g = gain * rng.random() ** 2
        tick = [g * math.sin(TAU * f * i / RATE) * math.sin(math.pi * min(1.0, 4 * i / n) / 2)
                * math.exp(-5.0 * i / n) * (1 - i / n) for i in range(n)]
        mix(out, rng.randrange(len(out)), tick, wrap=True)
    return out


def sea(rng, seconds):
    """Open water: a broad low breathing with a little wind over it."""
    deep = airy(seconds, rng, 70, 420, 0.7, (2, 3))
    air = airy(seconds, rng, 300, 1600, 0.6, (1, 4, 5))
    return [a + 0.35 * b for a, b in zip(deep, air)]


def waves(rng, seconds):
    """Far waves: each one rises slowly, spills, and draws back."""
    out = [0.15 * s for s in airy(seconds, rng, 120, 700, 0.3)]
    at = 0.5
    while at < seconds - 3.0:
        length = rng.uniform(4.0, 6.0)
        n = int(length * RATE)
        surf = sweep_low(noise(n, rng), lambda t: 250 + 1700 * math.sin(math.pi * min(1.0, t * 1.25)) ** 3)
        surf = [s * math.sin(math.pi * (i / n) ** 0.75) ** 2 for i, s in enumerate(high(surf, 90))]
        mix(out, int(at * RATE), surf, rng.uniform(0.5, 1.0), wrap=True)
        at += rng.uniform(3.6, 5.4)
    return out


def storm(rng, seconds):
    """Heavy wind with gusts and a thin whistle in them."""
    body = airy(seconds, rng, 80, 700, 0.8, (2, 3, 5, 7))
    hiss = airy(seconds, rng, 500, 2200, 0.9, (3, 5, 7))
    whistle = resonate(loopify(noise(int((seconds + 1) * RATE), rng), 1.0), 760, 14)
    swell = waver(seconds, rng, (2, 3))
    return [a + 0.3 * b + 0.5 * c * w ** 3 for a, b, c, w in zip(body, hiss, whistle, swell)]


def rain(rng, seconds):
    """Rain on leaves and water: a soft wash and very many small drops."""
    out = [0.16 * s for s in airy(seconds, rng, 700, 5200, 0.25)]
    specks(out, rng, 190, 0.012, 1300, 6000, 0.16)
    return specks(out, rng, 9, 0.05, 500, 1500, 0.3)


def night(rng, seconds):
    """Crickets, some near and some far, each with its own pace."""
    out = [0.02 * s for s in airy(seconds, rng, 150, 900, 0.4)]
    for f, chirps, gain in ((4200, 17, 0.20), (3720, 13, 0.10), (4650, 22, 0.05), (3300, 9, 0.05)):
        gap = len(out) / chirps
        offset = rng.random() * gap
        for k in range(chirps):
            if rng.random() < 0.18:
                continue  # it rests now and then
            syl = tone(0.022, lambda t: f)
            syl = fade(syl, 0.006, 0.01)
            start = int(offset + k * gap + rng.uniform(-0.04, 0.04) * RATE)
            for p in range(rng.randrange(3, 5)):
                mix(out, start + int(p * 0.036 * RATE), syl, gain, wrap=True)
    return low(out, 6500, wrap=True)


def night_air(rng, seconds):
    """The still air of a night: hardly anything."""
    return airy(seconds, rng, 70, 380, 0.5, (1, 2, 3))


def snowfall(rng, seconds):
    """The hush of falling snow: muffled air and now and then a flake touching."""
    out = airy(seconds, rng, 90, 520, 0.35, (1, 2))
    return specks(out, rng, 5, 0.02, 2200, 4200, 0.05)


def leaves(rng, seconds):
    """Leaves and grass stirring."""
    swell = waver(seconds, rng, (2, 3, 5))
    out = [0.18 * s * w for s, w in zip(airy(seconds, rng, 1400, 5000, 0.3), swell)]
    for _ in range(int(seconds * 42)):
        at = rng.randrange(len(out))
        if rng.random() > swell[at] ** 2 * 1.6:
            continue  # they stir together, when the air moves
        n = int(rng.uniform(0.008, 0.05) * RATE)
        brush = high(low(noise(n, rng), 5200), 1800)
        mix(out, at, [s * math.sin(math.pi * i / n) ** 2 for i, s in enumerate(brush)], rng.uniform(0.1, 0.45), wrap=True)
    return out


def reeds(rng, seconds):
    """Water lapping among stems."""
    out = [0.05 * s for s in airy(seconds, rng, 200, 1100, 0.6)]
    at = 0.2
    while at < seconds:
        n = int(rng.uniform(0.25, 0.6) * RATE)
        top = rng.uniform(600, 1300)
        lap = sweep_low(noise(n, rng), lambda t: 200 + top * math.sin(math.pi * t))
        mix(out, int(at * RATE), [s * math.sin(math.pi * i / n) ** 2 for i, s in enumerate(lap)],
            rng.uniform(0.2, 0.7), wrap=True)
        if rng.random() < 0.5:
            mix(out, int((at + 0.15) * RATE), drop(rng, 0), rng.uniform(0.05, 0.2), wrap=True)
        at += rng.uniform(0.5, 1.5)
    return out


# --- single sounds from a place ------------------------------------------------

def drop(rng, v):
    """One drop into still water."""
    out = silence(0.7)
    f0 = rng.uniform(650, 1100)
    for at, share in ((0.02, 1.0), (rng.uniform(0.13, 0.22), 0.25)):
        ring = tone(0.14, lambda t: f0 * (1 + 0.9 * min(1.0, t / 0.05)))
        ring = [s * math.exp(-34.0 * i / RATE) for i, s in enumerate(ring)]
        mix(out, int(at * RATE), fade(ring, 0.004, 0.02), share)
    return fade(out, 0.005, 0.2)


def gust(rng, v):
    """One gust passing."""
    n = int((3.4 + 0.5 * v) * RATE)
    top = (900, 650, 1300)[v]
    air = high(sweep_low(noise(n, rng), lambda t: 180 + top * math.sin(math.pi * t) ** 2), 100)
    return fade([s * math.sin(math.pi * i / n) ** 2 for i, s in enumerate(air)], 0.3, 0.6)


def frog(rng, v):
    """A frog: two or three rattling calls."""
    out = silence(1.3)
    base = (150.0, 190.0, 125.0)[v]
    body = (850, 1150, 700)[v]
    at = 0.03
    for _ in range(2 + v % 2):
        length = rng.uniform(0.16, 0.24)
        call = voiced(length, rng, lambda t: base * (1 + 0.25 * t / length), [(body, 6, 1.0), (body * 2.1, 8, 0.3)],
                      rough=0.95, rough_hz=rng.uniform(32, 44))
        mix(out, int(at * RATE), fade(call, 0.03, 0.08), 1.0)
        at += length + rng.uniform(0.14, 0.26)
    return fade(out, 0.01, 0.1)


def thunder(rng, v):
    """Thunder a long way off: no crack, only the rolling."""
    n = int((5.0 + v) * RATE)
    roll = sweep_low(noise(n, rng), lambda t: 340 - 240 * t)
    bumps = [rng.uniform(0.05, 0.55) for _ in range(5)]
    out = []
    for i, s in enumerate(high(roll, 45)):
        t = i / n
        env = sum(math.exp(-((t - b) / 0.07) ** 2) * (1 - b) for b in bumps) + 0.25 * math.sin(math.pi * t)
        out.append(s * env * math.exp(-1.6 * t))
    return fade(out, 0.4, 1.8)


# name -> (maker, seconds, rate, loudness). A maker of noise cross-fades its own seam. Lengths differ on purpose, so
# that two layers never come round together.
LOOPS = {
    'chimes': (chimes, 14.0, 24000, LOOP_DB),
    'sea': (sea, 21.0, 16000, LOOP_DB),
    'waves': (waves, 19.0, 16000, LOOP_DB),
    'storm': (storm, 17.0, 16000, LOOP_DB + 2),
    'rain': (rain, 11.0, 24000, LOOP_DB),
    'night': (night, 13.0, 24000, LOOP_DB - 4),
    'night_air': (night_air, 15.0, 16000, LOOP_DB - 6),
    'snowfall': (snowfall, 15.0, 16000, LOOP_DB - 8),
    'leaves': (leaves, 12.0, 24000, LOOP_DB - 2),
    'reeds': (reeds, 16.0, 24000, LOOP_DB - 2),
}

# name -> (maker, how many variants, loudness, rate)
PLACED = {
    'drop': (drop, 3, EVENT_DB - 2, 24000),
    'gust': (gust, 3, EVENT_DB - 4, 16000),
    'frog': (frog, 3, EVENT_DB - 2, 24000),
    'thunder': (thunder, 2, EVENT_DB, 16000),
}


# name -> (maker, how many variants, loudness)
SHORT = {
    'enter': (enter, 3, EVENT_DB - 2),
    'sun': (sun, 1, EVENT_DB - 1),
    'bubble': (bubble, 4, EVENT_DB),
    'chime': (chime, 3, EVENT_DB),
    'creature': (creature, 3, EVENT_DB),
    'voice_roar': (roar, 2, EVENT_DB),
    'voice_growl': (growl, 2, EVENT_DB),
    'voice_hiss': (hiss, 2, EVENT_DB - 4),
    'voice_squeak': (squeak, 2, EVENT_DB - 2),
    'fx_soft': (fx_soft, 3, EVENT_DB),
    'fx_wood': (fx_wood, 3, EVENT_DB),
    'fx_stone': (fx_stone, 3, EVENT_DB),
    'fx_metal': (fx_metal, 3, EVENT_DB),
    'fx_whoosh': (fx_whoosh, 3, EVENT_DB),
    'world_blow': (world_blow, 2, EVENT_DB),
}


def build_silk(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    rate = 16000
    events = {
        'seal_strike': (seal_strike, 2, -30.0),
        'paper_wind': (paper_wind, 1, -23.0),
        'brush_stroke': (brush_stroke, 4, -27.0),
        'jade_crack': (jade_crack, 1, -32.0),
        'jade_break': (jade_break, 1, -23.0),
        'colour_comes': (colour_comes, 1, -23.0),
    }
    for name, (maker, count, db) in events.items():
        for v in range(count):
            label = f'{name}_{v + 1}' if count > 1 else name
            buf = resample(maker(rng_for(label), v), RATE, rate)
            write_wav(os.path.join(out_dir, label + '.wav'), level(buf, db, rate, window=0.2), rate)
    tail = resample(paper_wind_tail(rng_for('paper_wind_tail'), 3.2), RATE, rate, wrap=True)
    tail = best_seam(tail, rate)
    write_wav(os.path.join(out_dir, 'paper_wind_tail.wav'), level(tail, -35.0, rate), rate)


def build(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    for name, (maker, count, db) in SHORT.items():
        for v in range(count):
            label = f'{name}_{v + 1}'
            buf = maker(rng_for(label), v)
            write_wav(os.path.join(out_dir, label + '.wav'), level(buf, db, window=0.1))
    for name, (maker, count, db, rate) in PLACED.items():
        for v in range(count):
            label = f'{name}_{v + 1}'
            buf = resample(maker(rng_for(label), v), RATE, rate)
            write_wav(os.path.join(out_dir, label + '.wav'), level(buf, db, rate, window=0.3), rate)
    for name, (maker, seconds, rate, db) in LOOPS.items():
        buf = best_seam(resample(maker(rng_for(name), seconds), RATE, rate, wrap=True), rate)
        write_wav(os.path.join(out_dir, name + '.wav'), level(buf, db, rate), rate)
    build_silk(out_dir)


if __name__ == '__main__':
    args = [arg for arg in sys.argv[1:] if arg != '--silk']
    render = build_silk if '--silk' in sys.argv[1:] else build
    render(args[0] if args else 'pico/app/src/main/assets/audio')
