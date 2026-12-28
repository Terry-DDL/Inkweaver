# Shared by the studio scripts. Source it, do not run it.
set -uo pipefail
REPO="Terry-DDL/Inkweaver"
TRUNK="feat/body"                       # the only integration branch
MIRROR="feat/next-2"                    # always the same commit, so that GitHub closes the pull requests
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TREE="${STUDIO_TREE:-/tmp/ci-m}"        # the worktree in which everything is merged and tested
SDK="${ANDROID_HOME:-/opt/sdk}"
die() { echo "STOP: $*" >&2; exit 1; }
api() { gh api "repos/$REPO/$1" "${@:2}"; }
pr_of() { api "pulls?state=open&head=${REPO%%/*}:$1&per_page=1" --jq '.[0].number // empty'; }
# A change needs another developer's eyes when it is large or touches what a person must never lose.
CORE='content/(HomeStage|HandStage|TransitionDriver|EnterWorldTimeline|DeskFlow|ScrollDesk|DeskSheet|FreeInk|ScrollWayIn|Seal|SumiInk)'
needs_review() {   # base head -> prints the reason, or nothing
  local n files
  n=$(git -C "$TREE" diff --numstat "$1...$2" -- 'pico/app/src/main/*.kt' | awk '{a+=$1+$2} END{print a+0}')
  files=$(git -C "$TREE" diff --name-only "$1...$2" -- 'pico/app/src/main/*.kt' | grep -E "$CORE" | xargs -r -n1 basename | tr '\n' ' ')
  if [ "$n" -gt 200 ]; then echo "$n changed lines in src/main"; elif [ -n "$files" ]; then echo "touches $files"; fi
}
