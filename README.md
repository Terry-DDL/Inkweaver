# Inkweaver

**Lift a brushstroke off the page. Step inside your painting.**

Inkweaver is a spatial ink painting tool in development for PICO. Imagine a whale drawn on a sheet of paper. Pull one part of its back toward you. From the original viewpoint the whale keeps its silhouette. Lean sideways and a strand of ink hangs in the air. A distant ridge rises with your hand. Push the strand halfway back and the peak follows.

When the paper dissolves into mist, the mountain you shaped is still on the same side. One stroke carries two forms. Moving your hand changes its depth. Moving your head reveals how they connect.

The whale is our first study. The longer-term canvas welcomes objects, lettering and abstract marks. We will test whether optional assistance can enrich the surroundings while preserving the artist's intent. The first experience must work offline.

## What works today

The Kotlin Stage template built a debug APK with PICO Spatial SDK 6.3.4. Emulator 6.3.1 started and the installer sent a launch request. The baseline HomeStage is empty. The room alone cannot confirm a visible app. Offline checks cover coordinates only. The interaction above is our target.

## Start here

- [Assignments and live status](docs/first-tasks.md) lists owners, dependencies and review gates.
- [Working agreement](AGENTS.md) governs every change. Read your assigned brief before starting.
- [Build and milestones](Inkweaver_Kotlin_Kickoff.md) covers local setup and the geometry contract.
- [Product decisions](docs/design-rounds.md) and [glossary](GLOSSARY.md) distinguish the first demo from the larger vision.

From the repository root run these offline geometry checks.

```sh
python3 tools/verify_lights.py
python3 tools/verify_whale.py
```
