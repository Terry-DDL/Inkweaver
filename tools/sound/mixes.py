#!/usr/bin/env python3
"""Render what a person would hear, so that it can be judged by ear without the headset.

    python3 tools/sound/mixes.py <asset_dir> <out_dir>                the same two-minute walk as <out_dir>/after.wav
    python3 tools/sound/mixes.py <asset_dir> <out_dir> --first-kit    the walk with the files of the first kit,
                                                                      as <out_dir>/before.wav
    python3 tools/sound/mixes.py <asset_dir> <out_dir> --way          the silk passage, as <out_dir>/way.wav, and its paper alone, paper.wav

The walk: paper, waiting, the change, a meadow, a being comes near, night, rain, the sea, the way back. Each new world
also gets a short file of its own. Volumes and fade times follow SoundTuning.kt; distance and direction are not
modelled. The files are demos, not shipped assets.
"""

import glob
import os
import random
import sys

from check import read as read_pcm
from dsp import fade, read_wav, resample, write_wav

RATE = 24000
AMBIENT, MIDDLE, POINT = 0.28, 0.20, 0.50 * 0.3
VOLUME = {'brush': 0.35, 'enter': 0.55, 'bloom': 0.50, 'sun': 0.38, 'return': 0.45, 'bubble': 0.35, 'chime': 0.40,
          'guqin_pluck': 0.60, 'guqin': 0.55, 'far_bird': 0.34, 'drop': 0.30, 'gust': 0.34, 'frog': 0.28,
          'thunder': 0.50, 'voice': 0.45, 'fx': 0.30, 'creature': 0.45,
          'seal_strike': 0.38, 'paper_wind': 0.44, 'paper_unwind': 0.42, 'brush_stroke': 0.40,
          'scroll_roll': 0.40, 'scroll_unroll': 0.40, 'scroll_lay': 0.38, 'sheet_open': 0.40,
          'jade_crack': 0.30, 'jade_break': 0.32, 'colour_comes': 0.34}
MUSIC_DESK_LEVEL = 0.20
# The whole mix is raised by this much, the same before and after, so that it is comfortable on a computer.
MASTER = 2.0


class Mix:
    def __init__(self, assets, seconds, first_kit):
        self.assets, self.first_kit = assets, first_kit
        self.buf = [0.0] * int(seconds * RATE)
        self.rng = random.Random(9)
        self.cache = {}

    def load(self, name):
        if name not in self.cache:
            rate, buf = read_wav(os.path.join(self.assets, name + '.wav'))
            self.cache[name] = resample(buf, rate, RATE)
        return self.cache[name]

    def variant(self, name):
        if os.path.exists(os.path.join(self.assets, name + '.wav')):
            return self.load(name)
        found = sorted(glob.glob(os.path.join(self.assets, name + '_[0-9].wav')))
        return self.load(os.path.basename(self.rng.choice(found))[:-4])

    def add(self, at, samples, gain):
        start = int(at * RATE)
        for i, s in enumerate(samples[:max(0, len(self.buf) - start)]):
            self.buf[start + i] += s * gain

    def play(self, at, name, speed=1.0, gain=1.0):
        key = next((k for k in sorted(VOLUME, key=len, reverse=True) if name.startswith(k)), 'fx')
        samples = self.variant(name)
        if speed != 1.0:
            samples = resample(samples, RATE, int(round(RATE / speed)))
        self.add(at, samples, VOLUME[key] * gain)

    def loop(self, start, end, name, volume, fade_in, fade_out):
        src = self.load(name)
        n = int((end - start + fade_out) * RATE)
        out = []
        for i in range(n):
            t = i / RATE
            g = min(1.0, t / fade_in) * min(1.0, max(0.0, (end - start + fade_out - t) / fade_out))
            out.append(src[i % len(src)] * g * g)
        self.add(start, out, volume)

    def save(self, path, master=MASTER):
        write_wav(path, [max(-0.99, min(0.99, s * master)) for s in self.buf], RATE)


