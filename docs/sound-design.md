# Sound design

The app was silent. This kit gives it the sound of a quiet Chinese painting
that comes alive: a guqin, wind in grass, water. Not a game soundtrack. The
product owner judges it by ear.

This page is the contract between the kit and the renderer. The kit
(`dev.inkweaver.app.sound`) is pure data: it names files and lays out a plan,
but plays nothing. The PICO Spatial SDK plays the files. The files live in
`pico/app/src/main/assets/audio/` and are listed in `docs/sound-credits.md`.

## Files and formats

All files are **mono, 16-bit PCM WAV** at 24 kHz, or 16 kHz where there is
little above 7 kHz. All audio together stays under 16 MB. Loops are turned so
that the wrap falls in an even stretch; short sounds start and end softly.
Files of one kind are made at the same felt loudness, and `SoundTuning` alone
places them in the room. `docs/sound-credits.md` lists every file.

Most short sounds have several variants. `WorldSound` picks one each time,
never the same twice running, and lets sounds without a note wander slightly
in speed.

## What is heard where

`SoundPlan.of(world, life)` is pure data and works for any drawing: it reads
the setting, ground, mood and things of the world, and the material and temper
of the being. No drawing is named.

| Place | Bed | Middle layer | Single sounds now and then |
|---|---|---|---|
| underwater | deep_water | none | bubble |
| storm | storm | rain | thunder, gust |
| falling snow | snowfall | none | none |
| snow ground | snow | none | gust |
| clouds | none | none | gust, guqin |
| open sea (on water, no reeds) | sea | waves | far bird, gust; at night drop, guqin |
| night | night_air (lake on water) | night | frog, drop, guqin (sand: gust, guqin) |
| water ground | lake | reeds | drop, far bird, guqin |
| sand | sand | none | gust, guqin |
| grass | meadow | leaves | far bird, gust, guqin |

Up to two **point sounds** belong to things in the picture (reeds, grass,
corals, lanterns). Single sounds come from a random side, far apart, and only
when a player is free. No more than six players sound at once.

## The change to colour

The ink spreads with a soft breath and the held moment is nearly silent. One
guqin string answers the first colour, a wave goes outward with the wet edge
while the bed rises, the middle layer follows as the near ground turns to
colour, and the sun comes last as a low warm tone. The way back is shorter and
mirrored: the warm tone goes first, the wave runs inward, one string is left.

## A voice for anything

`VoiceSounds.compose` builds a call from the voice family, pitch and size
(speed), material (a quiet second layer) and the feeling the temper gives this
call: calm once, curious twice and rising, afraid short, high and quiet,
angry low with a growl under it. An idle call is always calm.

## Which SDK component plays what

Chosen from the PICO Spatial SDK audio documentation pages named below.

- Ambient loop → `AmbientAudioComponent` (direction but no distance; the doc
  names wind and water as its example;
  `spatial-sdk_audio_use-ambientaudiocomponent.md`).
- Point sounds → `ObjectAudioComponent`, mono only, with distance attenuation
  (`spatial-sdk_audio_use-objectaudiocomponent.md`).
- Variants → one `AudioResource` each, picked in Kotlin.
- Loading → `AudioResource.load("name", "asset://audio/<file>",
  LoadType.FROM_ASSETS)`. Release each `AudioPlayerController` and
  `AudioResource` when done (`spatial-sdk_resource-management_audio-resource.md`).

Mixing, distance and fading belong to the SDK. The kit writes none of them.

## Rebuilding the sounds

```
python3 tools/sound/synth.py  pico/app/src/main/assets/audio
python3 tools/sound/refine.py SOURCE_DIR pico/app/src/main/assets/audio
python3 tools/sound/check.py  pico/app/src/main/assets/audio
python3 tools/sound/mixes.py  pico/app/src/main/assets/audio OUT_DIR
```

`synth.py` makes our own sounds. `refine.py` polishes the recordings; its
`SOURCE_DIR` holds the first cuts (the asset folder at commit 467c309). All
scripts use only the Python standard library. Whether a loop wraps without a
gap on the device is still to be heard there.
