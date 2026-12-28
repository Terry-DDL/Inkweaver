#!/bin/bash
# The one way into the trunk. tools/studio/merge.sh BRANCH 'TestName*' ...
# Refuses without a PASS for exactly this commit, waits for the checks on GitHub to end (exit 3: still running) and refuses when they
# show a red test that is neither in known-red.txt nor red on the trunk; then runs the tests, refuses on a red one that is green on the trunk, pushes, writes it on the PR.
# After solving a conflict by hand (git add): tools/studio/merge.sh --go
# Runs from a copy: the checkout below may change this very file.
if [ -z "${STUDIO_COPY:-}" ]; then STUDIO_COPY="$(mktemp -d)"; export STUDIO_COPY; cp -r "$(dirname "$0")/." "$STUDIO_COPY"; exec bash "$STUDIO_COPY/merge.sh" "$@"; fi
. "$(dirname "$0")/common.sh"
STATE=/tmp/studio-merge.state
cd "$TREE" || die "no worktree $TREE: run setup.sh"
if [ "${1:-}" = --go ]; then
  [ -s "$STATE" ] || die "nothing to go on with"
  mapfile -t A < "$STATE"; B="${A[0]}"; SHA="${A[1]}"; TESTS=("${A[@]:2}")
  git diff --name-only --diff-filter=U | grep -q . && die "still conflicts"
  git grep -nE '^(<<<<<<<|>>>>>>>)' -- pico | head -3 | grep . && die "conflict marks left"
  # A first --go may have committed the merge already and stopped at a red test: what was repaired since goes into it.
  if [ -e "$(git rev-parse --git-path MERGE_HEAD)" ]; then git commit -q --no-edit || die "commit"
  elif [ "$(git rev-parse -q --verify 'HEAD^2')" != "$SHA" ]; then die "HEAD is not the merge of $B, start again"
  elif ! git diff --cached --quiet; then git commit -q --amend --no-edit || die "commit"; fi
else
  [ $# -ge 2 ] || die "use: merge.sh BRANCH 'TestName*' ...  (at least one test of what changed)"
  B="$1"; shift; TESTS=("$@")
  git fetch -q origin || die "fetch"
  [ -z "$(git status --porcelain --untracked-files=no)" ] || die "$TREE is not clean"
  SHA="$(git rev-parse -q --verify "origin/$B")" || die "no branch $B"
  git merge-base --is-ancestor "$SHA" "origin/$TRUNK" && die "$B is in the trunk already"
  WHY="$(needs_review "origin/$TRUNK" "$SHA")"
  if [ -n "$WHY" ]; then
    N="$(pr_of "$B")"; [ -n "$N" ] || die "no open pull request for $B"
    LAST="$(api "issues/$N/comments?per_page=100" --jq ".[] | select(.body | contains(\"Candidate: $SHA\")) | .body | capture(\"Verdict: (?<v>[A-Z]+)\").v" | tail -1)"
    [ "$LAST" = PASS ] || die "NOT REVIEWED: $B ${SHA:0:7} ($WHY), verdict for this commit: ${LAST:-none}. Order a review in a clean session, then verdict.sh."
  fi
  checks_allow "$SHA" "$(git rev-parse "origin/$TRUNK")" || exit $?
  git checkout -q --detach "origin/$TRUNK" || die "checkout"
  printf '%s\n' "$B" "$SHA" "${TESTS[@]}" > "$STATE"
  if ! git merge -q --no-ff -m "Merge ${B#feat/} into body" "$SHA"; then
    echo "CONFLICT in:"; git diff --name-only --diff-filter=U
    echo "Solve it in $TREE keeping what both sides want, git add, then: tools/studio/merge.sh --go"; exit 2
  fi
fi
run() {   # log, patterns... -> prints the red tests; what cannot be judged ends the script
  local log="$1" rc; shift; local args=() t; for t in "$@"; do args+=(--tests "*$t"); done
  ( cd pico && unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS && ANDROID_HOME="$SDK" timeout "${STUDIO_TIME:-560}" ./gradlew --build-cache --init-script "$HERE/fast.gradle" --console=plain \
    :app:compileDebugKotlin :app:testDebugUnitTest --max-workers=1 --continue "${args[@]}" ) > "$log" 2>&1
  rc=$?
  grep -E '^e: ' "$log" | head -5 | grep . >&2 && { echo "does not compile" > "$log.why"; return 1; }
  grep -qE 'No tests found|non-zero exit value 1[0-9][0-9]' "$log" && { echo "the tests did not run: pattern too wide or wrong" > "$log.why"; return 1; }
  [ $rc -eq 124 ] && { echo "time is up: fewer tests, or a larger STUDIO_TIME" > "$log.why"; return 1; }
  grep -E '^[A-Za-z0-9_]+ > .* FAILED' "$log" | sed -E 's/^([A-Za-z0-9_]+) > ([^ (]+).*/\1.\2/' | sort -u > "$log.red"
  [ $rc -ne 0 ] && [ ! -s "$log.red" ] && { echo "Gradle failed" > "$log.why"; return 1; }
  return 0
}
LOG="/tmp/studio-$(echo "$B" | tr / -)-$(date +%H%M%S)"
run "$LOG" "${TESTS[@]}" || die "$(cat "$LOG.why"), nothing pushed ($LOG)"
RED="$(cat "$LOG.red")"
if [ -n "$RED" ]; then          # was it red before? The trunk itself answers.
  MERGED="$(git rev-parse HEAD)"; mapfile -t R <<< "$RED"
  git checkout -q --detach "origin/$TRUNK" && run "$LOG-trunk" "${R[@]}"; OK=$?
  git checkout -q --detach "$MERGED" || die "cannot go back to $MERGED"
  [ $OK -eq 0 ] || grep -q 'No tests found' "$LOG-trunk" || die "the trunk could not be asked: $(cat "$LOG-trunk.why"), nothing pushed"
  NEW="$(comm -23 "$LOG.red" <(cat "$LOG-trunk.red" 2>/dev/null))"
  [ -n "$NEW" ] && { echo "$NEW"; die "red now and green on the trunk (or new and red), nothing pushed ($LOG)"; }
fi
git push -q origin "HEAD:refs/heads/$TRUNK" "HEAD:refs/heads/$MIRROR" 2> >(grep -v 'moved\|github.com' >&2) || die "push refused: the trunk has moved, start again"
NOW="$(git rev-parse HEAD)"
[ "$(git ls-remote origin "refs/heads/$TRUNK" "refs/heads/$MIRROR" | cut -f1 | sort -u)" = "$NOW" ] || die "the trunk on GitHub is not $NOW, look"
N="$(api "commits/$SHA/pulls" --jq '.[0].number // empty' 2>/dev/null)"
[ -n "$N" ] && printf 'Merged into %s\n\nCandidate: %s\nTrunk: %s\nTests: %s\nRed, and red on the trunk before: %s\n' "$TRUNK" "$SHA" "$NOW" "${TESTS[*]}" "$(echo ${RED:-none})" > /tmp/merged.txt && api "issues/$N/comments" -F body=@/tmp/merged.txt --jq '.html_url'
rm -f "$STATE"
echo "OK: $TRUNK = $MIRROR = ${NOW:0:7}  (red before as well: $(echo ${RED:-none}))"
