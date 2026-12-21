# Inkweaver status board

Codex maintains this board. Ready means prepared for handoff, with no claim that an agent has started. Acknowledge with task ID, branch, base SHA and first risk. Return one PR link and candidate SHA for review.

| ID and brief | Implementation | State | Independent reviewer | Evidence |
| --- | --- | --- | --- | --- |
| [IW-01](tasks/IW-01.md) | Claude on the second computer | Ready | Fresh Antigravity session | Pending |
| [IW-02](tasks/IW-02.md) | Antigravity on the primary Mac | Ready | Fresh Kiro session with emulator access | Pending |
| [IW-03](tasks/IW-03.md) | Kiro | Ready | Fresh Claude session | Pending |
| [IW-04](tasks/IW-04.md) | Antigravity as integrator | Blocked on 01, 02 and 03 | Fresh agent with no implementation history and local emulator access | Pending |

Start 01, 02 and 03 in parallel on isolated branches from the same published baseline. Only 02 uses the primary emulator. Review 03 before sharing its unseen examples with 01's reviewer. Reviewers must be different agents from the authors and work from new sessions with no inherited chat or implementation memory. Substitute an independent local reviewer if a named tool cannot run a required test.

For every row track acknowledgement, branch, base, candidate, review link, verdict, rework count, next action and blocker in its PR and update the row at each handoff. Use the [delivery form](delivery.md) and [review instructions](review.md). No merge until acceptance. The next batch waits for the real interaction and cannot be inferred from a screenshot.
