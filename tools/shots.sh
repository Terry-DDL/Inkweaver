#!/bin/bash
# Pictures from the emulator, one turn: installs the APK once, walks a list of scenes, saves all pictures.
#   emu.py NAME MINUTES -- bash tools/shots.sh <app-debug.apk> <scenes.txt> <out folder>
# One scene per line: name [word=value ...] [@seconds ...] [@seconds:command ...]   (# starts a comment)
#   word=value   an extra of the debug activity: design, drawing, mood, ground, light, orbit_deg, side, pitch_deg, touch
#   answer=file  a stored answer (path without spaces, from the scene list's folder), copied to the device
#   start=app    the app itself instead of the debug activity, for its commands
#   @8           picture 8 s after the world stands        (without any @: one picture at 6 s)
#   @10:touch    sends the command (enter:0, touch, return, walk:w, fx:..) at 10 s
# Times within a line rise. A scene that does not come up is named at the end and the script fails.
[ $# -eq 3 ] || { sed -n '2,10p' "$0"; exit 2; }
APK="$1"; LIST="$2"; OUT="$3"
ENV="${INKWEAVER_ENV:-$HOME/Desktop/Inkweaver/Antigravity/private/env.sh}"; [ -f "$ENV" ] && source "$ENV"
D="${ANDROID_SERIAL:-emulator-5554}"; PKG=dev.inkweaver.app
mkdir -p "$OUT"
adb -s "$D" get-state >/dev/null 2>&1 || { echo "no device $D: start the emulator first"; exit 3; }
adb -s "$D" install -r "$APK" >/dev/null || { echo "install failed"; exit 4; }
FAILED=""
while read -r -u 3 NAME REST; do
  case "$NAME" in ""|\#*) continue ;; esac
  EXTRAS=(); TIMES=(); TARGET=".debug.DebugWorldActivity"; READY="near_ground_paint_ms"
  for w in $REST; do
    case "$w" in
      \#*) break ;;
      @*) TIMES+=("${w#@}") ;;
      start=app) TARGET=".platform.LaunchActivity"; READY="" ;;
      answer=*) f="${w#answer=}"; case "$f" in /*) ;; *) f="$(dirname "$LIST")/$f" ;; esac
        adb -s "$D" shell mkdir -p "/sdcard/Android/data/$PKG/files" </dev/null
        adb -s "$D" push "$f" "/sdcard/Android/data/$PKG/files/$NAME.json" >/dev/null || FAILED="$FAILED $NAME(push)"
        EXTRAS+=(--es design_file "$NAME.json") ;;
      *=*) EXTRAS+=(--es "${w%%=*}" "${w#*=}") ;;
      *) echo "unknown word '$w' in scene $NAME"; FAILED="$FAILED $NAME" ;;
    esac
  done
  [ ${#TIMES[@]} -gt 0 ] || TIMES=(6)
  adb -s "$D" shell am force-stop $PKG </dev/null
  # A start while the old stage is still closing leaves the new one undrawn (only the room shows).
  sleep 3
  adb -s "$D" logcat -c
  adb -s "$D" shell am start -n "$PKG/$TARGET" ${EXTRAS[@]+"${EXTRAS[@]}"} </dev/null >/dev/null
  if [ -n "$READY" ]; then
    UP=""
    for _ in $(seq 1 80); do
      if adb -s "$D" logcat -d </dev/null | grep -q "$READY"; then UP=1; break; fi
      sleep 0.5
    done
    [ -n "$UP" ] || { echo "$NAME: no world after 40 s"; FAILED="$FAILED $NAME"; continue; }
  fi
  BEGAN=$SECONDS
  for t in "${TIMES[@]}"; do
    at="${t%%:*}"; wait=$(( at - (SECONDS - BEGAN) )); [ "$wait" -le 0 ] || sleep "$wait"
    if [ "$t" = "$at" ]; then
      pico-cli capture screenshot --device "$D" --out "$OUT/${NAME}_$at.png" --replace </dev/null >/dev/null 2>&1 &&
        echo "$OUT/${NAME}_$at.png" || FAILED="$FAILED $NAME@$at"
    else
      adb -s "$D" shell am broadcast -a $PKG.WHOLE_WAY -p $PKG --es cmd "${t#*:}" </dev/null >/dev/null
    fi
  done
  adb -s "$D" shell pidof $PKG </dev/null >/dev/null || { echo "$NAME: the app is gone"; FAILED="$FAILED $NAME(crash)"; }
done 3< "$LIST"
[ -z "$FAILED" ] || { echo "FAILED:$FAILED"; exit 1; }
