#!/bin/bash
# A picture of an answer without emulator or Gradle, from the classes compiled last (docs/fast-loop.md).
#   look.sh <answer.json> [options] out.png      options: see look.sh without arguments
#   look.sh keep <name>                          keep the compiled classes, to compare with: --before <name>
# Paths may be given from where you stand.
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
APP="$HERE/app"
CP="$APP/build/look-classpath.txt"
[ -f "$CP" ] || { echo "First once: build testDebugUnitTest --tests '*LookClasspathTest' --rerun"; exit 2; }
ALL="$(cat "$CP")"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
run() { (cd "$APP" && "$JAVA" -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xmx2g -cp "$1" dev.inkweaver.app.look.LookKt "${@:2}"); }
# The class folders of this build come before its libraries; a kept build stands in their place.
if [ "$1" = keep ]; then
  DEST="$APP/build/look/$2"; mkdir -p "$DEST"; n=0; : > "$DEST/classpath.txt"
  IFS=: read -r -a PARTS <<< "$ALL"
  for p in "${PARTS[@]}"; do
    case "$p" in
      "$APP"/*) n=$((n+1)); if [ -d "$p" ]; then mkdir -p "$DEST/$n"; cp -R "$p/." "$DEST/$n/"; p="$DEST/$n"; elif [ -f "$p" ]; then cp "$p" "$DEST/$n.jar"; p="$DEST/$n.jar"; fi ;;
    esac
    printf '%s:' "$p" >> "$DEST/classpath.txt"
  done
  echo "kept as $2"; exit 0
fi
ARGS=(); BEFORE=""
while [ $# -gt 0 ]; do
  case "$1" in
    --before) BEFORE="$2"; shift 2 ;;
    *) case "$1" in *.json|*.png) case "$1" in /*) ARGS+=("$1") ;; *) ARGS+=("$PWD/$1") ;; esac ;; *) ARGS+=("$1") ;; esac; shift ;;
  esac
done
if [ -n "$BEFORE" ]; then
  RAW="$APP/build/look/$BEFORE/last.raw"; N=${#ARGS[@]}
  run "$(cat "$APP/build/look/$BEFORE/classpath.txt")" "${ARGS[@]:0:$((N-1))}" --raw yes "$RAW"
  run "$ALL" "${ARGS[@]}" --join "$RAW"
else
  run "$ALL" "${ARGS[@]}"
fi
