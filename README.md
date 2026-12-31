# Unfurl

**Draw a world. Step inside it.**

<p align="center">
  <img src="docs/images/unfurl-demo.webp" width="720" alt="A brush sketches a small serpent on paper. The paper unfolds into a sunset sea of clouds, where a jade serpent flies close and answers a hand, then the world folds back into the drawing.">
</p>

Sketch in ink on rice paper and press the red seal. Your drawing takes shape as a world you can walk through, inspired by blue-green Chinese landscape painting. A creature might turn to meet your hand, swim past you or call from across the scene. Tap the jade seal to return to the desk and see your drawing again.

Built for the PICO Space Program with native Kotlin and the PICO Spatial SDK. Tested in the official PICO emulator.

[Try it in the emulator](#try-it-in-the-emulator) · [From sketch to scene](#from-sketch-to-scene) · [AI and tooling](#ai-and-tooling)

## Make your first world

1. **Draw.** Pick up the brush and sketch something with a recognisable shape. Try a fish with a long tail or a pair of mountain peaks.
2. **Enter.** Press the red seal. As the paper unfolds around you, look for the features you drew. Move around the scene to see it from another angle, or bring your hand near a creature to see how it responds.
3. **Return.** Tap the jade seal once. Your sheet is still there when you get back.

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

## From sketch to scene

The drawing is both the starting point and the place you come back to. As the paper opens up, you can walk around the scene, look behind what you drew and approach a creature from a different angle.

```mermaid
flowchart TD
    Ink["Your ink strokes"] --> Local["On-device design"]
    Ink -. "Sketch image, when connected" .-> Bridge["Optional AI design service"]
    Bridge -. "Structured scene description" .-> Scene["Native Kotlin scene builder"]
    Local --> Scene
    Scene --> World["Explore the 3D world"]
    World --> Paper["Return to your drawing"]
```

**The draw–explore–return loop runs on the device.** With an AI service connected, a structured design can add a creature and its surroundings. When the service is unavailable, the device builds the world from the strokes. Geometry, placement, animation and interaction run in the app.

See the [world design](docs/form-design.md) and [rendering design](docs/paint-design.md) for the scene format and runtime.

## AI and tooling

Terry Zhou led the creative direction, playtesting and release decisions.

| Tool | Role |
| --- | --- |
| Claude Code with Claude Sonnet 5.6 | Implemented Kotlin features and verified builds in the PICO emulator. |
| OpenAI Codex with GPT-6.2 | Reviewed changes against specific builds and verified the integration. |
| Grok 4.7 | Contributed implementation and independent review. |
| PICO CLI and the official emulator | Installed builds, exercised controls and captured evidence from the running app. |
| Gemini via the optional design bridge | Converts a sketch image into structured scene data. The bridge is configured for `gemini-helium` with `gemini-3.8-flash` as a fallback. |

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
