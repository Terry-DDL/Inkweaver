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

[How it works](#how-it-works) · [AI and tooling](#ai-and-tooling) · [Try it in the emulator](#try-it-in-the-emulator)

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

## AI and tooling

Terry Zhou led the creative direction, playtesting and release decisions.

| Tool | Role |
| --- | --- |
| Claude Code with Claude Sonnet 5.6 | Implemented Kotlin features and verified builds in the PICO emulator. |
| OpenAI Codex with GPT-6.2 | Reviewed changes against specific builds and verified the integration. |
| Grok 4.7 | Contributed implementation and independent review. |
| PICO CLI and the official emulator | Installed builds, exercised controls and captured evidence from the running app. |
| Gemini via the optional design bridge | Converts a sketch image into structured scene data. The bridge is configured for `gemini-helium` with `gemini-3.8-flash` as a fallback. |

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

See the [working agreement](AGENTS.md) and [review guide](docs/review.md) for contributions.

## Credits and licence

Unfurl's code is available under the [MIT License](LICENSE). Third-party work retains its own licence. See the [third-party notices](docs/third-party.md) and [sound credits](docs/sound-credits.md).
