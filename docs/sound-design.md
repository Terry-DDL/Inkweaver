# Sound design

The app was silent. This kit gives it the sound of a quiet Chinese painting
that comes alive: a guqin, wind in grass, water. Not a game soundtrack. The
product owner judges it by ear.

This page is the contract between the kit and the renderer. The kit
(`dev.inkweaver.app.sound`) is pure data: it names files and lays out a plan,
but plays nothing. The PICO Spatial SDK plays the files. The files live in
`pico/app/src/main/assets/audio/` and are listed in `docs/sound-credits.md`.

## Files and formats

All files are **mono, 16-bit PCM WAV**. The five ground loops and the
underwater loop are 24 kHz; the kept event sounds are 48 kHz. Together they are
under 8 MB (about 7.1 MB). Point sounds are mono, as `ObjectAudioComponent`
requires. The loops, the guqin and the brush are real recordings (see
`docs/sound-credits.md`); the remaining events are still synthesised.

| File | Kind | Length | Loops |
|---|---|---|---|
| `meadow.wav` | ambient loop | ~25 s | yes |
| `lake.wav` | ambient loop | ~25 s | yes |
| `snow.wav` | ambient loop | ~25 s | yes |
| `sand.wav` | ambient loop | ~24 s | yes |
| `deep_water.wav` | ambient loop | ~22 s | yes |
| `guqin.wav` | guqin phrase | ~8 s | no |
| `guqin_pluck.wav` | single pluck | ~1.6 s | no |
| `brush_1/2/3.wav` | event | ~0.6 s | no |
| `enter.wav` | event | ~2.2 s | no |
| `bloom.wav` | rising guqin phrase | ~7.5 s | no |
| `return.wav` | event | ~2.2 s | no |
| `bubble.wav` | event | ~0.4 s | no |
| `chime.wav` | event | ~1.8 s | no |
| `creature.wav` | event | ~0.6 s | no |

**Levels.** Every file peaks below 0 dBFS (the loops at −4 dB or quieter, the
guqin at −3 dB) and starts from silence, so nothing clicks or jumps in loud. The
real loops are cut from longer recordings and their last seconds are
cross-faded onto their first so the wrap has no seam; the quiet recordings
(deep water, brush) are lifted, stopping short of making their hiss obvious.
`tools/sound/check.py` measures peak, RMS, DC offset and the seam, and
`SoundKitTest` checks the same from Kotlin. The synthesised events are still
built by `tools/sound/synth.py`.

**Gapless looping is untested.** WAV/PCM was chosen for the loops because, unlike
MP3, AAC and Ogg Vorbis, it carries no encoder delay or padding that would leave
a gap at the wrap. The SDK docs list WAV as a supported lossless format
(`spatial-sdk_resource-management_audio-resource.md`) but do not state that
`AudioPlayerController.setLoop` is sample-accurate. Confirm on the device.

## What is heard where

`SoundPlan.of(world: PaintedWorld)` reads a finished world and returns the plan.
The same world always gives the same plan.

**Ambient loop** (`AmbientLoop`, one per world). Played through
`AmbientAudioComponent` with `AmbientOrientationMode.ORIENTATION_ONLY`, looping,
at a quiet volume. It surrounds the listener and does not attenuate with
distance, which suits a bed of wind or water.

| World | Loop |
|---|---|
| underwater | `deep_water.wav` |
| water ground | `lake.wav` |
| snow ground | `snow.wav` |
| sand ground | `sand.wav` |
| grass ground | `meadow.wav` |
| clouds | silence (`AmbientLoop.SILENCE`, play nothing) |

**Point sounds** (`PointSound`, up to four). Each belongs to a thing in the
picture: water at the reeds and lotus, a deep murmur at coral or a fish school,
a faint chime at a lantern, a leaf rustle at a grass bed. Played through
`ObjectAudioComponent` (mono) at the given `x, y, z` in metres, origin at the
listener's first place, looping, with `gain` as the component volume and
`DistanceAttenuationMode.INVERSE_SQUARED` so they fade with distance. The kit
already lowers `gain` for far or small sources; do not raise it. There are at
most four, well under the SDK's 40-instance limit, and the plan never names the
same file twice.

**Events** (`SoundEvent`, one-shot). Short, not spatial. Use Android `SoundPool`
or `ChannelAudioComponent`; none needs 3D positioning.

| Event | File(s) | When it plays |
|---|---|---|
| `BRUSH` | `brush_1/2/3.wav` | each ink stroke while drawing; play the three in turn or at random through an `AudioGroupResource` (RANDOM) |
| `ENTER` | `enter.wav` | when the person enters a drawing, as the ink spreads |
| `BLOOM` | `bloom.wav` | as the world blooms; the rising phrase ends when the colours stand |
| `RETURN` | `return.wav` | when the person leaves a world |
| `BUBBLE` | `bubble.wav` | a soft bubble underwater, now and then |
| `CHIME` | `chime.wav` | a light chime on a gentle touch |
| `GUQIN_PLUCK` | `guqin_pluck.wav` | when the person touches one string of the guqin |
| `GUQIN_PHRASE` | `guqin.wav` | when the person plays a phrase on the guqin |
| `CREATURE` | `creature.wav` | a friendly creature, for a later touch |

## Which SDK component plays what

Chosen from the SDK audio docs under
`/Users/mac/Library/PICO/sdk/6.3/agent-vault/spatial/documentation/`.

- Ambient loop → `AmbientAudioComponent` (direction but no distance; the doc
  names wind and water as its example;
  `spatial-sdk_audio_use-ambientaudiocomponent.md`).
- Point sounds → `ObjectAudioComponent`, mono only, with distance attenuation
  (`spatial-sdk_audio_use-objectaudiocomponent.md`).
- Brush variants → `AudioGroupResource` in RANDOM or FORWARD mode
  (`spatial-sdk_audio_using-audio-group-resources.md`), played through
  `SoundPool` or `ChannelAudioComponent`.
- Loading → `AudioResource.load("name", "asset://audio/<file>",
  LoadType.FROM_ASSETS)`. Release each `AudioPlayerController` and
  `AudioResource` when done (`spatial-sdk_resource-management_audio-resource.md`).

Mixing, distance and fading belong to the SDK. The kit writes none of them.

## Rebuilding the sounds

The loops, guqin and brush are cut from recordings that are not kept in the
repository, so they are not rebuilt from a script here. To re-synthesise the
kept event sounds, and to measure every file:

```
python3 tools/sound/synth.py pico/app/src/main/assets/audio
python3 tools/sound/check.py  pico/app/src/main/assets/audio
```

`synth.py` overwrites only the files it generates; it leaves the recorded
files in place. Install nothing: both scripts use only the Python standard
library.
