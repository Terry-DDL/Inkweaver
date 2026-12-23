#!/usr/bin/env python3
"""Make the sounds of the painted world with the Python standard library only.

No third-party package, nothing to install. Run it from the repository root:

    python3 tools/sound/synth.py pico/app/src/main/assets/audio

It writes only the five short event sounds that are still synthesised:
enter, return, bubble, chime and creature. The ground loops, the guqin
(guqin, bloom, guqin_pluck) and the brush are now real recordings (see
docs/sound-credits.md) and are not generated here. Every synthesised file is
mono 48 kHz 16-bit PCM, peak-limited below 0 dBFS, and is our own work
under CC0.
"""

import array
import math
import os
import random
import sys
import wave

# The event sounds keep full fidelity.
RATE = 48000


# --- small signal helpers -------------------------------------------------

def silence(seconds):
    return [0.0] * int(round(seconds * RATE))


def mix(into, start, samples, gain=1.0):
    """Add samples into a buffer at a sample offset, growing it if needed."""
    end = start + len(samples)
    if end > len(into):
        into.extend([0.0] * (end - len(into)))
    for i, s in enumerate(samples):
        into[start + i] += s * gain


def normalise(buf, peak=0.89):
    hi = max((abs(s) for s in buf), default=0.0)
    if hi < 1e-9:
        return buf
    k = peak / hi
    return [s * k for s in buf]


def soft_clip(buf, ceiling=0.95):
    """Tanh-style limiter so no sample ever reaches full scale."""
    return [ceiling * math.tanh(s / ceiling) for s in buf]


def fade_in_out(buf, attack=0.02, release=0.05):
    n = len(buf)
    a = max(1, int(attack * RATE))
    r = max(1, int(release * RATE))
    for i in range(min(a, n)):
        buf[i] *= i / a
    for i in range(min(r, n)):
        buf[n - 1 - i] *= i / r
    return buf


def one_pole_low(buf, cutoff):
    dt = 1.0 / RATE
    rc = 1.0 / (2 * math.pi * cutoff)
    a = dt / (rc + dt)
    out = [0.0] * len(buf)
    prev = 0.0
    for i, s in enumerate(buf):
        prev += a * (s - prev)
        out[i] = prev
    return out


def one_pole_high(buf, cutoff):
    low = one_pole_low(buf, cutoff)
    return [buf[i] - low[i] for i in range(len(buf))]


def band(buf, low, high):
    return one_pole_high(one_pole_low(buf, high), low)


def noise(seconds, rng):
    return [rng.uniform(-1.0, 1.0) for _ in range(int(round(seconds * RATE)))]


def write_wav(path, buf, rate=RATE):
    buf = soft_clip(buf)
    data = array.array('h', (int(max(-1.0, min(1.0, s)) * 32767) for s in buf))
    with wave.open(path, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(data.tobytes())
    return len(buf)


# --- events ----------------------------------------------------------------

def bubble_into(buf, at, rng, gain=0.3):
    length = rng.uniform(0.08, 0.16)
    n = int(length * RATE)
    f0 = rng.uniform(300, 600)
    tone = []
    for i in range(n):
        t = i / n
        f = f0 * (1 + 2.0 * t)  # a rising blip, as a bubble climbs
        tone.append(math.sin(2 * math.pi * f * i / RATE))
    fade_in_out(tone, 0.005, 0.03)
    mix(buf, at, tone, gain)


def enter_swell(rng):
    """Ink spreading: a low swell that rises and settles."""
    seconds = 2.2
    n = int(seconds * RATE)
    out = [0.0] * n
    for f, g in [(60, 0.5), (90, 0.3), (120, 0.2), (180, 0.12)]:
        for i in range(n):
            out[i] += math.sin(2 * math.pi * f * i / RATE) * g
    low = band(noise(seconds, rng), 80, 600)
    for i in range(n):
        t = i / n
        env = min(1.0, t * 3) * math.exp(-2.2 * max(0.0, t - 0.35))
        out[i] = (out[i] * 0.5 + low[i] * 0.5) * env
    return fade_in_out(normalise(out, 0.8), 0.05, 0.4)


def return_sound(rng):
    """Return: a soft reversed swell, the world folding away."""
    s = enter_swell(rng)
    s = list(reversed(s))
    return fade_in_out(normalise(s, 0.7), 0.3, 0.15)


def soft_bubble(rng):
    buf = silence(0.4)
    bubble_into(buf, int(0.05 * RATE), rng, gain=0.8)
    return fade_in_out(normalise(buf, 0.7), 0.005, 0.1)


def chime(rng):
    """A light chime: two struck partials with a long tail."""
    seconds = 1.8
    n = int(seconds * RATE)
    out = [0.0] * n
    base = 1174.0  # D6
    for mult, g, d in [(1.0, 1.0, 3.0), (2.76, 0.4, 4.0), (5.4, 0.15, 6.0)]:
        for i in range(n):
            t = i / RATE
            out[i] += math.sin(2 * math.pi * base * mult * t) * g * math.exp(-d * t)
    return fade_in_out(normalise(out, 0.7), 0.002, 0.3)


def creature(rng):
    """One friendly creature sound: a short warbling call."""
    buf = silence(0.6)
    at = int(0.05 * RATE)
    n = int(0.4 * RATE)
    base = 700.0
    tone = []
    for i in range(n):
        t = i / n
        f = base * (1 + 0.4 * math.sin(t * math.pi * 3))
        tone.append(math.sin(2 * math.pi * f * i / RATE))
    fade_in_out(tone, 0.02, 0.1)
    mix(buf, at, tone, 0.7)
    return fade_in_out(normalise(buf, 0.7), 0.005, 0.1)


# --- the catalogue ---------------------------------------------------------

def build_all(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    made = {}
    rates = {}

    def one(name, fn, seed):
        rng = random.Random(seed)
        made[name] = write_wav(os.path.join(out_dir, name), fn(rng), RATE)
        rates[name] = RATE

    # Only the five event sounds that are still synthesised are written here.
    # The loops, the guqin (guqin, bloom, guqin_pluck) and the brush are real
    # recordings (see docs/sound-credits.md) and are not generated, so running
    # this script never overwrites them.
    one('enter.wav', enter_swell, 3100)
    one('return.wav', return_sound, 3300)
    one('bubble.wav', soft_bubble, 3400)
    one('chime.wav', chime, 3500)
    one('creature.wav', creature, 3600)
    return made, rates


if __name__ == '__main__':
    out = sys.argv[1] if len(sys.argv) > 1 else 'pico/app/src/main/assets/audio'
    made, rates = build_all(out)
    total = 0
    for name in sorted(made):
        path = os.path.join(out, name)
        size = os.path.getsize(path)
        total += size
        secs = made[name] / rates[name]
        print(f'{name:18s} {rates[name] // 1000:>2d}k  {secs:5.1f}s  '
              f'{size / 1024:7.1f} KiB')
    print(f'{"total":18s}              {total / 1024:7.1f} KiB '
          f'({total / 1_000_000:.2f} MB)')
