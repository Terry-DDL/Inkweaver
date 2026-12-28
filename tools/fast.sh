#!/bin/bash
# The fast lanes: compile and run without Gradle, Android or the line (docs/fast-loop.md).
#   tools/fast.sh check [--full]                            compile only, using the cache when current
#   tools/fast.sh walk|life|form|look [seed] [--keep] [--break]   laws over 40 made-up beings
#   tools/fast.sh look <answer.json> [options] out.png     one picture, the words of pico/look.sh
#   tools/fast.sh jury <folder> out.png                    one jury sheet for a folder of answers
#   tools/fast.sh jury --film <folder> out.png             12-frame film strip over time with motion checks
#   tools/fast.sh jury --strange <seed> <count> <folder> out.png  disturbed answers, ranked
#   tools/fast.sh jury --scrawl <seed> <count> <folder> out.png   disturbed & made-up drawings, ranked
#   add --full to compile everything again
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
HERE="$(pwd)"
APP="$ROOT/pico/app"
OUT="$ROOT/pico/build/fast"
mkdir -p "$OUT"
LANE="${1:-}"
case "$LANE" in
  check|walk|life|form|look|jury) shift ;;
  *) sed -n '/^#   tools\/fast\.sh /p' "$0"; exit 2 ;;
esac
FULL=""; ARGS=()
for a in "$@"; do if [ "$a" = --full ]; then FULL=1; else ARGS+=("$a"); fi; done

CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
[ -d "$CACHE" ] || CACHE="${HOME%/agy-account-2}/.gradle/caches/modules-2/files-2.1"
jar() { find "$CACHE" -name "$1.jar" 2>/dev/null | head -1; }
V="$(sed -n 's/^kotlin *= *"\(.*\)"/\1/p' "$ROOT/pico/gradle/libs.versions.toml")"
STDLIB="$(jar kotlin-stdlib-$V)"
[ -n "$STDLIB" ] || { echo "no Kotlin $V in $CACHE: build once with Gradle"; exit 2; }
CORO="$(jar kotlinx-coroutines-core-jvm-1.8.0)"; JUNIT="$(jar junit-4.13.2)"; HAMCREST="$(jar hamcrest-core-1.3)"
LIB="$STDLIB:$CORO:$JUNIT:$HAMCREST"
COMPILER="$(jar kotlin-compiler-embeddable-$V):$STDLIB:$(jar kotlin-script-runtime-$V):$(jar kotlin-reflect-1.6.10):$(jar trove4j-1.0.20200330):$CORO:$(jar annotations-13.0)"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
# Two cores and low priority, so that the emulator and the builds of others do not starve.
JVM=(nice -n 10 "$JAVA" -XX:ActiveProcessorCount=2 -XX:+IgnoreUnrecognizedVMOptions -Xss4m)

