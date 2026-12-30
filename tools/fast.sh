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

# Use the Kotlin compiler's parser so comments, strings and nested declarations aren't mistaken for dependencies.
# Start with SDK references and follow their callers to a fixed point. The compiler still checks the selected files.
select_app_sources() {
  cat > "$OUT/FastSources.java" <<'JAVA'
import java.nio.file.*;
import java.util.*;
import org.jetbrains.kotlin.cli.jvm.compiler.*;
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer;
import org.jetbrains.kotlin.com.intellij.psi.PsiElement;
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.lexer.KtTokens;
import org.jetbrains.kotlin.psi.*;

class FastSources {
    private static final String APP = "dev.inkweaver.app.";
    private final Map<String, Set<Path>> owners = new HashMap<>();
    private final Map<String, Set<Path>> extensions = new HashMap<>();
    private final Set<String> stubs = new HashSet<>();
    private final Map<Path, KtFile> files = new TreeMap<>();

    public static void main(String[] args) throws Exception {
        var disposable = Disposer.newDisposable();
        try {
            var environment = KotlinCoreEnvironment.createForProduction(
                disposable, new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var parser = new KtPsiFactory(environment.getProject(), false);
            var selection = new FastSources();
            selection.index(parser, Path.of("fast"), true);
            selection.index(parser, Path.of("app/src/main/java"), false);
            selection.printDesktopSources();
        } finally {
            Disposer.dispose(disposable);
        }
    }

    private void index(KtPsiFactory parser, Path root, boolean stub) throws Exception {
        try (var paths = Files.walk(root)) {
            for (var path : paths.filter(p -> p.toString().endsWith(".kt")).toList()) {
                if (stub && !path.getFileName().toString().startsWith("Stubs")) continue;
                var file = parser.createFile(path.getFileName().toString(), Files.readString(path));
                if (!stub) files.put(path, file);
                for (var declaration : file.getDeclarations()) {
                    if (!(declaration instanceof KtNamedDeclaration named) || named.getFqName() == null
                        || named.hasModifier(KtTokens.PRIVATE_KEYWORD)) continue;
                    var name = named.getFqName().asString();
                    if (!stub) {
                        var declarations = named instanceof KtCallableDeclaration callable
                            && callable.getReceiverTypeReference() != null ? extensions : owners;
                        declarations.computeIfAbsent(name, key -> new HashSet<>()).add(path);
                    } else {
                        stubs.add(name);
                        if (named instanceof KtClassOrObject type) {
                            for (var member : type.getDeclarations()) {
                                if (member instanceof KtNamedDeclaration m && m.getName() != null
                                    && !m.hasModifier(KtTokens.PRIVATE_KEYWORD)) stubs.add(name + "." + m.getName());
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean sdk(String name) {
        return name.startsWith("android.") || name.startsWith("androidx.") || name.startsWith("com.pico.")
            || name.equals(APP + "R") || name.startsWith(APP + "R.")
            || name.equals(APP + "BuildConfig") || name.startsWith(APP + "BuildConfig.");
    }

    private void add(String name, Set<Path> needs) {
        if (stubs.contains(name)) return;
        if (sdk(name)) {
            needs.add(Path.of("<SDK>"));
            return;
        }
        for (var prefix = name; prefix.contains("."); prefix = prefix.substring(0, prefix.lastIndexOf('.'))) {
            var paths = owners.get(prefix);
            if (paths != null) {
                needs.addAll(paths);
                return;
            }
        }
    }

    private static String qualifiedPath(KtElement element) {
        if (element instanceof KtSimpleNameExpression name) return name.getReferencedName();
        if (element instanceof KtCallExpression call) return qualifiedPath(call.getCalleeExpression());
        if (element instanceof KtQualifiedExpression access) {
            var receiver = access.getReceiverExpression();
            if (receiver instanceof KtCallExpression
                || receiver instanceof KtQualifiedExpression qualified && qualified.getSelectorExpression() instanceof KtCallExpression) {
                return "";
            }
            var prefix = qualifiedPath(receiver);
            return prefix.isEmpty() ? "" : prefix + "." + qualifiedPath(access.getSelectorExpression());
        }
        if (element instanceof KtUserType type) {
            var prefix = type.getQualifier() == null ? "" : qualifiedPath(type.getQualifier()) + ".";
            return prefix + type.getReferencedName();
        }
        return "";
    }

    private static boolean canNameExtension(KtNameReferenceExpression name) {
        var parent = name.getParent();
        if (parent instanceof KtUserType || parent instanceof KtValueArgumentName) return false;
        var use = parent instanceof KtCallExpression call && call.getCalleeExpression() == name ? call : name;
        if (use.getParent() instanceof KtQualifiedExpression access && access.getSelectorExpression() == use) return true;
        if (parent instanceof KtCallableReferenceExpression reference && reference.getReceiverExpression() != null) return true;

        var text = name.getReferencedName();
        // Local bindings take precedence over bare extension names.
        for (PsiElement child = name; child != null; child = child.getParent()) {
            if (child instanceof KtFunction function
                && function.getValueParameters().stream().anyMatch(p -> text.equals(p.getName()))) return false;
            if (child.getParent() instanceof KtBlockExpression) {
                for (var sibling = child.getPrevSibling(); sibling != null; sibling = sibling.getPrevSibling()) {
                    if (sibling instanceof KtNamedDeclaration local && text.equals(local.getName())) return false;
                }
            }
        }
        return true;
    }

    private Set<Path> dependencies(KtFile file) {
        var needs = new HashSet<Path>();
        var imports = new HashMap<String, String>();
        var packages = new ArrayList<String>();
        packages.add(file.getPackageFqName().asString());
        for (var directive : file.getImportDirectives()) {
            var fqName = directive.getImportedFqName();
            if (fqName == null) continue;
            var name = fqName.asString();
            if (directive.isAllUnder() && !sdk(name + ".")) {
                add(name, needs);
                packages.add(name);
            } else {
                add(directive.isAllUnder() ? name + ".*" : name, needs);
                if (!directive.isAllUnder()) {
                    needs.addAll(extensions.getOrDefault(name, Set.of()));
                    imports.put(directive.getAliasName() == null ? fqName.shortName().asString() : directive.getAliasName(), name);
                }
            }
        }
        for (var declaration : file.getDeclarations()) {
            for (var name : PsiTreeUtil.findChildrenOfType(declaration, KtNameReferenceExpression.class)) {
                if (!imports.containsKey(name.getReferencedName())) {
                    for (var pkg : packages) {
                        var candidate = pkg + "." + name.getReferencedName();
                        add(candidate, needs);
                        var declaringFiles = extensions.get(candidate);
                        if (declaringFiles != null && canNameExtension(name)) needs.addAll(declaringFiles);
                    }
                }
            }
            for (var access : PsiTreeUtil.findChildrenOfType(declaration, KtQualifiedExpression.class)) {
                addQualified(qualifiedPath(access), imports, packages, needs);
            }
            for (var type : PsiTreeUtil.findChildrenOfType(declaration, KtUserType.class)) {
                if (type.getQualifier() != null) addQualified(qualifiedPath(type), imports, packages, needs);
            }
        }
        return needs;
    }

    private void addQualified(String name, Map<String, String> imports, List<String> packages, Set<Path> needs) {
        add(name, needs);
        int dot = name.indexOf('.');
        if (dot <= 0) return;
        var imported = imports.get(name.substring(0, dot));
        if (imported != null) add(imported + name.substring(dot), needs);
        else for (var pkg : packages) add(pkg + "." + name, needs);
    }

    private void printDesktopSources() {
        var remaining = new TreeMap<Path, Set<Path>>();
        files.forEach((path, file) -> remaining.put(path, dependencies(file)));
        while (remaining.values().removeIf(needs -> !remaining.keySet().containsAll(needs))) {
            // A file that used a removed declaration can itself have callers.
        }
        remaining.keySet().forEach(System.out::println);
    }
}
JAVA
  (cd "$ROOT/pico" && "${JVM[@]}" -cp "$COMPILER" "$OUT/FastSources.java")
}

sources() {
  (set -o pipefail; cd "$ROOT/pico" && {
    select_app_sources || exit
    printf '%s\n' fast/*.kt
    for t in gate/GateMeasures look/Renderer look/Look paint/FrontFacesTest paint/FullWorldTest paint/PaintTestSupport paint/LivingThingsTest paint/LocalDesignTest paint/MeadowPreviewTest form/FormTestSupport form/FormFixturesTest form/DisturbedAnswers form/DisturbedAnswersTest form/MadeUpHead CpuTime TestSeed; do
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
sources > "$OUT/sources.txt" || exit 1
missing=0
for required in form/FormDesign.kt paint/PaintedWorld.kt; do
  if ! grep -Fxq "app/src/main/java/dev/inkweaver/app/$required" "$OUT/sources.txt"; then
    echo "$required is not among the fast-lane sources" >&2
    missing=1
  fi
done
[ "$missing" -eq 0 ] || exit 1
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
