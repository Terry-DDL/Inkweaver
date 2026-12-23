# Independent review

Every substantial change is reviewed by someone who did not write it, in a clean session with no memory of the author's work. The reviewer reads the brief, the full diff and the files it touches, runs the tests once, and returns one verdict: PASS, REWORK or BLOCKED. The reviewer does not fix the code.

The product owner alone judges how the app looks, moves and feels, by trying it on the emulator or a headset. Reviewers do not judge the picture, record no videos and compare no frames. A visual fault seen while running the main flow is written as one note and never changes the verdict.

## Send back (REWORK)

1. **Reinvented wheels.** The PICO SDK, Compose, Android, Kotlin or this repository already does it and we wrote it again without a stated reason. Name the existing API or file.
2. **Hard to maintain.** One file or function with many jobs, copied logic or copied numbers, hidden coupling, state in several places, dead code, or names and comments that mislead.
3. **Hidden danger.** Leaks, races, stale data, missing cancellation, unbounded growth, wrong threads, failure paths nobody handles, or limits that break with the next planned feature.
4. **Blocks the plan.** A contract or structure the next tasks cannot build on without tearing it up. The brief lists those next tasks.
5. **Broken basics.** A crash, a lost drawing, a main flow that does not work, secrets or private paths, a release build with debug entries or unwanted permissions, or a test that cannot catch the failure it claims to catch.

## Do not send back

Small visual jumps, timing, colours, tiny gaps and matters of taste. Write them as notes for the polish list.

## How to review

- Read the whole diff and the files it touches. Look at size, responsibility and duplication first.
- For every self-written mechanism, search the SDK documentation and this repository before judging it.
- Ask of each part: what happens when the next feature arrives, and who will understand this in a month.
- Give at most ten findings, most serious first, each with the file, the reason, the existing alternative and the smallest correction.
- Run the tests once. One pass through the main flow is enough to see that it starts, enters, returns and keeps the drawing.

## The verdict

- **PASS**: every required behaviour is reproduced and no material issue is open.
- **REWORK**: a demonstrated failure, a missing requirement or an unjustified duplicate goes back to the author with a reproduction, the expected and observed result, and the required change.
- **BLOCKED**: a needed input or access is missing; name it and who can supply it.

The author cannot choose the verdict and cannot review their own change. After a fix, a fresh review repeats the failed cases and the relevant regressions before acceptance.
