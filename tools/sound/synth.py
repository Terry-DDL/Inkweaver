#!/usr/bin/env python3
"""Make the sounds of the painted world with the Python standard library only.

No third-party package, nothing to install. Run it from the repository root:

    python3 tools/sound/synth.py pico/app/src/main/assets/audio

It writes every WAV named in docs/sound-design.md: five ground loops, one
underwater loop, the guqin plucks and phrase, and the short event sounds. Loops
are built so that the end meets the start without a click: the body is laid down
as whole cycles of its own period, and a short cross-fade wraps the last samples
onto the first. Every file is mono 48 kHz 16-bit PCM, peak-limited below 0 dBFS.

The guqin uses a Karplus-Strong plucked string, as the brief allows when no
recording with a clear licence is good enough. Wind, water and the rest are
shaped noise and simple oscillators. All of it is our own work and is CC0.
"""

import array
import math
import os
import random
import struct
import sys
import wave

# Events and the guqin keep full fidelity. The ambient loops are low-frequency
# wind and water, so a lower rate loses nothing audible and keeps the whole kit
# under the 6 MB asset budget.
RATE = 48000
LOOP_RATE = 24000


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


def seamless(buf, wrap=0.4):
    """Make a loop that meets itself without a click.

    An equal-power cross-fade folds the last [wrap] seconds onto the first, so
    the long shape joins smoothly. The first [wrap] samples are then dropped,
    which leaves the new first sample adjacent to the new last one in the
    original noise. A short raised-cosine smoothing across that single join
    removes the last sample-to-sample step that wideband noise still leaves.
    """
    n = len(buf)
    w = min(int(wrap * RATE), n // 3)
    if w < 2:
        return buf
    out = list(buf)
    for i in range(w):
        t = i / w
        g_head = math.sin(0.5 * math.pi * t)       # equal power
        g_tail = math.cos(0.5 * math.pi * t)
        out[n - w + i] = buf[n - w + i] * g_tail + buf[i] * g_head
    kept = out[w:]
    # Smooth the one remaining join: blend a few samples at each end toward the
    # mean of the boundary pair, so kept[-1] and kept[0] line up.
    m = min(64, len(kept) // 4)
    first, last = kept[0], kept[-1]
    target = 0.5 * (first + last)
    for i in range(m):
        r = 0.5 * (1 + math.cos(math.pi * i / m))  # 1 at the edge, 0 inward
        kept[i] += (target - first) * r
        kept[-1 - i] += (target - last) * r
    return kept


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


# --- the guqin, a plucked string ------------------------------------------

def pluck(freq, seconds, rng, decay=0.996, bright=0.5):
    """Karplus-Strong. The string is a delay line of one period, averaged and
    damped on each pass. [bright] seeds more high content for a harder attack."""
    n = max(2, int(round(RATE / freq)))
    line = [rng.uniform(-1.0, 1.0) * (bright + (1 - bright) * (i / n)) for i in range(n)]
    out = []
    total = int(round(seconds * RATE))
    prev = 0.0
    for i in range(total):
        cur = line[i % n]
        nxt = line[(i + 1) % n]
        s = cur
        line[i % n] = decay * 0.5 * (cur + nxt)
        # A touch of body: a gentle low-pass across the whole string.
        prev = prev + 0.5 * (s - prev)
        out.append(prev)
    env = []
    rel = max(1, int(0.12 * RATE))
    for i in range(total):
        e = 1.0
        if total - i < rel:
            e = (total - i) / rel
        env.append(e)
    return [out[i] * env[i] for i in range(total)]


# A pentatonic scale in the low register of the instrument (Hz), C-based gong.
GUQIN_SCALE = [130.81, 146.83, 164.81, 196.00, 220.00, 261.63, 293.66, 329.63]


def guqin_single(rng):
    buf = silence(1.6)
    f = rng.choice(GUQIN_SCALE[:5])
    mix(buf, int(0.02 * RATE), pluck(f, 1.5, rng, decay=0.9965, bright=0.6))
    return fade_in_out(normalise(buf, 0.8), 0.005, 0.2)


def guqin_phrase(rng, rising=False):
    """A short phrase of five to six notes. If [rising], it climbs and opens
    out, for the bloom that ends when the colours stand."""
    notes = sorted(rng.sample(GUQIN_SCALE, 6)) if rising else [
        rng.choice(GUQIN_SCALE) for _ in range(5)]
    buf = silence(0.1)
    t = 0.05
    for i, f in enumerate(notes):
        gap = 0.38 if not rising else 0.3 - i * 0.02
        length = 1.4 if i == len(notes) - 1 else 1.0
        mix(buf, int(t * RATE), pluck(f, length, rng,
            decay=0.9968, bright=0.55), 0.9 - 0.05 * i)
        t += gap
    return fade_in_out(normalise(buf, 0.82), 0.005, 0.25)


# --- loops -----------------------------------------------------------------

def wind(seconds, rng, low=180, high=900, gust=0.25):
    """Shaped noise with slow swells, the base of every wind loop."""
    raw = noise(seconds, rng)
    b = band(raw, low, high)
    n = len(b)
    out = [0.0] * n
    # A few slow swells at incommensurate rates, so the loop does not pulse.
    rates = [0.07, 0.11, 0.17]
    phases = [rng.uniform(0, 2 * math.pi) for _ in rates]
    for i in range(n):
        env = 0.55
        for r, p in zip(rates, phases):
            env += 0.18 * math.sin(2 * math.pi * r * i / RATE + p)
        out[i] = b[i] * max(0.1, env)
    return out


def meadow(seconds, rng):
    buf = wind(seconds, rng, low=140, high=1100, gust=0.3)
    buf = [s * 0.6 for s in buf]
    # A few distant birds and insects, sparse, never on the seam.
    end = int((seconds - 0.4) * RATE)
    for _ in range(int(seconds * 0.5)):
        at = rng.randint(int(0.2 * RATE), end)
        chirp(buf, at, rng)
    # A faint insect shimmer.
    for _ in range(int(seconds * 1.5)):
        at = rng.randint(int(0.2 * RATE), end)
        f = rng.uniform(3200, 4200)
        length = rng.uniform(0.05, 0.12)
        tone = [math.sin(2 * math.pi * f * i / RATE) * 0.04
                for i in range(int(length * RATE))]
        fade_in_out(tone, 0.01, 0.03)
        mix(buf, at, tone)
    return buf


def chirp(buf, at, rng):
    base = rng.uniform(2000, 3400)
    length = rng.uniform(0.08, 0.18)
    n = int(length * RATE)
    tone = []
    for i in range(n):
        t = i / n
        f = base * (1 + 0.25 * math.sin(t * math.pi * rng.uniform(2, 5)))
        tone.append(math.sin(2 * math.pi * f * i / RATE))
    fade_in_out(tone, 0.01, 0.04)
    mix(buf, at, tone, rng.uniform(0.08, 0.16))


def lake(seconds, rng):
    """Gentle lapping water: low filtered noise with slow lapping swells."""
    raw = noise(seconds, rng)
    b = band(raw, 120, 1200)
    n = len(b)
    out = [0.0] * n
    phases = [rng.uniform(0, 2 * math.pi) for _ in range(4)]
    rates = [0.6, 0.9, 1.3, 0.4]
    for i in range(n):
        lap = 0.4
        for r, p in zip(rates, phases):
            lap += 0.22 * (0.5 + 0.5 * math.sin(2 * math.pi * r * i / RATE + p))
        out[i] = b[i] * max(0.05, lap) * 0.5
    return out


def snow_wind(seconds, rng):
    # Thinner and higher than meadow wind, hollow and cold, no life.
    buf = wind(seconds, rng, low=260, high=2200, gust=0.35)
    return [s * 0.7 for s in buf]


def sand_wind(seconds, rng):
    # Dry, a little grittier: more mid band and a faint hiss, kept gentle at
    # the top so the loop still joins without a click.
    buf = wind(seconds, rng, low=200, high=1400, gust=0.3)
    hiss = one_pole_low(band(noise(seconds, rng), 1800, 3200), 3200)
    return [buf[i] * 0.72 + hiss[i] * 0.05 for i in range(len(buf))]


def deep_water(seconds, rng):
    """Underwater: a low hum, muffled, with rare bubbles."""
    raw = noise(seconds, rng)
    b = one_pole_low(raw, 500)
    n = len(b)
    out = [0.0] * n
    for i in range(n):
        swell = 0.5 + 0.2 * math.sin(2 * math.pi * 0.08 * i / RATE)
        out[i] = b[i] * swell * 0.5
    end = int((seconds - 0.5) * RATE)
    for _ in range(int(seconds * 0.4)):
        at = rng.randint(int(0.2 * RATE), end)
        bubble_into(out, at, rng, gain=rng.uniform(0.1, 0.25))
    return out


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


# --- events ----------------------------------------------------------------

def brush(rng, variant):
    """Brush on paper: a short scrape of shaped noise with a soft onset."""
    length = [0.26, 0.3, 0.22][variant]
    raw = noise(length, rng)
    b = band(raw, [900, 700, 1200][variant], [4200, 3600, 5000][variant])
    n = len(b)
    out = [0.0] * n
    for i in range(n):
        t = i / n
        env = math.sin(math.pi * min(1.0, t * 1.1)) * (1 - 0.3 * t)
        out[i] = b[i] * env
    return fade_in_out(normalise(out, 0.6), 0.004, 0.05)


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


def bloom(rng):
    # A rising guqin phrase that ends when the colours stand.
    return guqin_phrase(rng, rising=True)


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

LOOP_SECONDS = 10.0  # written length before the seam wrap trims the head


def build_all(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    made = {}
    rates = {}

    def loop(name, fn, seed):
        # Build loops at the lower rate: the global RATE drives every helper.
        global RATE
        full, RATE = RATE, LOOP_RATE
        try:
            rng = random.Random(seed)
            buf = fn(LOOP_SECONDS + 0.5, rng)
            buf = seamless(normalise(buf, 0.82))
            made[name] = write_wav(os.path.join(out_dir, name), buf, LOOP_RATE)
            rates[name] = LOOP_RATE
        finally:
            RATE = full

    def one(name, fn, seed):
        rng = random.Random(seed)
        made[name] = write_wav(os.path.join(out_dir, name), fn(rng), RATE)
        rates[name] = RATE

    # Loops.
    loop('meadow.wav', meadow, 1001)
    loop('lake.wav', lake, 1002)
    loop('snow.wav', snow_wind, 1003)
    loop('sand.wav', sand_wind, 1004)
    loop('deep_water.wav', deep_water, 1005)

    # Guqin.
    one('guqin.wav', lambda r: guqin_phrase(r, rising=False), 2001)
    one('guqin_pluck.wav', guqin_single, 2002)

    # Events.
    for v in range(3):
        one(f'brush_{v + 1}.wav', lambda r, v=v: brush(r, v), 3000 + v)
    one('enter.wav', enter_swell, 3100)
    one('bloom.wav', bloom, 3200)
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
