# Sound design

The app was silent. This kit gives it the sound of a quiet Chinese painting
that comes alive: a guqin, wind in grass, water. Not a game soundtrack. The
product owner judges it by ear.

This page is the contract between the kit and the renderer. The kit
(`dev.inkweaver.app.sound`) is pure data: it names files and lays out a plan,
but plays nothing. The PICO Spatial SDK plays the files. The files live in
`pico/app/src/main/assets/audio/` and are listed in `docs/sound-credits.md`.

## Files and formats

All files but `way_paper.wav` (stereo) are **mono, 16-bit PCM WAV** at 24 kHz, or 16 kHz where there is
little above 7 kHz. All audio together stays under 18 MB. Loops are turned so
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

## The way in (IW-401)

Timed to the growing sheet, in seconds after the seal; `tools/sound/way_in.py` holds the same times as `CocoonMotion`,
and a test reads them from there.

| Second | Picture | Sound |
|---|---|---|
| 0 | the seal | one soft low thud; the desk music begins to fade and is gone at 1.8, under the rods and the paper |
| 0.75 to 2.2 | the rods slide away, the sheet grows | dry wood, one rod in each ear; under it long paper |
| 2.2 to 3.5 | two ribbons cross | the rustle goes with them from ear to ear, denser and lighter |
| 3.1 to 6 | quicker, paler turns; mist | ever thinner, gone at 6 |
| 6 to the answer | the wait | a breath of air, 52 s long, never looped; the desk music sinks away |
| the first colour | the world opens | one guqin string, left to ring; paper and breath give way |
| + 0.9, + 3, + 3.8 | | near things, a voice out there, the wide bed |

The app still asks for the older cues; `SoundTuning.heard` puts these in their place. `SoundTuning.NEW_WAY_IN = false`
brings every older sound back.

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

## Music (IW-222)

One music layer, `MusicLayer`, owned by `WorldSound` and driven by the table in `MusicPlan.kt`: three places (DESK, WAIT,
WORLD) each name a piece; two places may share one. The desk piece begins about 2 s after the paper has opened, gives
way while a stroke is drawn, and goes on thinner (only quieter: there is no filter) while the ink world waits. At the
change to colour a different world piece comes in after 0.8 s of silence; a shared piece only swells. The world's
level follows the mood (storm and night are quieter) and steps back for a few seconds at a call of the being or a
touch. On Return the world piece fades out and the desk piece is resumed where it was paused, not restarted. A file
piece loops with two players that cross-fade 3.5 s at the joint, so it has no seam (each player has its own
`AudioResource`). Until the owner chooses the world piece the world uses a STAND-IN: a guqin phrase every 28 to 48 s.
The phrases that come now and then fall silent while any music of another key sounds.
Music files are stereo 16-bit WAV at 32 kHz, played through `AmbientAudioComponent`. The SDK page on compressed files
could not be read here; a web summary says ogg and mp3 load, which is not verified, so the kit stays WAV.

The piece since 12-29 is "Gold Thread Pathway". It is no loop (`restSec`): played to its own end, then 25 s of nothing, then
again. After the seal it fades out over 1.8 s under the rods and the paper; the wait has no music. The colour has it from the
first note; after 70 s it fades over 6 s and leaves the world to its own sounds and the guqin phrases. At the desk it goes on.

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
python3 tools/sound/way_in.py pico/app/src/main/assets/audio
python3 tools/sound/check.py  pico/app/src/main/assets/audio
python3 tools/sound/mixes.py  pico/app/src/main/assets/audio OUT_DIR
```

`synth.py` makes our own sounds. `refine.py` polishes the recordings; its
`SOURCE_DIR` holds the first cuts (the asset folder at commit 467c309). All
scripts use only the Python standard library. Whether a loop wraps without a
gap on the device is still to be heard there.

## Paper (IW-237)

The paper is recorded, never noise: `tools/sound/paper.py` deals the separate movements of three sheets like cards, a
little slower than recorded so the sheet sounds large, over a soft slide. `PAPER_WIND` brings them closer together as
it gets faster; `PAPER_UNWIND` spreads them out. `SEAL_STRIKE` carries the lift of the paper 0.27 s after the stone.
`JADE_CRACK`, `JADE_BREAK` and `COLOUR_COMES` sit a little under the paper. `PAPER_UNWIND` plays on the way back by
the seal. `SCROLL_ROLL`, `SCROLL_UNROLL`, `SCROLL_LAY` and `SHEET_OPEN` are in the kit; the renderer does not call
them yet.
