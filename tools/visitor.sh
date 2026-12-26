#!/bin/bash
# Plays one full clumsy visitor run on the emulator (IW-111).
# Set EMU_PY to wrap inside emu.py (Rule 12); e.g.:
#   EMU_PY=/path/to/handoff/emu.py bash tools/visitor.sh 101 [--break feet|scale|stuck] [--out DIR]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SEED=101
if [ $# -gt 0 ] && [[ "$1" =~ ^[0-9]+$ ]]; then
  SEED="$1"; shift
fi
if [ -f "$ROOT/private/env.sh" ]; then
  # shellcheck disable=SC1091
  source "$ROOT/private/env.sh"
fi
if [ -n "${EMU_PY:-}" ] && [ -f "${EMU_PY}" ] && [ "${VISITOR_SKIP_EMU:-0}" != "1" ]; then
  python3 "$EMU_PY" antigravity 4 -- python3 "$ROOT/tools/visitor.py" --seed "$SEED" "$@"
else
  python3 "$ROOT/tools/visitor.py" --seed "$SEED" "$@"
fi
