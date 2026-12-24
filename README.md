# Inkweaver

**Draw a few strokes on paper. Step inside, and your drawing grows into a world around you.**

Inkweaver is a spatial painting app for PICO headsets, built in native Kotlin with the PICO Spatial SDK. You sketch on a sheet of rice paper in black ink. When you enter, the ink blooms into colour and the drawing stands up as a solid, three-dimensional scene in the style of blue-green Chinese landscape painting. The world you entered surrounds you: a ground that reaches to the horizon, a sky, a flowering tree, soft shadows and petals drifting down. You can look at it from the side and from behind. Return, and it folds back into the ink on the paper.

## What the app does today

- Draw on paper with a brush, then press Enter.
- The strokes are read into a form engine, which inflates them into a solid shape, and a painter dresses the scene in colour over about two seconds while the ink spreads outward.
- Four land worlds and an underwater world stand complete around you: a flowering meadow, a snow field, a lake, a Silk Road desert with far dunes, tamarisk, a camel caravan and a beacon tower, and a sunlit seabed with kelp, coral, sea grass, bubbles and schooling fish. Each has its own near ground, scattered plants, animals and structures, a sky and a mood.
- When you enter, your drawing can also be sent to a local AI design service (`tools/ai-bridge`) that reads what you meant and returns a richer design; the app swaps worlds smoothly while in ink, and keeps your own drawing if the service is offline.
- Spatial sound accompanies each world: an ambient bed, positioned point sounds, brush strokes and Enter/bloom/Return cues.
- Press Return to go back to the paper with your strokes intact. Reset clears the paper.

A debug build also carries a separate stage for viewing worlds directly; it is not part of the shipping app.

- Touch the world and it answers: a touched creature turns its front toward you, a touched school of fish darts apart and regathers, and touching the seabed sends a short burst of bubbles rising. Touching the old tree or the painted guqin only sounds a chime so far, with no motion.

### Not finished yet

- **Richer interaction.** The old tree and the guqin react with a chime only; they have no motion or sound beyond that yet.
- **Hosted AI service.** The hosted server code and container are ready (`tools/ai-bridge`, [docs/hosting.md](docs/hosting.md)), but nothing is deployed yet. A build from this repository needs the local service for the AI.
- **Licence.** There is no licence file yet; the owner has not chosen one.

**Inkweaver has not been run on a headset.** All testing so far is the emulator and offline unit and geometry checks. Frame rate and comfort on real hardware are unknown.

## Build and run

Observed on the development machine: Apple silicon Mac, 16 GB RAM, Java 22, Gradle 8.13 (via the checked-in wrapper), Kotlin 2.1.20, Android compile/target SDK 35, PICO Spatial SDK 6.3.4, PICO Emulator 6.3.1. These are what was used, not minimums.

Gradle lives in the `pico/` directory. From there, run the unit tests and build the debug APK:

```sh
cd pico
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon --max-workers=2
```

The APK is written to `pico/app/build/outputs/apk/debug/app-debug.apk`.

To run it, start the PICO emulator, then install and launch with the PICO CLI (replace `DEVICE_ID` with the serial from the device list):

```sh
pico-cli device list
pico-cli app install --replace pico/app/build/outputs/apk/debug/app-debug.apk --device DEVICE_ID
pico-cli app launch dev.inkweaver.app --device DEVICE_ID
```

A launch request succeeding does not by itself prove the scene is visible; check the running app and the logs. See [Inkweaver_Kotlin_Kickoff.md](Inkweaver_Kotlin_Kickoff.md) for the full environment setup and the PICO CLI references.

Two offline geometry checks from the early study still run from the repository root and cover coordinates only, no rendering:

```sh
python3 tools/verify_lights.py
python3 tools/verify_whale.py
```

## Code structure

Kotlin sources are under `pico/app/src/main/java/dev/inkweaver/app/`:

- `content/` — the paper, the brush, Enter and Return (`HomeStage`, `TransitionDriver`, `EnterWorldTimeline`).
- `form/` — the form engine: strokes, or an AI design, become a solid shape (`FormEngine`, `DesignParser`); `Settings` keeps the world matched to its subject; `WorldLayout` places things.
- `paint/` — the painted world: `PaintedWorld` produces the drawable data; `PaintedBatchRenderer`, `WorldSceneController` and `SharedEnvironment` draw it.
- `sound/` — spatial audio playback (`WorldSound`, `SoundBackend`, `SoundTuning`, `SoundPlan`, `SoundEvent`).
- `ai/` — the client for the AI design service.
- `geometry/`, `interaction/`, `platform/` — coordinates, spatial input and app entry.

Design contracts: [docs/form-design.md](docs/form-design.md), [docs/paint-design.md](docs/paint-design.md), [docs/sound-design.md](docs/sound-design.md), [docs/ai-designer.md](docs/ai-designer.md), [docs/hosting.md](docs/hosting.md). The working agreement is in [AGENTS.md](AGENTS.md); the review rules are in [docs/review.md](docs/review.md) and the delivery form in [docs/delivery.md](docs/delivery.md).

## AI tools

**In the app:** an optional AI turns a drawing into a design during Enter. The app sends only a picture to a small service and never holds a key, a prompt or a model name. In development that service is `tools/ai-bridge`, which runs on your own computer and uses the Gemini API (`gemini-helium`, falling back once to `gemini-3.8-flash` on 429/503) or your signed-in Antigravity CLI. Hosted deployment code is ready, though nothing is running yet, so a build from this repository needs the local service for the AI. A release build has no service address and always falls back to the drawing you made.

**In development:** the app and its content were built with the help of coding agents (Claude Code, Antigravity, Kiro, Codex). The product owner is human; the project manager is itself an AI, Claude, and Codex before it. Each change was reviewed by a different agent, agents reviewed one another's work, and the product owner judged the picture by trying the app himself. The work briefs and reviews are kept outside this repository.

## Superseded pages

These pages describe an earlier design (pulling depth from a single whale stroke) that was set aside. They are kept for history and are not current:

- [Inkweaver_Kotlin_Kickoff.md](Inkweaver_Kotlin_Kickoff.md) — still useful for the environment setup; its geometry contract and whale study are from the earlier plan.
- [docs/first-tasks.md](docs/first-tasks.md) and [docs/tasks/](docs/tasks/) — the first task board (IW-01 to IW-04).
- [docs/design-rounds.md](docs/design-rounds.md), [docs/interaction/spatial-ink-edit.md](docs/interaction/spatial-ink-edit.md) and [GLOSSARY.md](GLOSSARY.md) — early product notes.
