# Inkweaver working agreement

Four roles share this repository:

- **Product owner** owns creative direction, budget and release approval, and judges how the app looks and feels.
- **Project manager** owns scope, briefs, assignments, evidence, review gates and integration decisions. The project manager does not write or fix app code.
- **Developers** implement work, each on a separate branch.
- **Independent reviewers** check a change they did not write, in a clean session.

Never silently expand a task.

## Before work

1. Read the assigned brief, this agreement and its named inputs. Check the remote branch and record the exact base SHA. Use a separate clean clone or worktree per developer. Never reset another person's working copy.
2. English only on GitHub: filenames, source comments, UI strings, documentation, examples, branch names, commits, issues, PRs, review notes and published captions. Translate and sanitize evidence before sharing. Keep private drafts and raw logs local.
3. Search this repository, the installed PICO version, official examples and available libraries first. Record the exact file or API, what was reused and the smallest remaining gap. Check licence and attribution. Prefer a suitable existing implementation. No parallel scaffolds, test frameworks or speculative abstractions.
4. Use the assigned paths only. No new dependencies, SDK changes, external services, credentials, paid calls or extra engines without the product owner's approval. No signing material, local settings, build outputs, private captures or personal data in Git. Do not install a second emulator on the same host.

## Delivery and acceptance

- `feat/body` is the only integration branch; `main` moves only after the product owner has tried a build and agreed. Work on the named branch, which starts from the newest `feat/body`. Push only your assigned branch when authorized. Open a draft PR with the completed [delivery form](docs/delivery.md) in its body. Never push directly to main, merge your own PR or force-push. If access fails, return the patch and report privately.
- The project manager tracks Ready, Active, Review, Rework, Blocked and Accepted. Ready means a brief exists. Active requires an acknowledgement with the base SHA. Review requires an immutable candidate SHA and evidence. No untested claim counts as passed.
- Every substantial deliverable is reviewed before it is merged, by a reviewer in a clean session who has seen neither the work nor the report of the author; any model may do it, the same one included, using the [review brief](docs/review.md). Substantial means more than about 200 changed lines in `src/main`, or any change to drawing, entering or returning. The reviewer gets the brief and the diff, not the author's report. An empty or broken review is no verdict. The author cannot choose the verdict. If independence is unavailable, mark Blocked.
- A brief names its `contract` (what others rely on: sizes, places, order in time) and its `proof` (one picture after a third of the time, beside the approved one).
- Before merging, the project manager writes one comment on the PR: candidate SHA, verdict, the tests that ran and their result, open findings.
- Failed criteria go back to the author on the same branch with a reproduction, the expected and observed behaviour, the required change and a retest. Every changed SHA needs a fresh review. Missing evidence blocks acceptance.
- The project manager records Accepted only after a clean PASS on the exact SHA, the required regression results and a review of the final diff. Affected checks are rerun after integration. The product owner authorizes publishing. Changes reach `feat/body` only through `tools/studio/merge.sh`: it refuses a substantial change without a PASS for exactly that commit (`tools/studio/verdict.sh` writes it on the pull request), checks on GitHub that have not ended or show a newly red test, a test that did not run and a newly red test in the merge. The rest are process rules, not enforced GitHub branch settings.
