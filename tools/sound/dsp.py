"""Small signal helpers for the sound scripts. Python standard library only."""

import array
import cmath
import math
import random
import wave

RATE = 24000  # everything synthesised is made at this rate


def read_wav(path):
    with wave.open(path, 'rb') as w:
        assert w.getnchannels() == 1 and w.getsampwidth() == 2, path
        rate = w.getframerate()
        data = array.array('h', w.readframes(w.getnframes()))
    return rate, [s / 32768.0 for s in data]


def write_wav(path, buf, rate=RATE):
    data = array.array('h', (int(max(-1.0, min(1.0, s)) * 32767) for s in buf))
    with wave.open(path, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(data.tobytes())


def silence(seconds, rate=RATE):
    return [0.0] * int(round(seconds * rate))


def noise(n, rng):
    return [rng.uniform(-1.0, 1.0) for _ in range(n)]


def mix(into, at, samples, gain=1.0, wrap=False):
    """Add samples at an offset. With wrap the tail comes round to the start, so a loop stays a loop."""
    n = len(into)
    if not wrap and at + len(samples) > n:
        into.extend([0.0] * (at + len(samples) - n))
        n = len(into)
    for i, s in enumerate(samples):
        into[(at + i) % n] += s * gain


def low(buf, cutoff, rate=RATE, wrap=False):
    a = 1.0 - math.exp(-2 * math.pi * cutoff / rate)
    prev = 0.0
    if wrap:  # warm the filter with the end of the loop
        for s in buf[-rate:]:
            prev += a * (s - prev)
    out = []
    for s in buf:
        prev += a * (s - prev)
        out.append(prev)
    return out


def high(buf, cutoff, rate=RATE, wrap=False):
    return [s - l for s, l in zip(buf, low(buf, cutoff, rate, wrap))]


def band(buf, lo, hi, rate=RATE, wrap=False):
    return high(low(buf, hi, rate, wrap), lo, rate, wrap)


def sweep_low(buf, cutoff_at, rate=RATE):
    """A two-pole low pass whose cutoff follows cutoff_at(t), t from 0 to 1."""
    n = len(buf)
    a1 = a2 = a = 0.0
    out = []
    for i, s in enumerate(buf):
        if i % 64 == 0:
            a = 1.0 - math.exp(-2 * math.pi * cutoff_at(i / n) / rate)
        a1 += a * (s - a1)
        a2 += a * (a1 - a2)
        out.append(a2)
    return out


def resonate(buf, freq, q, rate=RATE):
    """A band-pass resonator."""
    w = 2 * math.pi * freq / rate
    alpha = math.sin(w) / (2 * q)
    b0, a0, a1, a2 = alpha, 1 + alpha, -2 * math.cos(w), 1 - alpha
    x1 = x2 = y1 = y2 = 0.0
    out = []
    for x in buf:
        y = (b0 * (x - x2) - a1 * y1 - a2 * y2) / a0
        x2, x1, y2, y1 = x1, x, y1, y
        out.append(y)
    return out


def fade(buf, attack, release, rate=RATE):
    """Raised-cosine ends, so nothing starts or stops hard."""
    n = len(buf)
    a = min(n, max(1, int(attack * rate)))
    r = min(n, max(1, int(release * rate)))
    out = list(buf)
    for i in range(a):
        out[i] *= 0.5 - 0.5 * math.cos(math.pi * i / a)
    for i in range(r):
        out[n - 1 - i] *= 0.5 - 0.5 * math.cos(math.pi * i / r)
    return out


def loopify(buf, overlap, rate=RATE):
    """Cross-fade the last `overlap` seconds onto the first (equal power): the wrap cannot be heard."""
    k = int(overlap * rate)
    body = buf[:len(buf) - k]
    for i in range(k):
        t = (i + 0.5) / k * math.pi / 2
        body[i] = body[i] * math.sin(t) + buf[len(body) + i] * math.cos(t)
    return body


def best_seam(buf, rate=RATE):
    """Turn a loop round so that its wrap falls in an even, ordinary stretch. The loop itself is unchanged."""
    w = int(0.05 * rate)
    power = [sum(s * s for s in buf[i:i + w]) / w for i in range(0, len(buf) - w + 1, w)]
    mean = sum(power) / len(power)

    def unevenness(k):
        before, after = power[k - 1] + 1e-12, power[k] + 1e-12
        return abs(math.log(after / before)) + 0.3 * abs(math.log(after / mean))

    at = min(range(1, len(power)), key=unevenness) * w
    return buf[at:] + buf[:at]


def resample(buf, src, dst, wrap=False):
    """Windowed-sinc resampling."""
    if src == dst:
        return list(buf)
    n = len(buf)
    out_n = int(round(n * dst / src))
    cut = min(1.0, dst / src) * 0.94
    half = int(math.ceil(8 / cut))
    step = src / dst
    cache = {}
    out = []
    for i in range(out_n):
        pos = i * step
        base = int(pos)
        frac = round(pos - base, 3)
        taps = cache.get(frac)
        if taps is None:
            taps = []
            for k in range(-half + 1, half + 1):
                x = k - frac
                sinc = cut if x == 0 else math.sin(math.pi * cut * x) / (math.pi * x)
                taps.append(sinc * (0.5 + 0.5 * math.cos(math.pi * max(-1.0, min(1.0, x / half)))))
            cache[frac] = taps
        v = 0.0
        j = base - half + 1
        for t in taps:
            if wrap:
                v += t * buf[j % n]
            elif 0 <= j < n:
                v += t * buf[j]
            j += 1
        out.append(v)
    return out


def _fft(a, inverse=False):
    n = len(a)
    j = 0
    for i in range(1, n):
        bit = n >> 1
        while j & bit:
            j ^= bit
            bit >>= 1
        j |= bit
        if i < j:
            a[i], a[j] = a[j], a[i]
    size = 2
    while size <= n:
        step = cmath.exp((2j if inverse else -2j) * math.pi / size)
        for start in range(0, n, size):
            w = 1 + 0j
            for k in range(start, start + size // 2):
                u = a[k]
                v = a[k + size // 2] * w
                a[k] = u + v
                a[k + size // 2] = u - v
                w *= step
        size *= 2
    return a


def denoise(buf, strength=1.6, floor=0.16):
    """Spectral subtraction of the steady hiss, learnt from the quietest tenth of the frames."""
    size, hop = 512, 128
    win = [0.5 - 0.5 * math.cos(2 * math.pi * i / size) for i in range(size)]
    pad = [0.0] * size + list(buf) + [0.0] * size
    frames = []
    for start in range(0, len(pad) - size + 1, hop):
        frames.append((start, _fft([complex(pad[start + i] * win[i], 0) for i in range(size)])))
    real = [f for f in frames if size <= f[0] <= len(buf)] or frames
    ranked = sorted(real, key=lambda f: sum(abs(v) ** 2 for v in f[1]))
    quiet = ranked[:max(3, len(ranked) // 10)]
    profile = [sum(abs(f[1][k]) for f in quiet) / len(quiet) for k in range(size)]
    out = [0.0] * len(pad)
    last = [1.0] * size
    for start, spec in frames:
        for k in range(size):
            m = abs(spec[k])
            g = max(floor, 1.0 - strength * profile[k] / m) if m > 0 else floor
            last[k] = 0.5 * last[k] + 0.5 * g  # smoothed over time, so no warbling
            spec[k] *= last[k]
        frame = _fft(spec, inverse=True)
        for i in range(size):
            out[start + i] += frame[i].real / size * win[i] / 1.5
    return out[size:size + len(buf)]


def loudness(buf, rate=RATE, window=None):
    """RMS in dB with the rumble weighted away; with a window, that of its loudest stretch."""
    w = high(high(buf, 150, rate), 150, rate)
    size = len(w) if window is None else min(len(w), max(1, int(window * rate)))
    step = max(1, size // 4)
    best = 1e-12
    for start in range(0, max(1, len(w) - size + 1), step):
        part = w[start:start + size]
        best = max(best, sum(s * s for s in part) / len(part))
    return 10 * math.log10(best)


def level(buf, target_db, rate=RATE, window=None, ceiling_db=-3.0):
    """Bring the felt loudness to target_db, never letting the peak pass the ceiling."""
    gain = 10 ** ((target_db - loudness(buf, rate, window)) / 20)
    peak = max(abs(s) for s in buf) or 1.0
    gain = min(gain, 10 ** (ceiling_db / 20) / peak)
    return [s * gain for s in buf]


def rng_for(name):
    return random.Random('inkweaver:' + name)
