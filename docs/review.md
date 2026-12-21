# Independent acceptance assignment

Use a new reviewer for each major task or changed candidate. The author, an implementation participant or a session inheriting their context is ineligible. Disable shared memory or use a separate clean session. Disclose any unavoidable exposure. Stop as BLOCKED if independence cannot be established.

## Inputs and order

1. Codex supplies only the task brief, working agreement, referenced contract, base and candidate SHAs, and access to a clean checkout. Keep author chat, summaries, PR discussion, previous verdicts and answers hidden. Never modify the candidate.
2. For IW-04 first show a separate unbriefed observer two unlabeled silent takes, in random order, before revealing the brief. Record what changed and what survived entry. Then reveal requirements.
3. Write a timestamped test plan with expected results and at least one original counterexample before inspecting implementation. Check out the exact SHA, inspect the full base-to-head diff and run your own tests. Match each requested behavior to a direct observation. Include failure, reset, boundary and regression cases as applicable.
4. Inspect existing repository utilities, version-matched SDK examples and suitable libraries. Identify unnecessary custom work, duplicate state, dead dependencies, unrelated changes and license risks. Verify English-only output and absence of secrets. Check omissions as carefully as happy paths.
5. Lock observations first. Only then compare author evidence, resolve discrepancies and check prior finding IDs for a retest. A build alone cannot establish an interaction. If runtime evidence or hardware access is missing, mark BLOCKED.

## Return an English review on the exact candidate

Record reviewer identity, isolation statement, task ID, base and tested SHA, commands, environment, independent cases, observed results, reuse audit, scope audit, limitations and verdict. For each finding include ID, requirement, severity, file or timestamp, smallest reproduction, expected and observed result, required correction and retest.

- PASS requires every mandatory criterion reproduced and no unresolved material issue.
- REWORK returns a demonstrated failure, missing requirement or unjustified duplicate to the original owner. Do not implement the fix.
- BLOCKED identifies the missing input or access and the owner who can resolve it.

Codex records the verdict and sends the owner the findings. The owner fixes the original branch, adds a regression check and supplies a new SHA. A new clean review must repeat failed cases and relevant regressions before acceptance.
