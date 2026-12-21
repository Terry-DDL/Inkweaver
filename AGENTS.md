# Inkweaver working agreement

Terry owns creative direction, budget and release approval. Codex manages scope, contracts, assignments, evidence, rejection, status and integration decisions. Codex does not implement features or fix code. Antigravity, Kiro and Claude implement work in separate branches. The assigned integrator executes integration fixes. Never silently expand a task.

## Before work

1. Read the assigned Markdown brief, this agreement and its named inputs. For a blind review follow the review order first. Check the remote branch and record the exact base SHA. Use a separate clean clone or worktree per writer. Never reset another person's working copy.
2. English only on GitHub, including filenames, source comments, UI strings, documentation, examples, branch names, commits, issues, PRs, review notes and published media captions. Translate and sanitize evidence before sharing. Keep private drafts and raw logs local.
3. Search this repository, the installed PICO version, official examples and available libraries first. Record the exact file or API, what was reused and the smallest remaining gap. Check license and attribution. Prefer a suitable existing implementation. No parallel scaffolds, test frameworks or speculative abstractions.
4. Use the assigned paths only. No new dependencies, SDK changes, external services, credentials, paid calls or extra engines without Terry's approval. No signing material, local settings, build outputs, private captures or personal data in Git. Do not install an extra emulator on the same host.

## Delivery and acceptance

- Work on the named branch. Push only your assigned branch when authorized. Open a draft PR to main with the completed [delivery form](docs/delivery.md) in its body. Never push directly to main, merge your own PR or force-push. If access fails, return the patch and report privately.
- Codex tracks Ready, Active, Review, Rework, Blocked and Accepted. Ready means a brief exists. Active requires an owner acknowledgement with the base SHA. Review requires an immutable candidate SHA and evidence. No untested claim counts as passed.
- Every major deliverable, including integration, requires a different agent in a clean session. Use the [independent review brief](docs/review.md). The author cannot select the verdict. If isolation is unavailable mark Blocked.
- Codex returns failed criteria to the owner on the same branch. Record reproducer, expected and observed behavior, required change and retest. Every changed SHA needs a fresh independent review. Missing evidence blocks acceptance.
- Codex alone records Accepted after a clean PASS on the exact SHA, required regression results and review of the final diff. Rerun affected checks after integration. A changed combined result requires its own review. Terry authorizes publishing. These are process rules, not enforced GitHub branch settings.
