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
# What GitHub says about a commit, the newest run of each check: "running", "green", or one line for each red check with its newly red tests.
judge_checks() {   # sha
  local all bad id name reds
  all="$(api "commits/$1/check-runs?per_page=100" --jq '[.check_runs[]] | group_by(.name) | map(max_by(.id))[] | [.id,.status,(.conclusion // "-"),.name] | @tsv')" || return 1
  [ -n "$all" ] || { echo none; return; }
  cut -f2 <<< "$all" | grep -qv '^completed$' && { echo running; return; }
  bad="$(awk -F'\t' '$3 != "success" && $3 != "skipped" && $3 != "neutral"' <<< "$all")"
  [ -n "$bad" ] || { echo green; return; }
  while IFS=$'\t' read -r id _ _ name; do
    reds="$(api "check-runs/$id/annotations?per_page=50" --jq '.[] | select((.title // "") | test("newly red twice")) | .message' | grep -oE '^[A-Za-z0-9_]+\.[^:]+' | sort -u)"
    if [ -n "$reds" ]; then sed 's/^/red /' <<< "$reds"; else echo "broken $name"; fi
  done <<< "$bad"
}
# Waits until GitHub has finished; then only green, or red with nothing that is not red on the trunk as well, lets a branch through.
checks_allow() {   # sha trunk-sha
  local said trunk new end=$(( $(date +%s) + ${STUDIO_WAIT:-540} ))
  while :; do
    said="$(judge_checks "$1")" || die "GitHub does not answer about the checks of ${1:0:7}"
    case "$said" in
      running) [ "$(date +%s)" -lt "$end" ] || { echo "WAIT: the checks of ${1:0:7} still run on GitHub, start merge.sh again in a few minutes (nothing pushed)" >&2; exit 3; }; sleep 20 ;;
      none) die "no checks ran for ${1:0:7}: open a pull request first" ;;
      green) echo "checks of ${1:0:7}: finished, nothing newly red"; return 0 ;;
      *) break ;;
    esac
  done
  grep -q '^broken' <<< "$said" && { echo "$said" >&2; die "a check of ${1:0:7} broke without naming a test (build, scripts or a dead run): look at its annotations"; }
  trunk="$(judge_checks "$2")"
  new="$(comm -23 <(sort -u <<< "$said") <(sort -u <<< "$trunk"))"
  [ -z "$new" ] || { echo "$new" >&2; die "newly red on GitHub, green or unknown on the trunk ${2:0:7}: nothing pushed"; }
  echo "checks of ${1:0:7}: finished; red, and red on the trunk ${2:0:7} as well: $(sed 's/^red //' <<< "$said" | tr '\n' ' ')"
}
