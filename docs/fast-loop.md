# The fast loop: which way for which question

Take the first way that can answer the question.

| Question | Way | Time |
|---|---|---|
| Does a body still stand, walk, keep its form and show? | `tools/fast.sh walk\|life\|form\|look [seed]`, first of all | 10 to 15 s |
| Does my change compile and keep its tests? | tests of the change only: `testDebugUnitTest --tests '*XTest'` | seconds to 1 min |
| What does the being look like? Colours, shape, pose, motion | `pico/look.sh` | 3 s |
| Before beside after | `look.sh keep old`, change, build, `look.sh ... --before old` | 6 s |
| Sky, water, grass, fog, post effects, the app's own flow | `tools/shots.sh` inside one emulator turn | 8 min for 12 scenes |
| Does everything still hold? | full suite and release build, in the cloud | the reviewer runs it |

## fast lanes

Lane first, Gradle once at the end. `tools/fast.sh form` compiles what needs no Android (only changed files after the
first run, which takes about a minute) and checks 40 made-up beings from a new seed; give the seed to see them again.
`walk` and `form` write a picture sheet (`pico/build/fast/`), a red bar marks a broken law. Some laws are over their
limit on today's code: they are counted as open. Run `<lane> <seed> --keep` before your change and `<lane> <seed>`
after it: red means a being got worse. `--break` puts a known fault in and must end in FAIL. `--full` compiles all
again. `tools/fast.sh look answer.json out.png` is `look.sh` without the Gradle run. Two cores, low priority.
Not covered: the stage and other classes that need Android or PICO, a second being with a skin pattern, eyes seen
from the front (the gate has that), and the world around the being.

## look

A picture from the classes compiled last: no Gradle, no emulator. Write the class path once:
`testDebugUnitTest --tests '*LookClasspathTest' --rerun`. After a code change compile (any test run does), then:

    pico/look.sh pico/app/src/test/resources/ai/answer-cat.json --mood dawn --ground grass \
        --from person --at 3 --times 0,2,4 out.png

`look.sh` without arguments lists all words. It draws the app's meshes, colours, skins and light, moved by the
real motor. It does not draw what the emulator draws beyond them. Compared with the emulator (cat, meadow, dawn):
the being, its pattern, face and the ground colour agree; `look` has a flat sky (no sun or clouds), no grass
blades, no water or fog, fewer far things, no contact shadow, and a heavier outline. Judge those on the emulator.

## shots

    python3 emu.py NAME 12 -- bash tools/shots.sh pico/app/build/outputs/apk/debug/app-debug.apk tools/scenes.txt out/

Write every scene of the turn into the list first; the script says how in its first lines. It installs once,
waits for each world, takes the pictures and names the scenes that failed.

## Tests that stay fast

- Run loops over bodies, seeds or answers with `parallelStream()`; collect failures in a synchronized list.
- Do not write pictures from tests. Pictures come from `look`.
- Check a lasting rule (no hole, no NaN, triangle budget, colours in range) where a test has built the world already,
  instead of building it again.
