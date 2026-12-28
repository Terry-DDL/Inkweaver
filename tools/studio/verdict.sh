#!/bin/bash
# Writes an independent review onto its pull request. merge.sh lets nothing through without it.
# tools/studio/verdict.sh BRANCH REPORT.md REVIEWER      REVIEWER had a clean session, any model: gpt | sonnet | claude1 | agy2
. "$(dirname "$0")/common.sh"
[ $# -eq 3 ] || die "use: verdict.sh BRANCH REPORT.md REVIEWER"
B="$1"; R="$2"; WHO="$3"
[ -s "$R" ] || die "no report: $R"
[ "$(wc -c < "$R")" -ge 400 ] || die "the report is empty or cut off: that is no verdict, order the review again"
git -C "$TREE" fetch -q origin || die "fetch"
SHA="$(git -C "$TREE" rev-parse -q --verify "origin/$B")" || die "no branch $B"
V="$(head -5 "$R" | grep -oE '\b(PASS|REWORK|BLOCKED)\b' | head -1)"
[ -n "$V" ] || die "no PASS, REWORK or BLOCKED in the first five lines"
grep -q "${SHA:0:7}" "$R" || die "the report does not name ${SHA:0:7}, the head of $B: it was written for another state, review again"
grep -qE '/Users/|AIza|sk-[A-Za-z0-9]{20}' "$R" && die "a private path or a key in the report"
N="$(pr_of "$B")"; [ -n "$N" ] || die "no open pull request for $B"
printf 'Independent review\n\nCandidate: %s\nVerdict: %s\nReviewer: %s\n\nFindings:\n\n%s\n' "$SHA" "$V" "$WHO" "$(grep -E '^[0-9]+\. ' "$R" | cut -c1-240)" > /tmp/verdict.txt
api "issues/$N/comments" -F body=@/tmp/verdict.txt --jq '.html_url' || die "GitHub refused the comment"
echo "$V for $B ${SHA:0:7} written on #$N"
