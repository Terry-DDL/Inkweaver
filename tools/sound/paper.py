"""The paper of the silk passage, layered from recordings (IW-237). Run through refine.py:

    python3 tools/sound/refine.py --paper SOURCE_DIR pico/app/src/main/assets/audio

SOURCE_DIR holds fs_<freesound id>.wav, each the site's HQ preview of that sound turned to mono 24 kHz 16-bit
(ffmpeg -i fs_<id>.mp3 -ac 1 -ar 24000 -c:a pcm_s16le fs_<id>.wav), and the kit's recorded brush_1..3.wav.
No noise is made here: every sample that is heard comes from a recording.
"""

import math
import os

from dsp import best_seam, denoise, fade, high, level, loopify, low, mix, read_wav, resample, rng_for, write_wav

RATE = 24000
SHEETS = ('753282', '580586', '112579')  # parchment unrolled, a paper map unrolled, heavy parchment handled
RUB = '503663'                            # parchment sliding, one long take


def load(src, name):
    rate, buf = read_wav(os.path.join(src, name + '.wav'))
    assert rate == RATE, name
    return buf


def soft(buf, top=8500, bottom=140):
    """No rumble, no edge, and the sharpest crackles held in, so that a near sheet does not snap."""
    buf = low(high(high(buf, bottom), bottom), top)
    size = sorted(abs(s) for s in buf)[int(0.995 * (len(buf) - 1))] or 1.0
    return [size * math.tanh(s / size) for s in buf]