# What needs neither Android nor the PICO SDK is found by its imports. The named files import neither, but use
# classes that do. InstancePose uses three names that fast/Stubs.kt stands in for.
sources() {
  (cd "$ROOT/pico" && {
    grep -rLE '^import (android|androidx|com\.pico)' app/src/main/java/dev/inkweaver/app/{form,touch,paint,geometry,sound,content} --include='*.kt' |
      grep -vE '/(AiCompletion|EntryScenes|FreeInkSpatialMapping|StrokeToFormAdapter|ReturnPaintingSpec|WorldBuildGuard|NearGroundState|WorldCoordinates|ScrollDesk|SumiInkEngine|SealModels|SealPress|MusicPlan)\.kt$'
    echo app/src/main/java/dev/inkweaver/app/paint/InstancePose.kt
    ls fast/*.kt
    for t in gate/GateMeasures look/Renderer look/Look paint/FrontFacesTest paint/FullWorldTest paint/PaintTestSupport paint/LivingThingsTest paint/LocalDesignTest paint/MeadowPreviewTest form/FormTestSupport form/FormFixturesTest form/DisturbedAnswers form/DisturbedAnswersTest form/MadeUpHead CpuTime; do
      echo "app/src/test/java/dev/inkweaver/app/$t.kt"
    done
  } | sort)
}
compile() { # <folder> <class path> <file list> [more words]
  local to="$1" cp="$2" list="$3"; shift 3
  (cd "$ROOT/pico" && "${JVM[@]}" -XX:TieredStopAtLevel=1 -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile="$OUT/compiler.jsa" -Xshare:auto -Xlog:cds=off -Xlog:cds+dynamic=off \
    -cp "$COMPILER" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -module-name fast -cp "$cp" -d "$to" "$@" "@$list")
}

[ -f "$OUT/lock" ] && kill -0 "$(cat "$OUT/lock")" 2>/dev/null && { echo "another lane of this clone is compiling"; exit 2; }
echo $$ > "$OUT/lock"
sources > "$OUT/sources.txt"
(cd "$ROOT/pico" && tr '\n' '\0' < "$OUT/sources.txt" | xargs -0 shasum) > "$OUT/now.sha"
# Lines whose change reaches into unchanged classes.
(cd "$ROOT/pico" && tr '\n' '\0' < "$OUT/sources.txt" | xargs -0 grep -hE 'const val|inline fun') > "$OUT/now.inline"
CHANGED=()
if [ -z "$FULL" ] && [ -f "$OUT/base.jar" ] && cmp -s "$OUT/now.inline" "$OUT/base.inline" &&
   [ "$(awk '{print $2}' "$OUT/base.sha" | comm -23 - "$OUT/sources.txt" | wc -l)" -eq 0 ]; then
  while read -r f; do CHANGED+=("$f"); done < <(comm -13 <(sort "$OUT/base.sha") <(sort "$OUT/now.sha") | awk '{print $2}')
  [ "${#CHANGED[@]}" -le 12 ] || FULL=1
else
  FULL=1
fi
# A changed API can break unchanged callers, which the incremental compile skips.
if [ "$LANE" = check ] && [ "${#CHANGED[@]}" -gt 0 ]; then
  FULL=1
fi
T0=$(date +%s)
if [ -z "$FULL" ] && [ "${#CHANGED[@]}" -gt 0 ] && ! cmp -s "$OUT/now.sha" "$OUT/patch.sha"; then
  printf '%s\n' "${CHANGED[@]}" > "$OUT/changed.txt"
  : > "$OUT/patch.sha"
  [ -d "$OUT/patch" ] && mv "$OUT/patch" "$OUT/old-patch-$$"
  if compile "$OUT/patch" "$OUT/base.jar:$LIB" "$OUT/changed.txt" -Xfriend-paths="$OUT/base.jar" > "$OUT/compile.log" 2>&1; then
    cp "$OUT/now.sha" "$OUT/patch.sha"
    echo "compiled ${#CHANGED[@]} changed files in $(( $(date +%s) - T0 )) s"
  elif grep -q 'sealed\|different module' "$OUT/compile.log"; then FULL=1
  else grep -A3 'error:' "$OUT/compile.log" | head -30; echo "does not compile (if this looks wrong: --full)"; exit 1
  fi
  [ -d "$OUT/old-patch-$$" ] && rm -rf "$OUT/old-patch-$$"
fi
if [ -n "$FULL" ]; then
  echo "compiling everything ($(wc -l < "$OUT/sources.txt" | tr -d ' ') files)"
  if ! compile "$OUT/new-$$.jar" "$LIB" "$OUT/sources.txt" > "$OUT/compile.log" 2>&1; then
    grep -A3 'error:' "$OUT/compile.log" | head -30; echo "does not compile"; exit 1
  fi
  mv "$OUT/new-$$.jar" "$OUT/base.jar"
  cp "$OUT/now.sha" "$OUT/base.sha"; cp "$OUT/now.inline" "$OUT/base.inline"; : > "$OUT/patch.sha"
  [ -d "$OUT/patch" ] && rm -rf "$OUT/patch"
  CHANGED=()
  echo "compiled in $(( $(date +%s) - T0 )) s"
fi
rm -f "$OUT/lock"
[ "$LANE" = check ] && exit 0
CP="$OUT/base.jar:$LIB"
[ "${#CHANGED[@]}" -eq 0 ] || CP="$OUT/patch:$CP"

RUN=("${JVM[@]}" -XX:+UseSerialGC -Xmx1500m -cp "$CP")
if [ "$LANE" = jury ]; then
  cd "$APP" && exec "${RUN[@]}" -Djava.awt.headless=true -Dfast.cwd="$HERE" dev.inkweaver.app.fast.JuryKt "${ARGS[@]}"
fi
case "${ARGS[0]}" in
  *.json)
    PASS=()
    for a in "${ARGS[@]}"; do case "$a" in /*) PASS+=("$a") ;; *.json|*.png) PASS+=("$HERE/$a") ;; *) PASS+=("$a") ;; esac; done
    cd "$APP" && exec "${RUN[@]}" dev.inkweaver.app.look.LookKt "${PASS[@]}" ;;
  *)
    cd "$APP" && "${RUN[@]}" dev.inkweaver.app.fast.LanesKt "$LANE" "$ROOT" "$OUT" "${ARGS[@]}"
    CODE=$?
    [ "$CODE" -le 1 ] || echo "if a class or method is missing: --full"
    exit $CODE ;;
esac
