# Implementation report

Copy this form into the English draft PR body. Keep the report outside the candidate tree so the SHA stays stable. Do not send it to the reviewer before their independent observations are recorded.

- Task ID, author, branch, base SHA, candidate SHA and affected paths
- Requirement IDs and what changed for each
- Existing APIs, examples and repository code inspected, with exact paths or links
- Reuse decision, unavoidable new work, license or attribution and alternatives rejected
- Build and test environment, exact commands, input and expected versus observed output
- For each criterion record PASS, FAIL or NOT RUN with evidence and limitations
- For interactive work include cold launch, repeat operation, failure or reset, and sanitized uncut emulator footage tied to this build
- Regressions, untested cases, known blockers and rollback instructions
- Rework round, previous finding IDs, specific fixes and retest results
- One next action for Codex

Keep private captures outside Git. Supply only approved, sanitized evidence through the private project channel. Use actual output. A plan, mock or simulated test must be labelled.
