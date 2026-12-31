# Unfurl

**Draw a world. Step inside it.**

<p align="center">
  <img src="docs/images/unfurl-demo.webp" width="720" alt="A brush sketches a small serpent on paper. The paper unfolds into a sunset sea of clouds, where a jade serpent flies close and answers a hand, then the world folds back into the drawing.">
</p>

Sketch in ink on rice paper and press the red seal. The paper unfolds around you, and your drawing becomes a world inspired by blue-green Chinese landscape painting.

- **Your lines decide.** The shape you draw is the shape you meet: a square-headed cat stays square-headed.
- **It answers your hand.** Reach out to a creature and it reacts. Choose what it does next, and hear its voice come from where it stands.
- **It works offline.** With an AI design service connected, a sketch becomes a creature or a landscape with its own surroundings. Without one, the device builds a world from your strokes.

<p align="center">
  <img src="docs/images/sketches-to-worlds.webp" width="820" alt="Three ink drawings above the worlds they became: a square-headed cat in a meadow, a crab on the sea floor, and three peaks as blue-green mountains.">
</p>

Built for the PICO Space Program with native Kotlin and the PICO Spatial SDK. Tested in the official PICO emulator.

[How it works](#how-it-works) · [Built by an AI studio](#built-by-an-ai-studio-with-rules) · [Try it in the emulator](#try-it-in-the-emulator)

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

The app turns the strokes into a 3D form on the device. With an AI service connected, it also sends an image of the sketch and receives a structured description of a creature and its surroundings. Either way, geometry, placement, animation and interaction run in the Kotlin app.

You can walk around the scene, look behind what you drew, and tap the jade seal to fold it back into your drawing.

See the [world design](docs/form-design.md), [rendering design](docs/paint-design.md) and [sound design](docs/sound-design.md) for details.

## Built by an AI studio with rules

One person sets the direction and plays the app. AI agents work as a small studio around that: a project manager that writes no app code, several developers, and independent reviewers.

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

- **Every task starts with a written brief.** It names the scope, the files the task may touch and the proof it must deliver.
- **Authors never approve their own work.** A reviewer starts in a clean session and does not see the author's report.
- **Scripts enforce the gate.** The [merge script](tools/studio/merge.sh) refuses a substantial change without a pass for that exact commit, and any change that turns a passing test red.
- **A person has the last word.** App changes reach `main` only after someone has played the build and agreed.

As of 31 December 2026: 248 merged pull requests, more than 1,200 unit tests, and 118 review verdicts recorded on pull requests, 34 of which sent the work back.

| Tool | Role |
| --- | --- |
| Claude Code | Project management, and Kotlin development with Claude Sonnet 5.6. |
| OpenAI Codex with GPT-6.2 | Kotlin development and most of the independent reviews. |
| Google Antigravity | Kotlin development and independent review. |
| Grok 4.7 | Kotlin development and independent review. |
| PICO CLI and the official emulator | Installed builds, launched the app and captured evidence from it running. |
| Gemini, inside the app | Turns a sketch into structured scene data through the optional design service, using `gemini-helium` with `gemini-3.8-flash` as a fallback. |

See the [working agreement](AGENTS.md) and [review guide](docs/review.md).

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

Emulator testing covers the draw, enter and return flow. [Headset validation](docs/headset-test.md) is pending.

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
