#!/bin/bash
# The quality gate: tools/gate.sh [--quick | --store]. Needs a JDK and the Android SDK, no device and no emulator.
# GATE_GRADLE names another Gradle command; INKWEAVER_GATE_SEED another seed for the made-up designs.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
case "${1:-}" in
  "") MODE=full ;;
  --quick) MODE=quick ;;
  --store) MODE=store ;;
  *) echo "usage: tools/gate.sh [--quick | --store]"; exit 2 ;;
esac
REPORT="$ROOT/pico/app/build/gate/report.txt"
LOG="$ROOT/pico/app/build/gate/gradle.log"
mkdir -p "$(dirname "$REPORT")" && : > "$REPORT"
cd "$ROOT/pico" || exit 2
INKWEAVER_GATE=$MODE ${GATE_GRADLE:-./gradlew} testDebugUnitTest --tests dev.inkweaver.app.gate.GateTest --rerun --console=plain > "$LOG" 2>&1
STATUS=$?
cat "$REPORT"
if [ $STATUS -ne 0 ] || [ ! -s "$REPORT" ]; then
  grep -E "^e:|FAILED|Exception|went wrong" "$LOG" | head -20
  echo "FAIL the gate did not run; see $LOG"
  exit 2
fi
tail -1 "$REPORT" | grep -qv "^FAIL" || exit 1
exec "$ROOT/tools/fast.sh" check