def moves(buf, shortest=0.22, longest=1.4):
    """The separate movements of a sheet in a take: stretches that stand well above its quiet."""
    size = RATE // 100
    env = [math.sqrt(sum(s * s for s in buf[i:i + size]) / size) for i in range(0, len(buf) - size, size)]
    ranked = sorted(env)
    gate = max(ranked[len(ranked) // 10] * 6, ranked[len(ranked) * 9 // 10] * 0.16)
    found, start, last = [], None, 0
    for i, e in enumerate(env + [0.0] * 8):
        if e > gate:
            start = i if start is None else start
            last = i
        if start is not None and (i - last > 6 or i - start >= longest * 100):
            if (last - start) / 100 >= shortest:
                found.append(buf[max(0, start - 3) * size:(last + 6) * size])
            start = None
    return found


class Pool:
    """Movements dealt like cards: none comes back before all have been used, each a little slower, as a larger sheet."""

    def __init__(self, src, name):
        self.rng = rng_for(name)
        self.all = [soft(m) for take in SHEETS for m in moves(load(src, 'fs_' + take))]
        self.left = []

    def draw(self, seconds, speed=0.86):
        if not self.left:
            self.left = list(self.all)
            self.rng.shuffle(self.left)
        buf = self.left.pop()
        speed *= self.rng.uniform(0.94, 1.06)
        buf = resample(buf, RATE, int(round(RATE / speed)))[:int(seconds * RATE)]
        return level(fade(buf, min(0.06, seconds / 5), min(0.3, len(buf) / RATE / 2.5)), -24.0, RATE, window=0.2)


def rub(src, at, seconds):
    """The soft slide under the crackles."""
    take = denoise(load(src, 'fs_' + RUB), 1.3)
    buf = soft(take[int(at * RATE):int((at + seconds) * RATE)], 5200, 180)
    return level(buf, -33.0, RATE, window=0.3)


def canvas(seconds):
    return [0.0] * int(seconds * RATE)


def lay(out, at, samples, gain=1.0):
    start = int(at * RATE)
    mix(out, start, samples[:max(0, len(out) - start)], gain)


def wind(pool, src):
    """6.4 s: slow, fast, soft. The turns come closer together as the winding gets faster."""
    out = canvas(6.4)
    lay(out, 0, fade(rub(src, 1.0, 6.4), 1.2, 1.6))
    at = 0.05
    while at < 5.9:
        speed = math.sin(math.pi * at / 6.4) ** 1.6
        gap = 1.0 - 0.74 * speed
        lay(out, at, pool.draw(min(1.1, gap * 1.9), 0.82 + 0.2 * speed), 0.45 + 0.55 * speed)
        at += gap * pool.rng.uniform(0.85, 1.15)
    return fade(out, 0.15, 0.8)


def wind_tail(pool, src):
    """A quiet loop for a longer wait: the slide, and a few slow turns that run round the joint."""
    out = loopify(rub(src, 8.0, 3.7), 0.5)
    at = 0.1
    while at < 3.0:
        move = pool.draw(0.9, 0.8)
        mix(out, int(at * RATE), move, 0.55, wrap=True)
        at += pool.rng.uniform(0.65, 0.95)
    return out


def turns(pool, src, seconds, at_times, gains, speed, rub_at):
    out = canvas(seconds)
    lay(out, 0, fade(rub(src, rub_at, seconds), seconds / 5, seconds / 3))
    for at, gain in zip(at_times, gains):
        lay(out, at, pool.draw(min(1.0, seconds - at), speed), gain)
    return fade(out, 0.03, seconds / 6)


def knock(src, take, at, seconds, top):
    buf = load(src, 'fs_' + take)
    peak = max(range(len(buf)), key=lambda i: abs(buf[i])) if at is None else int(at * RATE)
    start = max(0, peak - RATE // 100)
    buf = low(low(buf[start:start + int(seconds * RATE)], top), top)
    size = max(abs(s) for s in buf)
    return fade([s / size for s in buf], 0.004, seconds / 2)


def seal(pool, src, take):
    """A stone set down on paper on wood, and the small lift of the paper as it comes off again."""
    out = canvas(0.7)
    lay(out, 0.0, knock(src, take, None, 0.22, 3200), 0.34)  # the stone
    lay(out, 0.0, knock(src, '146977', None, 0.3, 800), 0.30)  # the table
    lay(out, 0.0, pool.draw(0.16, 1.0), 0.8)  # the paper pressed
    lay(out, 0.27, pool.draw(0.4, 1.05), 0.55)  # and lifting
    return fade(out, 0.004, 0.15)


def stroke(pool, src, v):
    """The recorded brush drawn out: two different takes, slowed, the second coming up inside the first."""
    seconds = (1.0, 1.3, 1.7, 2.1)[v]
    out = canvas(seconds)
    first, second = ((1, 2), (2, 3), (3, 1), (1, 3))[v]
    for n, at in ((first, 0.0), (second, seconds * 0.38)):
        take = load(src, f'brush_{n}')
        span = seconds * 0.62
        speed = max(0.55, min(0.85, len(take) / RATE / span))
        take = resample(take, RATE, int(round(RATE / speed)))[:int(span * RATE)]
        lay(out, at, fade(take, span * 0.2, span * 0.45), 1.0)
    out = low(out, 6000)
    lay(out, 0, fade(rub(src, 3.0 + 2.2 * v, seconds), seconds * 0.3, seconds * 0.5), 0.45)
    return fade(out, 0.08, seconds * 0.3)


def build_paper(src, dst):
    def save(name, buf, db):
        write_wav(os.path.join(dst, name + '.wav'), level(buf, db, RATE, window=0.2), RATE)

    pool = Pool(src, 'paper')
    save('paper_wind', wind(pool, src), -23.0)
    save('paper_wind_tail', best_seam(wind_tail(pool, src), RATE), -31.0)
    save('paper_unwind', turns(pool, src, 3.0, (0.0, 0.34, 0.75, 1.3, 2.0), (1.0, 0.9, 0.75, 0.6, 0.45), 0.9, 11.0), -24.0)
    save('scroll_unroll', turns(pool, src, 2.0, (0.0, 0.3, 0.65, 1.1), (0.7, 1.0, 0.8, 0.55), 0.84, 5.0), -25.0)
    roll = turns(pool, src, 1.6, (0.0, 0.4, 0.72, 0.98, 1.18), (0.55, 0.7, 0.8, 0.9, 0.75), 0.95, 13.0)
    lay(roll, 1.36, knock(src, '146977', None, 0.2, 500), 0.06)
    save('scroll_roll', roll, -25.0)
    down = canvas(0.5)
    lay(down, 0.0, knock(src, '146977', None, 0.3, 1000), 0.16)
    lay(down, 0.01, pool.draw(0.45, 0.9))
    save('scroll_lay', fade(down, 0.004, 0.2), -27.0)
    save('sheet_open', turns(pool, src, 1.6, (0.0, 0.45, 0.9), (0.8, 1.0, 0.5), 0.8, 9.0), -25.0)
    for v, take in enumerate(('422754', '369981')):
        save(f'seal_strike_{v + 1}', seal(pool, src, take), -27.0)
    for v in range(4):
        save(f'brush_stroke_{v + 1}', stroke(pool, src, v), -27.0)
    print('movements in the sheet takes:', len(pool.all))
