# Unfurl

**Draw a few strokes on paper in Unfurl. Step inside, and your drawing grows into a world around you.**

Unfurl is a spatial painting app for PICO headsets, built in native Kotlin with the PICO Spatial SDK. You sketch on a sheet of rice paper in black ink. When you enter, the ink blooms into colour and the drawing stands up as a solid, three-dimensional scene in the style of blue-green Chinese landscape painting. The world you entered surrounds you: a ground that reaches to the horizon, a sky, soft shadows and things that move by themselves. You can look at it from the side and from behind. Return, and it folds back into the ink on the paper.

Formerly Inkweaver; the package name and repository keep the old name.

## What the app does today

- Draw on paper with a brush; a touch of the water bowl washes the last line off. Then press the red seal.
- The strokes are inflated into a solid shape that stands in ink at once, and colour runs out from the lines.
- At the same moment a picture of the drawing may be sent to an AI design service. Its answer describes a being and its world, which take the place of the first one. If no answer comes, the device itself makes a being from the strokes.
- Worlds are painted on land, on and under water and in the air, with hills, far ridges, plants, buildings, animals, weather and spatial sound.
- A living being walks, swims or flies, has a life of its own when left alone, and answers a person who comes near or touches it.
- Inside, one touch of the jade seal ends the world: the finished sheet gets its story, is rolled up and a blank one rises. The back key returns to the drawing without ending it.

**Unfurl has not been run on a headset.** All testing so far is the emulator and offline unit and geometry checks. Frame rate and comfort on real hardware are unknown.

Nothing is deployed: a debug build uses the local AI service (`tools/ai-bridge`, see [docs/ai-designer.md](docs/ai-designer.md)); a release build asks only the `https` address given at build time ([docs/release.md](docs/release.md)). What is in the app from others is listed in [docs/third-party.md](docs/third-party.md), and a first run on hardware can follow [docs/headset-test.md](docs/headset-test.md). There is no licence file yet.

## Build and run

Observed on the development machine: Apple silicon Mac, 16 GB RAM, Java 22, Gradle 8.13 (via the checked-in wrapper), Kotlin 2.1.20, Android compile/target SDK 35, PICO Spatial SDK 6.3.4, PICO Emulator 6.3.1. These are what was used, not minimums.

Gradle lives in the `pico/` directory. From there, run the unit tests, build both APKs and run lint:

```sh
cd pico
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lint --no-daemon --max-workers=2
```

The debug APK is written to `pico/app/build/outputs/apk/debug/app-debug.apk`.

To run it, start the PICO emulator, then install and launch with the PICO CLI (replace `DEVICE_ID` with the serial from the device list):

```sh
pico-cli device list
pico-cli app install --replace pico/app/build/outputs/apk/debug/app-debug.apk --device DEVICE_ID
pico-cli app launch dev.inkweaver.app --device DEVICE_ID
```

A launch request succeeding does not by itself prove the scene is visible; check the running app and the logs. See [Inkweaver_Kotlin_Kickoff.md](Inkweaver_Kotlin_Kickoff.md) for the full environment setup and the PICO CLI references.

The AI service and the art and reference checks have their own tests, in Python from the repository root:

```sh
python3 tools/ai-bridge/check_bridge.py
(cd tools/art && python3 -m unittest check_ink_materials)
python3 tools/verify_lights.py
python3 tools/verify_whale.py
```

## The parts

```
paper (content/) --strokes--> form/ --solid shape and world layout--> paint/ --drawable data--> the stage
        |                       ^                                        ^
        +--picture--> ai/ --design (JSON)--+              touch/ (how a being behaves), sound/
```

Kotlin sources are under `pico/app/src/main/java/dev/inkweaver/app/`:

- `content/`: the paper, the brush, Enter and Return (`HomeStage`, `TransitionDriver`, `EnterWorldTimeline`, `AiCompletion`).
- `form/`: strokes or a design become solids and places (`FormEngine`, `DesignParser`, `Sculptor`, `LocalDesign`, `WorldLayout`).
- `paint/`: the painted world and the moving body (`PaintedWorld`, `WorldSceneController`, `MountedWorld`, `PartRig`).
- `touch/`: behaviour (`LifePlayer`, `Relationship`, `OwnRunner`, `ActPlayer`).
- `sound/`: spatial audio. `ai/`: the client of the design service. `geometry/`, `interaction/`, `platform/`: coordinates, input and app entry.

A debug build also has a stage for viewing worlds directly; it is not part of a release build.

Design contracts: [docs/form-design.md](docs/form-design.md), [docs/paint-design.md](docs/paint-design.md), [docs/sound-design.md](docs/sound-design.md), [docs/ai-designer.md](docs/ai-designer.md), [docs/hosting.md](docs/hosting.md). The working agreement is in [AGENTS.md](AGENTS.md); the review rules are in [docs/review.md](docs/review.md) and the delivery form in [docs/delivery.md](docs/delivery.md). The coordinate contract of the first study is in [Inkweaver_Kotlin_Kickoff.md](Inkweaver_Kotlin_Kickoff.md); its plan is superseded.

## How it was made

The product owner is a person and judges the picture. The code was written and reviewed with AI coding agents; each change was reviewed by a different agent than its author.

## Licence

The code is under the [MIT License](LICENSE). Libraries and models of others keep their own licences ([docs/third-party.md](docs/third-party.md)), and so do the sounds ([docs/sound-credits.md](docs/sound-credits.md)).