def way(assets, out_dir):
    """Seal, six-second wind, eight marks, colour, jade and the paper settling back."""
    mix = Mix(assets, 27.0, False)
    rate, channels, samples = read_pcm(os.path.join(assets, 'music_gold_thread.wav'))
    # The listening mixes are mono. Take only the frames needed for this passage.
    music = [sum(samples[i:i + channels]) / (32768.0 * channels)
             for i in range(0, len(mix.buf) * rate // RATE * channels, channels)]
    mix.add(0, fade(resample(music, rate, RATE), 3.0, 1.8), MUSIC_DESK_LEVEL)
    mix.play(3.0, 'seal_strike_1')
    mix.play(3.2, 'paper_wind')
    for at, variant in ((9.5, 3), (10.9, 2), (12.0, 4), (13.8, 3),
                        (15.1, 1), (15.9, 4), (17.4, 2), (18.4, 1)):
        mix.play(at, f'brush_stroke_{variant}')
    mix.play(19.6, 'colour_comes')
    mix.play(22.7, 'jade_crack')
    mix.play(23.3, 'jade_break')
    mix.play(23.4, 'paper_unwind')
    os.makedirs(out_dir, exist_ok=True)
    mix.save(os.path.join(out_dir, 'way.wav'), master=1.0)


def paper(assets, out_dir):
    """The paper alone, at the same volumes: seal, wind and its wait, brush, unwind, scroll and sheet."""
    mix = Mix(assets, 31.0, False)
    for at, name in ((0.5, 'seal_strike_1'), (1.6, 'seal_strike_2'), (2.8, 'paper_wind'), (9.2, 'paper_wind_tail'),
                     (12.4, 'paper_wind_tail'), (16.0, 'brush_stroke_1'), (17.3, 'brush_stroke_2'),
                     (18.8, 'brush_stroke_3'), (20.7, 'brush_stroke_4'), (23.0, 'paper_unwind'), (26.2, 'scroll_roll'),
                     (27.9, 'scroll_unroll'), (30.0, 'scroll_lay')):
        mix.play(at, name)
    mix.buf += [0.0] * (2 * RATE)
    mix.play(30.8, 'sheet_open')
    os.makedirs(out_dir, exist_ok=True)
    mix.save(os.path.join(out_dir, 'paper.wav'))


def walk(mix):
    old = mix.first_kit
    for i, at in enumerate((1.0, 2.3, 3.4, 5.0)):  # paper: brush strokes
        mix.play(at, f'brush_{i % 3 + 1}')
    mix.play(7.0, 'enter')  # waiting while the ink spreads
    if old:
        mix.play(11.0, 'guqin_pluck')
    mix.play(12.1, 'bloom')  # the change
    if not old:
        mix.play(12.1, 'guqin_pluck')
    mix.play(17.8, 'chime' if old else 'sun')

    # A meadow.
    mix.loop(12.1, 46, 'meadow', AMBIENT, 2.6 if old else 5.5, 1.6)
    if not old:
        mix.loop(13.7, 46, 'leaves', MIDDLE, 3.5, 1.6)
        mix.play(24, 'far_bird')
        mix.play(28, 'guqin_1')
        mix.play(36, 'gust')
    # A being comes near: asks twice, then is touched.
    for at, speed, gain in ((32.0, 1.0, 0.8), (38.0, 1.0, 0.8), (38.45, 1.13, 0.9)):
        mix.play(at, 'voice_cat', 1.0 if old else speed, 1.0 if old else gain)
    for k in range(6):
        mix.play(30.0 + k * 0.62, 'fx_soft', 1.1, 0.7)
    mix.play(40.5, 'chime')

    # Night.
    if old:
        mix.loop(46, 66, 'meadow', AMBIENT, 1.6, 1.6)
    else:
        mix.loop(46, 66, 'night_air', AMBIENT, 1.6, 1.6)
        mix.loop(46, 66, 'night', MIDDLE, 3.5, 1.6)
        mix.play(52, 'frog')
        mix.play(56, 'drop')
        mix.play(59, 'guqin_3')
        mix.play(63, 'frog')

    # Rain.
    if old:
        mix.loop(66, 86, 'meadow', AMBIENT, 1.6, 1.6)
    else:
        mix.loop(66, 86, 'storm', AMBIENT, 1.6, 1.6)
        mix.loop(66, 86, 'rain', MIDDLE, 1.6, 1.6)
        mix.play(72, 'thunder')
        mix.play(81, 'gust')

    # The sea.
    mix.loop(86, 108, 'lake' if old else 'sea', AMBIENT, 1.6, 1.9)
    if not old:
        mix.loop(86, 108, 'waves', MIDDLE, 3.5, 0.9)
        mix.play(93, 'far_bird')
        mix.play(101, 'gust')

    mix.play(108, 'return')  # the way back to paper
    mix.play(116, 'brush_2')


# name -> (bed, middle, single sounds as (second, file))
WORLDS = {
    'rain_storm': ('storm', 'rain', ((5, 'thunder'), (13, 'gust'))),
    'night': ('night_air', 'night', ((4, 'frog'), (8, 'drop'), (11, 'guqin_4'), (17, 'frog'))),
    'open_sea': ('sea', 'waves', ((6, 'far_bird'), (13, 'gust'))),
    'falling_snow': ('snowfall', None, ()),
    'meadow': ('meadow', 'leaves', ((4, 'far_bird'), (9, 'guqin_2'), (16, 'gust'))),
    'lake_reeds': ('lake', 'reeds', ((4, 'drop'), (9, 'far_bird'), (13, 'guqin_1'))),
}


def voices(mix):
    """One being after another, each calm, curious, afraid and angry."""
    feelings = (((0.0, 0.95, 0.85),), ((0.0, 1.0, 0.8), (0.45, 1.13, 0.9)),
                ((0.0, 1.18, 0.65), (0.2, 1.25, 0.5), (0.43, 1.21, 0.4)), ((0.0, 0.84, 1.2),))
    at = 0.5
    for family in ('voice_cow', 'voice_bird', 'voice_roar', 'voice_squeak', 'voice_hiss'):
        for calls in feelings:
            for delay, speed, gain in calls:
                mix.play(at + delay, family, speed, gain)
            if len(calls) == 1 and calls[0][1] < 0.9:  # anger has a growl under it
                mix.play(at, 'voice_growl', 0.75, 0.6)
            at += 2.3
        at += 1.0


def main(assets, out_dir, first_kit):
    os.makedirs(out_dir, exist_ok=True)
    story = Mix(assets, 120, first_kit)
    walk(story)
    story.save(os.path.join(out_dir, 'before.wav' if first_kit else 'after.wav'))
    if first_kit:
        return
    for name, (bed, middle, singles) in WORLDS.items():
        mix = Mix(assets, 22, False)
        mix.loop(0, 20, bed, AMBIENT, 2.0, 2.0)
        if middle:
            mix.loop(1.6, 20, middle, MIDDLE, 3.5, 1.6)
        for at, file in singles:
            mix.play(at, file)
        mix.save(os.path.join(out_dir, f'world_{name}.wav'))
    calls = Mix(assets, 52, False)
    voices(calls)
    calls.save(os.path.join(out_dir, 'voices.wav'))


if __name__ == '__main__':
    args = [a for a in sys.argv[1:] if a not in ('--first-kit', '--way')]
    if '--way' in sys.argv[1:]:
        way(args[0], args[1])
        paper(args[0], args[1])
    else:
        main(args[0], args[1], '--first-kit' in sys.argv[1:])
