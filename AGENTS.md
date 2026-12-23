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

- Work on the named branch. Push only your assigned branch when authorized. Open a draft PR to main with the completed [delivery form](docs/delivery.md) in its body. Never push directly to main, merge your own PR or force-push. If access fails, return the patch and report privately.
- The project manager tracks Ready, Active, Review, Rework, Blocked and Accepted. Ready means a brief exists. Active requires an acknowledgement with the base SHA. Review requires an immutable candidate SHA and evidence. No untested claim counts as passed.
- Every substantial deliverable, including integration, is reviewed by a different person in a clean session using the [review brief](docs/review.md). The author cannot choose the verdict. If independence is unavailable, mark Blocked.
- Failed criteria go back to the author on the same branch with a reproduction, the expected and observed behaviour, the required change and a retest. Every changed SHA needs a fresh review. Missing evidence blocks acceptance.
- The project manager records Accepted only after a clean PASS on the exact SHA, the required regression results and a review of the final diff. Affected checks are rerun after integration. The product owner authorizes publishing. These are process rules, not enforced GitHub branch settings.
