#!/usr/bin/env python3
"""Polish the files cut from recordings: rumble and hiss away, soft ends, one felt loudness, smaller where it costs
nothing.

    python3 tools/sound/refine.py SOURCE_DIR pico/app/src/main/assets/audio

SOURCE_DIR holds the first cuts, as committed before this script (git show 467c309:pico/app/src/main/assets/audio/X).
Running it again on the same source gives the same files. Never point it at its own output.

    python3 tools/sound/refine.py --paper SOURCE_DIR pico/app/src/main/assets/audio

makes only the paper, seal and long brush sounds; paper.py says what SOURCE_DIR holds then.
"""

import os
import sys

from dsp import best_seam, denoise, fade, high, level, low, read_wav, resample, rng_for, write_wav
from paper import build_paper
from synth import sun, wet_edge

LOOP_DB = -24.0
EVENT_DB = -20.0

# name -> (rate out, high pass Hz, low pass Hz). The loops keep their seam: every filter runs round the loop.
LOOPS = {
    'meadow': (24000, 90, 9000),
    'lake': (16000, 70, 7000),
    'snow': (16000, 70, 5000),
    'sand': (16000, 70, 5500),
    'deep_water': (16000, 45, 2500),
}

# name -> (high pass, low pass, hiss strength, attack s, release s, loudness)
CUTS = {
    'brush_1': (120, 8000, 1.2, 0.02, 0.15, EVENT_DB - 3),
    'brush_2': (120, 8000, 1.2, 0.02, 0.15, EVENT_DB - 3),
    'brush_3': (120, 8000, 1.2, 0.02, 0.15, EVENT_DB - 3),
    'voice_cat': (150, 9000, 1.4, 0.015, 0.12, EVENT_DB),
    'voice_dog': (90, 8000, 1.4, 0.008, 0.1, EVENT_DB),
    'voice_bird': (400, 9500, 1.4, 0.02, 0.15, EVENT_DB),
    'voice_horse': (90, 8000, 1.4, 0.04, 0.25, EVENT_DB),
    'voice_cow': (60, 6000, 1.4, 0.08, 0.3, EVENT_DB),
}


def clean(src, name, hp, lp, hiss):
    """A recording without rumble and hiss, at the common rate."""
    rate, buf = read_wav(os.path.join(src, name + '.wav'))
    buf = high(high(buf, hp, rate), hp, rate)
    return resample(denoise(low(buf, lp, rate), hiss), rate, 24000)


def guqin(src, dst):
    """Several short phrases and pauses from the one recording, so it never says the same eight seconds twice."""
    def save(name, buf, attack, release, db=EVENT_DB):
        buf = level(fade(buf, attack, release, 24000), db, 24000, window=0.3)
        write_wav(os.path.join(dst, name + '.wav'), buf, 24000)

    pluck = clean(src, 'guqin_pluck', 60, 7000, 1.5)
    # Other strings: the same pluck played faster or slower by steps of the old five-note scale.
    for i, step in enumerate((1.0, 9 / 8, 3 / 4)):
        save(f'guqin_pluck_{i + 1}', resample(pluck, 24000, int(round(24000 / step))), 0.006, 0.5)

    phrase = clean(src, 'guqin', 60, 7000, 1.5)
    save('guqin_1', phrase[:int(3.6 * 24000)], 0.02, 1.2)
    save('guqin_2', phrase[int(3.3 * 24000):], 0.15, 1.6)
    # Two sparse phrases: (when, which string), with air between the notes.
    for n, notes in ((3, ((0.0, 1.0), (1.3, 4 / 3), (2.9, 9 / 8))), (4, ((0.0, 3 / 4), (1.9, 1.0), (2.5, 9 / 8)))):
        out = [0.0] * int(4.8 * 24000)
        for at, step in notes:
            note = fade(resample(pluck, 24000, int(round(24000 / step))), 0.006, 0.6, 24000)
            start = int(at * 24000)
            for i, s in enumerate(note[:len(out) - start]):
                out[start + i] += s * (0.8 if at else 1.0)
        save(f'guqin_{n}', out, 0.006, 1.2)


