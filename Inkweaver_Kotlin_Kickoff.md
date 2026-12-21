# Kotlin kickoff

## Reproduce the baseline

Use the repository root for Git and the existing pico directory for Gradle. The first Mac used Apple silicon, 16 GB RAM, Java 22.0.2, Gradle 8.13, Kotlin 2.1.20, Android API 35, PICO Spatial SDK 6.3.4 and Emulator 6.3.1. These are observations, not universal minimums. Use the checked-in wrapper. Never regenerate an existing project.

On another machine, check available space and the official host requirements. Set up the supported PICO CLI for the intended agent, preserving existing hosts. Run diagnostics and resolve SDK paths locally. Keep local.properties untracked. Project plugins and skills are generated per machine. Read any license prompts before accepting. The spatial editor and emulator are unnecessary for pure Kotlin work.

```sh
python3 tools/preflight.py
pico-cli doctor --format json
pico-cli project detect --project "$PWD/pico"
cd pico
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon --max-workers=2
```

Preflight reports tool paths, free disk and DNS resolution. It does not validate credentials. The original Mac used a private CLI prefix. Use the local installation on your own host. For interactive testing start the designated emulator, verify the serial with the device list and substitute that serial for DEVICE_ID.

```sh
pico-cli device list
pico-cli app install --replace app/build/outputs/apk/debug/app-debug.apk --device DEVICE_ID
pico-cli app launch dev.inkweaver.app --device DEVICE_ID
```

A successful launch request alone does not prove the scene is visible. Record a cold start, a second launch and actual input. If the view is blank, check the active app and logs before changing rendering. Keep captures private and share only sanitized evidence.

## One geometry contract

Use metres. Paper z = D = 2, width 1, x from -0.5 to 0.5, y up. The fixed reference eye is (0, 0.3, 0). The second projection center is (0, -0.3, 0). Adapt engine axes only at the rendering boundary. Moving the head changes the observation point, never the fixed reference eye.

For a point (x,y) pulled forward by axial depth d in [0,0.4], set s = (D-d)/D. The ink point is (x*s, 0.3+(y-0.3)*s, D-d). Its front projection stays (x,y). Its linked ridge is (x,y+0.6*d/(D-d)). At d=0.4 the added height is 0.15 m. A second visible shadow is optional. The same live samples must drive the stroke, ridge and later transition.

[Whale reference](tools/verify_whale.py) samples 129 points across an asymmetric arc. [Earlier fixtures](fixtures/ridges.json) describe a different flat waterline test with nine controls, 128 samples and an optional continuous red_u marker. Preserve that marker by interpolation if used. Never round to a vertex or confuse fixture height with pull depth. Run both checks from the README. They cannot verify input, image quality, stereo, persistence or performance.

## Cumulative planning budget

| Hours | Target and evidence |
| --- | --- |
| 0-4 | Empty Stage build, then visible target, three grab and reset cycles |
| 4-8 | Raise either side, push back and observe the front and side views |
| 8-12 | Check depth, rendering and first transition feasibility |
| 12-20 | Two silent 30-second takes from matched views and one unplanned pull. A blind viewer identifies the changed peak after entry |
| 20-32 | After the slice passes, add drawing, undo, unlink, save and reopen |
| 32-40 | Paper, ink, depth, restrained sound and unaided first use |
| 40-50 | Preserve a reproducible submission candidate, English capture, attribution and fallback build |
| 50-64 | Compare revisions on identical input and improve the weakest observed result |
| 64-72 | Choose at most one extension from live paper editing, print export, visiting or validated optional AI |
| 72-80 | Independent review, cold-start regression and final materials |

These are planning targets, not logged hours. If the ridge cannot be recognized by hour 20, stop adding features. Simplify the material or composition before abandoning the interaction.

## References

[CLI setup](https://developer.picoxr.com/document/pico-cli/quickstart-common/) | [Spatial quickstart](https://developer.picoxr.com/document/pico-cli/quickstart-spatial/) | [Command reference](https://developer.picoxr.com/document/pico-cli/command-reference/) | [Emulator](https://developer.picoxr.com/document/spatial-toolkit/install-pico-emulator/) | [SDK releases](https://developer.picoxr.com/document/spatial-sdk/release-notes/) | [Competition rules](https://pico-space-program.devpost.com/rules)
