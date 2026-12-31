# Unfurl

**Draw a world. Step inside it.**

Sketch in ink on rice paper and press the red seal. Your drawing takes shape as a world you can walk through, inspired by blue-green Chinese landscape painting. A creature might turn to meet your hand, swim past you or call from across the scene. Tap the jade seal to return to the desk and see your drawing again.

Built for the PICO Space Program with native Kotlin and the PICO Spatial SDK. Tested in the official PICO emulator.

[Try it in the emulator](#try-it-in-the-emulator) · [How it works](#how-it-works)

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

## How it works

Unfurl builds an initial 3D form from the strokes. With a design service connected, it sends an image of the sketch and receives a structured description of the creature and its surroundings. The Kotlin app builds and animates that scene. If the service is unavailable, the on-device path still builds a world from the drawing.

The [form and world design](docs/form-design.md) and [rendering design](docs/paint-design.md) describe how shapes, materials and movement fit together.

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

Terry Zhou led the creative direction, playtesting and release decisions. AI coding agents helped implement, test and review the app. The optional design service supports Gemini through the [AI bridge](docs/ai-designer.md).

Unfurl's code is available under the [MIT License](LICENSE). Third-party work retains its own licence. See the [third-party notices](docs/third-party.md) and [sound credits](docs/sound-credits.md).
