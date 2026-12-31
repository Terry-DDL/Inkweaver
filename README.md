# Unfurl

**Draw anything. Step inside it.**

Unfurl is a spatial painting app for PICO. You draw with a brush on rice paper, press a red seal, and the sheet opens up around you as a world in the style of blue-green Chinese landscape painting. Whatever you drew is standing there. Walk around it, touch it and see how it reacts, then fold the world back into the paper.

<p align="center">
  <img src="docs/images/unfurl-demo.webp" width="720" alt="A brush sketches a small serpent on paper. The paper unfolds into a sunset sea of clouds, where a jade serpent flies close and answers a hand, then the world folds back into the drawing.">
</p>

## Draw anything

There is no list of animals to pick from and no template to trace. A cat, a crab, three mountain peaks, a Chinese character or a plain scribble will all turn into something.

<p align="center">
  <img src="docs/images/sketches-to-worlds.webp" width="820" alt="Three ink drawings above the worlds they became: a square-headed cat in a meadow, a crab on the sea floor, and three peaks as blue-green mountains.">
</p>

The app ships without a single 3D model file. Every creature, mountain and house is built in code while you wait, from your strokes or from a design an AI model writes after looking at your sketch. Draw a cat with a square head and you get a cat with a square head.

Each creature has its own temper. A shy one runs off, a friendly one comes closer. Hold your hand near one and it shows you a few things it can do, such as coil, shine or sing. Its voice comes from where it is standing.

This is a working app, not a prototype. The whole trip runs in the PICO emulator, from the first brush stroke to the finished scroll, and it still works with no network.

Unfurl was made for the PICO Space Program in native Kotlin with the PICO Spatial SDK.

[How it works](#how-it-works) · [How it was made](#how-it-was-made) · [Try it in the emulator](#try-it-in-the-emulator)

## How it works

```mermaid
flowchart TD
    Ink["Your ink strokes"] --> Local["On-device design"]
    Ink -. "Sketch image, when connected" .-> Bridge["Optional AI design service"]
    Bridge -. "Structured scene description" .-> Scene["Native Kotlin scene builder"]
    Local --> Scene
    Scene --> World["Explore the 3D world"]
    World --> Paper["Return to your drawing"]
```

With the AI service connected, the app sends it a picture of the sketch and gets back a written description of a creature or landscape and its surroundings. The app turns that description into meshes, places them, and handles all the movement and touch itself. If the service doesn't answer, the app works out a creature from the strokes on the device.

The details are in the [world design](docs/form-design.md), [rendering design](docs/paint-design.md) and [sound design](docs/sound-design.md).

## How it was made

One person decided what Unfurl should be and played the builds. AI agents did the project management, the coding and the code review, and they had to follow the same rules every time.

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

Each task began with a written brief that said what to change, which files to touch and what proof to bring back. Reviews were done in a fresh session by an agent that had not written the code and could not see the author's report.

Our [merge script](tools/studio/merge.sh) holds everyone to that. It turns down a large change unless a reviewer has passed that exact commit, and it turns down any change that breaks a test that was passing. App changes went to `main` after a person had played the build and said yes.

By 31 December 2026 the project had 248 merged pull requests and more than 1,200 unit tests. Reviewers had left 118 verdicts on pull requests, and 34 of those sent the work back.

| Tool | Role |
| --- | --- |
| Claude Code | Project management, and Kotlin development with Claude Sonnet 5.6. |
| OpenAI Codex with GPT-6.2 | Kotlin development and most of the independent reviews. |
| Google Antigravity | Kotlin development and independent review. |
| Grok 4.7 | Kotlin development and independent review. |
| PICO CLI and the official emulator | Installed builds, launched the app and captured evidence from it running. |
| Gemini, inside the app | Looks at the sketch and writes the scene description, using `gemini-helium` with `gemini-3.8-flash` as a fallback. |

The rules are in the [working agreement](AGENTS.md) and the [review guide](docs/review.md).

## Try it in the emulator

Use the official PICO OS 6 emulator, Android SDK 35 and a JDK. The development Mac used Java 22, and GitHub Actions uses Java 21.

From the repository root, build the play variant and install it with the emulator running:

```sh
cd pico
./gradlew :app:assemblePlay
adb install -r app/build/outputs/apk/play/app-play.apk
```

Open **Unfurl** in the emulator. For mouse input, use the emulator's right-controller mode. The Android package is `dev.inkweaver.app`.

The play build can create a world from your strokes offline. To try AI-assisted generation, [connect a local design service](docs/ai-designer.md). See the [build and signing guide](docs/release.md) for release variants and service configuration.

All testing so far has been in the emulator. We have not run Unfurl on a headset yet; the [headset test plan](docs/headset-test.md) is ready.

## Development

The Android project lives in `pico/` and uses the checked-in Gradle wrapper. Run the app's unit tests and lint from the repository root:

```sh
cd pico
./gradlew :app:testDebugUnitTest :app:lint --no-daemon --max-workers=2
```

From the repository root, Python checks cover the AI bridge and selected art and geometry:

```sh
python3 tools/ai-bridge/check_bridge.py
(cd tools/art && python3 -m unittest check_ink_materials)
python3 tools/verify_lights.py
python3 tools/verify_whale.py
```

## Credits and licence

Unfurl's code is available under the [MIT License](LICENSE). Third-party work retains its own licence. See the [third-party notices](docs/third-party.md) and [sound credits](docs/sound-credits.md).
