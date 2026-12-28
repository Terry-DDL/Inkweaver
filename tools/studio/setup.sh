#!/bin/bash
# A new cloud workspace, from a clone of this repository (whole history) to the first merge. Safe to run again.
. "$(dirname "$0")/common.sh"
ROOT="$(git -C "$HERE" rev-parse --show-toplevel)"
git -C "$ROOT" config user.name "Terry Zhou"
git -C "$ROOT" config user.email "220767879+Terry-DDL@users.noreply.github.com"
[ "$(git -C "$ROOT" rev-parse --is-shallow-repository)" = false ] || die "the clone is shallow: git fetch --unshallow"
gh api "repos/$REPO" --jq .permissions.push 2>/dev/null | grep -q true || die "no write access to $REPO"
if [ ! -d "$SDK/platforms/android-35" ]; then
  mkdir -p "$SDK/cmdline-tools" && cd /tmp || die "no $SDK"
  [ -s /tmp/clt.zip ] || curl -fsSL -o /tmp/clt.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip || die "dl.google.com refused"
  T="$(mktemp -d)" && unzip -q /tmp/clt.zip -d "$T" && mv "$T/cmdline-tools" "$SDK/cmdline-tools/latest"
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses > /dev/null 2>&1
  "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" "platforms;android-35" "build-tools;35.0.0" "platform-tools" > /tmp/sdk.log 2>&1 || die "SDK, see /tmp/sdk.log"
fi
git -C "$ROOT" fetch -q origin
[ -e "$TREE/.git" ] || git -C "$ROOT" worktree add -q --detach "$TREE" "origin/$TRUNK" || die "worktree"
echo "ready: $TREE at $(git -C "$TREE" rev-parse --short HEAD), SDK in $SDK"
echo "First build: about 6 minutes. If Maven answers 429 and Gradle says 'Could not find': wait two minutes, run the same again, never --refresh-dependencies."
