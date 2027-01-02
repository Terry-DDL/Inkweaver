# Unfurl

**Draw anything. Step inside it.**

[![Checks](https://github.com/Terry-DDL/Unfurl/actions/workflows/checks.yml/badge.svg?branch=main)](https://github.com/Terry-DDL/Unfurl/actions/workflows/checks.yml)
![PICO OS 6](https://img.shields.io/badge/PICO-OS%206-2f6f6a)
![Kotlin](https://img.shields.io/badge/Kotlin-native-7f52ff)
[![MIT License](https://img.shields.io/badge/license-MIT-b5432e)](LICENSE)

**[Download the Unfurl 1.0 APK][judge-apk]** · [Emulator setup](#try-it-in-the-emulator)

[What you can do](#what-you-can-do-in-there) · [How it works](#how-it-works) · [How it was made](#how-it-was-made)

Unfurl is a spatial painting app for PICO. You draw with a brush on rice paper, press a red seal, and the sheet opens up around you as a world in the style of blue-green Chinese landscape painting. Whatever you drew is standing there. Walk around it, touch it and see how it reacts, then fold the world back into the paper.

<p align="center">
  <img src="docs/images/unfurl-demo.webp" width="720" alt="A brush sketches a small serpent on paper. The paper unfolds into a sunset sea of clouds, where a jade serpent flies close and answers a hand, then the world folds back into the drawing.">
</p>

## Draw anything

There is no list of animals to pick from and no template to trace. A cat, a crab, three mountain peaks, a Chinese character or a plain scribble will all turn into something. With the AI connected, up to four separate things on one sheet can come alive together.

The brush behaves like ink on rice paper: slow strokes run dark and soak into the fibres, quick ones go dry and streaky. Touch the water bowl to wash the last stroke away.

<p align="center">
  <img src="docs/images/sketches-to-worlds.webp" width="820" alt="Three ink drawings above the worlds they became: a square-headed cat in a meadow, a crab on the sea floor, and three peaks as blue-green mountains.">
</p>

Draw a cat with a square head and you get a cat with a square head. Nothing you meet comes from a model library.

## What you can do in there

Unfurl is built for spatial play. You reach out with your own hands through PICO's hand tracking, and wind, water and animal calls come from where they are in the room through PICO's spatial audio.

Hold your hand near a creature and it shows you what it can do. There are 30 actions behind this, from hopping, coiling and rearing up to blowing bubbles and shedding petals. A shy creature keeps its distance, a friendly one comes closer, a fierce one may roar, and you hear the call from the spot where it stands. It blinks, follows you with its eyes, and learns to trust you during your visit if you come closer gently; rush at it and it backs off. Leave it alone and it gets on with its own life, with 23 small habits to draw on, such as drinking, basking, yawning or trailing a butterfly. Objects use the same motion system, so a drawn thing can walk, float or roll too.

You can take the brush with you. Draw a line on the ground and the creature follows it.

Tap the jade seal to go home. The world folds back into the sheet, and 8 to 25 small ink strokes appear around your drawing, never across it, to tell what happened while you were in there. They copy the width, speed and wobble of your own hand, so they look like you drew them. Until you close the app, your scrolls stay rolled up on the desk, with room for 12, and you can open one again or step back into it.

This is a working app, not a prototype. The whole trip runs in the PICO emulator, from the first brush stroke to the finished scroll, and there are about 92,000 lines of Kotlin app code and 44,000 lines of tests behind it.

Unfurl was made for the PICO Space Program in native Kotlin with the PICO Spatial SDK. During development it was called Inkweaver, and the code still uses that name.

## Built live, every time

- Every creature, mountain, tree and house is sculpted in Kotlin while you wait. The only stored 3D model in the app is the pair of hands you see as your own.
- Nothing plays back a recorded animation. Draw six legs, or an odd number, and it still finds a way to walk.
- Every drawing gets its own skin and its own character, with a temper and rules for how it behaves.
- Every world surrounds you, from storms and snowfields to the sea floor and the tops of the clouds, each with its own spatial sound.
- No connection? The app reads your strokes and brings the drawing to life on the device by itself.

## Try it in the emulator

[Download Unfurl 1.0][judge-apk] (65 MB) and start the official PICO OS 6 emulator. From the folder where you downloaded the APK, run the install command.

```sh
adb install -r Unfurl-1.0.apk
```

Open Unfurl. For mouse input, select the emulator's right-controller mode. The Android package is `dev.inkweaver.app`.

The APK comes configured to use the hosted AI design service. When you press the red seal, a picture of your sketch is sent to that service, which passes it to Google Gemini to design the world. The app builds a world on the device if the service is unavailable. All testing so far has been in the emulator.

### Build from source

Use Android SDK 35 and a JDK. The development Mac used Java 22, and GitHub Actions uses Java 21. From the repository root, build the play variant and install it with the emulator running.

```sh
cd pico
./gradlew :app:assemblePlay
adb install -r app/build/outputs/apk/play/app-play.apk
```

A local build can run on the device alone. For live AI, start the [Python design bridge](docs/ai-designer.md#run-the-bridge) with a Gemini API key or a signed-in Antigravity CLI, then connect the emulator with `adb reverse tcp:8787 tcp:8787`. See the [build and signing guide](docs/release.md) for release variants and hosted service configuration.

## How it works

![Flow diagram: strokes go through on-device analysis or optional AI design, then become a mesh, runtime texture and interactive world. Tapping the jade seal returns you to the original drawing with story ink.](docs/images/unfurl-runtime-pipeline.webp)

*The cat’s saved design generates a 26,680-triangle body mesh and a 640 × 640 atlas. The first and last panels are the original drawing and a PICO Emulator capture.*

The AI looks at your sketch and sends back a written design: up to 90 body parts and 170 finer details, the place the creature lives in, its temper, and up to 12 rules of the kind "when this happens, do that". In my test on six drawings the answer took 14 seconds on average, and in the emulator the world then takes about 6 to 7 seconds to build. While the AI is thinking, you sit inside an ink landscape and a brush keeps painting around your drawing: first hills, then pines, a waterfall, far ranges and clouds, always leaving your own lines clear. Then the world opens in full colour from your drawing outward, and the distant mountains appear from their peaks down.

Body parts are blended as a signed distance field and turned into a single mesh with surface nets (up to 28,000 triangles), with finer details fitted to the surface. Each creature gets a 640×640 skin texture painted at run time, with extra pixels on the face, lighting baked in, and ink outlines that thin as you lean in. The world fills the space all around you. It can be on land, on water, under the sea or above the clouds, at dawn, noon, dusk or night, in storm or in snow, with dozens of kinds of plants, animals, rocks and buildings, all made in code.

There are no recorded animations. Walking runs on procedural inverse kinematics (IK): feet are planted on the ground and the knees are solved from hip and foot, so a drawing with two, four, six or an odd number of legs finds its own way to walk. A drawing without legs flies, swims, floats, rolls or slithers.

The sound changes with the world: a storm, a snowfield and the sea floor each have their own. Wind, water, guqin and animal calls are placed in the room with PICO's spatial audio. Hands are read through PICO's hand tracking.

If the AI's answer is cut off halfway, Unfurl builds from the complete parts that did arrive. If the service doesn't answer at all, the drawing still comes to life on the device:

| | With the AI service | On the device alone |
| --- | --- | --- |
| Reads | a picture of your sketch | the shape of your strokes: length, roundness, corners, legs, eyes |
| Makes | a creature, an object or a landscape | a creature or object in the shape of your lines |
| World | chosen to suit the drawing | a meadow at dawn, noon or dusk |
| Behaviour | temper and rules written for this one drawing | temper worked out from the lines |

The details are in the [world design](docs/form-design.md), [rendering design](docs/paint-design.md) and [sound design](docs/sound-design.md).

## How it was made

A project this size is a lot for one person. What made it possible was a team of AI agents working under fixed rules. I decided what Unfurl should be and played the builds. The agents did the project management, the coding and the code review.

```mermaid
flowchart LR
    Brief["Written brief"] --> Build["Build on a branch"]
    Build --> Test["Tests and emulator"]
    Test --> Review{"Independent review"}
    Review -- "Rework" --> Build
    Review -- "Pass" --> Gate["Merge gate"]
    Gate --> Play["Human play test"]
    Play --> Main["main"]
```

Each task began with a written brief that said what to change, which files to touch and what proof to bring back. Five or six agents worked at the same time, each on its own isolated branch. Reviews were done in a fresh session by an agent that had not written the code and could not see the author's report, often a model from a different company. The 123 verdicts came from the models of four vendors.

My [merge script](tools/studio/merge.sh) holds everyone to that. It turns down a large change unless a reviewer has passed that exact commit, and it turns down any change that breaks a test that was passing. App changes went to `main` after I had played the build and said yes.

By 31 December 2026, 252 of 271 pull requests were merged, and the project had more than 1,200 unit tests. Reviewers had left 123 verdicts on pull requests, and 38 of those sent the work back.

| Tool | Role |
| --- | --- |
| Claude Code | Project management, independent review, and Kotlin development with Claude Sonnet 5.6. |
| OpenAI Codex with GPT-6.2 | Kotlin development and most of the independent reviews. |
| Google Antigravity | Kotlin development and independent review. |
| Grok 4.7 | Kotlin development and independent review. |
| Kiro | Early Kotlin development and independent review. |
| PICO CLI and the official emulator | Ran the emulator, sent input to the app and captured evidence of it running. |
| Gemini, inside the app | Looks at the sketch and writes the scene description, using `gemini-helium` with `gemini-3.8-flash` as a fallback. |

The rules are in the [working agreement](AGENTS.md) and the [review guide](docs/review.md).

## Development

The Android project lives in `pico/` and uses the checked-in Gradle wrapper. Run the app's unit tests and lint from the repository root:

```sh
cd pico
./gradlew :app:testDebugUnitTest :app:lint --no-daemon --max-workers=2
```

From the repository root, Python checks cover the AI bridge and the ink materials:

```sh
python3 tools/ai-bridge/check_bridge.py
(cd tools/art && python3 -m unittest check_ink_materials)
```

## Credits and licence

Unfurl's code is available under the [MIT License](LICENSE). Third-party work retains its own licence. See the [third-party notices](docs/third-party.md) and [sound credits](docs/sound-credits.md).

[judge-apk]: https://github.com/Terry-DDL/Unfurl/releases/download/v1.0/Unfurl-1.0.apk