def far_birds(src, dst):
    """The one bird call heard from across the water: slower or faster, muffled, with a faint answer from the far side."""
    bird = clean(src, 'voice_bird', 400, 6000, 1.6)
    for i, (speed, top) in enumerate(((0.92, 4500), (1.08, 5000), (0.8, 3500))):
        call = low(resample(bird, 24000, int(round(24000 / speed))), top, 24000)
        out = call + [0.0] * int(0.6 * 24000)
        for gap, share in ((0.17, 0.22), (0.41, 0.09)):
            for j, s in enumerate(call):
                out[j + int(gap * 24000)] += share * s
        out = level(fade(out, 0.06, 0.4, 24000), EVENT_DB - 4, 24000, window=0.2)
        write_wav(os.path.join(dst, f'far_bird_{i + 1}.wav'), out, 24000)


def change(src, dst):
    """The change to colour and the way back, its shorter mirror.

    Outward: the wet edge as a wave of sound with a rising guqin phrase coming up inside it. Back: the warm tone goes
    first, the wave runs inward, and one string is left.
    """
    rate = 24000
    phrase = clean(src, 'bloom', 60, 7000, 1.5)
    wave = level(wet_edge(rng_for('bloom'), 7.4), EVENT_DB - 1, rate, window=0.4)
    out = list(wave)
    for i, s in enumerate(fade(phrase, 0.3, 1.5, rate)):
        at = int(1.1 * rate) + i
        if at < len(out):
            out[at] += 0.6 * s
    write_wav(os.path.join(dst, 'bloom.wav'), level(fade(out, 0.05, 1.2, rate), EVENT_DB, rate, window=0.4), rate)

    pluck = clean(src, 'guqin_pluck', 60, 6000, 1.5)
    warm = level(sun(rng_for('sun_back'), 0), EVENT_DB - 6, rate, window=0.3)
    for v, step in enumerate((3 / 4, 2 / 3, 9 / 16)):
        inward = list(reversed(wet_edge(rng_for(f'return_{v + 1}'), 2.8)))
        out = level(inward, EVENT_DB - 2, rate, window=0.4) + [0.0] * int(1.0 * rate)
        for i, s in enumerate(warm[int(1.3 * rate):int(2.9 * rate)]):
            out[i] += s * (1 - i / (1.6 * rate))
        note = level(resample(pluck, rate, int(round(rate / step))), EVENT_DB - 3, rate, window=0.3)
        start = int(1.9 * rate)
        for i, s in enumerate(note[:len(out) - start]):
            out[start + i] += s
        out = level(fade(out, 0.15, 0.6, rate), EVENT_DB - 1, rate, window=0.4)
        write_wav(os.path.join(dst, f'return_{v + 1}.wav'), out, rate)


def loop(src, dst, name):
    out_rate, hp, lp = LOOPS[name]
    rate, buf = read_wav(os.path.join(src, name + '.wav'))
    mean = sum(buf) / len(buf)
    buf = [s - mean for s in buf]
    buf = high(high(buf, hp, rate, wrap=True), hp, rate, wrap=True)
    buf = low(buf, lp, rate, wrap=True)
    buf = resample(buf, rate, out_rate, wrap=True)
    buf = best_seam(buf, out_rate)
    write_wav(os.path.join(dst, name + '.wav'), level(buf, LOOP_DB, out_rate), out_rate)


def cut(src, dst, name):
    hp, lp, hiss, attack, release, db = CUTS[name]
    rate, buf = read_wav(os.path.join(src, name + '.wav'))
    buf = high(high(buf, hp, rate), hp, rate)
    buf = denoise(low(buf, lp, rate), hiss)
    buf = resample(buf, rate, 24000)
    buf = level(fade(buf, attack, release, 24000), db, 24000, window=0.2)
    write_wav(os.path.join(dst, name + '.wav'), buf, 24000)


if __name__ == '__main__':
    if sys.argv[1] == '--paper':
        build_paper(sys.argv[2], sys.argv[3])
        sys.exit()
    source, target = sys.argv[1], sys.argv[2]
    assert os.path.abspath(source) != os.path.abspath(target), 'the source must not be the target'
    for n in LOOPS:
        loop(source, target, n)
    for n in CUTS:
        cut(source, target, n)
    guqin(source, target)
    far_birds(source, target)
    change(source, target)
