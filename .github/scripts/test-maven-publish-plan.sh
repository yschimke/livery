#!/usr/bin/env bash
# Pins maven-publish-plan.sh's rules on a small repository shaped like Livery's: three published
# modules (b depends on a), an unpublished one, and the BOM, listed in the root build's `published`.
# A wrong answer here is a module that never reaches Central, or one uploaded for nothing.
set -euo pipefail
plan="$(cd "$(dirname "$0")" && pwd)/maven-publish-plan.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir "$work/repo" && cd "$work/repo"
git init -q -b main
git config user.email test@example.invalid
git config user.name test

cat > settings.gradle.kts <<'EOF'
include(":livery-a")
include(":livery-b")
include(":livery-c")
include(":livery-tool")
include(":livery-bom")
EOF
cat > build.gradle.kts <<'EOF'
// The published modules.
val published = mapOf(
  ":livery-a" to ("A" to "a"),
  ":livery-b" to ("B" to "b"),
  ":livery-c" to ("C" to "c"),
  ":livery-bom" to ("BOM" to "bom"),
)

// test-only: begin
fun junit(libs: Any) = add("testImplementation", find(libs, "junit-bom"))
// test-only: end
fun configureTests() {
  tasks.withType<Test>().configureEach { useJUnit() }
  tasks.withType<Test>().configureEach {
    systemProperty("history", "true")
  }
}
EOF
mkdir -p gradle livery-a/src/commonMain livery-b/src/commonMain livery-c/src/commonMain livery-c/src/commonTest livery-tool livery-bom
cat > gradle/libs.versions.toml <<'EOF'
[versions]
junit-bom = "6.0.0"
okio = "3.0.0"

[libraries]
junit-bom = { module = "org.junit:junit-bom", version.ref = "junit-bom" }
okio = { module = "com.squareup.okio:okio", version.ref = "okio" }
EOF
echo 'dependencies { }' > livery-a/build.gradle.kts
echo 'dependencies { api(project(":livery-a")) }' > livery-b/build.gradle.kts
echo 'dependencies { implementation(libs.okio) }' > livery-c/build.gradle.kts
printf '%s\n' 'dependencies {' '  testImplementation(libs.junit.bom)' '}' >> livery-c/build.gradle.kts
echo 'dependencies { }' > livery-tool/build.gradle.kts
echo 'plugins { `java-platform` }' > livery-bom/build.gradle.kts
for m in a b c; do echo "val $m = 1" > "livery-$m/src/commonMain/$m.kt"; done
echo "val t = 1" > livery-c/src/commonTest/t.kt
git add -A && git commit -qm base && git tag v1.0.0

manifest() { # a b c versions
  printf '{"modules": {"livery-a": "%s", "livery-b": "%s", "livery-c": "%s"}}\n' "$1" "$2" "$3" > "$work/m.json"
}
failed=0
expect() { # label, expected (space separated), head
  local got
  got="$("$plan" --head "${3:-HEAD}" --manifest "$work/m.json" 2>/dev/null | tr '\n' ' ' | sed 's/ $//')"
  if [ "$got" = "$1" ]; then echo "ok - $2"; else echo "FAIL - $2: expected [$1], got [$got]"; failed=1; fi
}
change() { # file, text: commit a change (or a new file) on a branch off v1.0.0
  git checkout -q -B case v1.0.0
  printf '%s\n' "$2" >> "$1"
  git add -A && git commit -qm "case"
}

manifest 1.0.0 1.0.0 1.0.0
expect "" "nothing changed: nothing publishes"
change livery-c/src/commonMain/c.kt "val c2 = 2"
expect "livery-c" "a module's own code: that module"
change livery-a/src/commonMain/a.kt "val a2 = 2"
expect "livery-a livery-b" "a dependency: the module and its dependents"
change livery-c/src/commonTest/t.kt "val t2 = 2"
expect "" "test sources only: nothing"
change livery-tool/build.gradle.kts "// unpublished"
expect "" "an unpublished project nobody packages: nothing"
change build.gradle.kts "val extra = 1"
expect "livery-a livery-b livery-c" "the root build: everything"
change build.gradle.kts "// a comment"
expect "" "a comment in the root build: nothing"
change release-tasks.gradle.kts "val wiring = 1"
expect "" "release wiring: nothing"
git checkout -q -B case v1.0.0
sed -i 's/okio = "3.0.0"/okio = "3.1.0"/' gradle/libs.versions.toml
git commit -qam "bump okio"
expect "livery-c" "a catalog entry one module uses: that module"
mkdir -p gradle/wrapper
change gradle/wrapper/gradle-wrapper.properties "distributionUrl=gradle-9.9.4"
expect "" "the Gradle wrapper: nothing"
change settings.gradle.kts 'include(":livery-tool2")'
mkdir -p livery-tool2 && echo 'dependencies { }' > livery-tool2/build.gradle.kts
expect "" "a new unpublished project: nothing"
git checkout -q -B case v1.0.0
mkdir -p livery-d && echo 'dependencies { }' > livery-d/build.gradle.kts
echo 'include(":livery-d")' >> settings.gradle.kts
sed -i 's/^  ":livery-bom" to/  ":livery-d" to ("D" to "d"),\n&/' build.gradle.kts
git add -A && git commit -qm "a new module"
expect "livery-d" "a new published module: only that module"
git checkout -q -B case v1.0.0
sed -i 's/("C" to "c")/("C" to "reworded")/' build.gradle.kts && git commit -qam "reword c"
expect "livery-a livery-b livery-c" "a published module's description, which its POM carries: everything"
change settings.gradle.kts 'enableFeaturePreview("X")'
expect "livery-a livery-b livery-c" "any other settings change: everything"
# livery-c's directory exists at the baseline, so only the settings line shows the redirect.
change settings.gradle.kts 'project(":livery-a").projectDir = file("livery-c")'
expect "livery-a livery-b livery-c" "a directory given to an existing project: everything"
# A release whose publish uploaded livery-a at 1.1.0 and then failed, run again on its tag: a shared
# change would publish everything, but Central already has livery-a at 1.1.0.
change build.gradle.kts "val extra = 1"
git tag v1.1.0
manifest 1.1.0 1.0.0 1.0.0
expect "livery-b livery-c" "a re-run of a part-published release: only what Central lacks" v1.1.0
manifest 1.0.0 1.0.0 1.0.0
printf '{"modules": {"livery-a": "1.0.0", "livery-b": "1.0.0"}}\n' > "$work/m.json"
git checkout -q -B case v1.0.0
expect "livery-c" "a module never published: it publishes"
# A module built from a sibling's sources as well as its own (livery-capture generates its AndroidX
# LiveryValues from livery-capture-cmp's): the `"../…"` literal in its build file makes that
# directory its input, with no project dependency between the two.
git checkout -q -B case v1.0.0
echo 'val shared = layout.projectDirectory.dir("../livery-c/src/commonMain")' >> livery-a/build.gradle.kts
git commit -qam "a reads c's sources" && git tag v1.0.1
manifest 1.0.1 1.0.1 1.0.1
printf '%s\n' "val c3 = 3" >> livery-c/src/commonMain/c.kt
git commit -qam "case"
expect "livery-a livery-b livery-c" "a sibling's sources named by a ../ literal: the module that reads them, and its dependents"
# Test wiring in shared build files. compose-ai-tools' move to JUnit 6 (2.115.4) changed no artifact and
# would have published all 32 modules. What is between `// test-only: begin` and `// test-only: end`
# is left out of the comparison; anything in doubt still publishes everything.
manifest 1.0.0 1.0.0 1.0.0
test_wiring() { # expected, label; the edit is on stdin
  git checkout -q -B case v1.0.0
  mkdir -p build-logic/src/main/kotlin
  bash -euo pipefail
  git add -A && git commit -qm "case"
  expect "$1" "$2"
}
test_wiring "" "an edit inside a test-only region: nothing" <<'EDIT'
sed -i 's/"testImplementation"/"testRuntimeOnly"/' build.gradle.kts
EDIT
test_wiring "" "new wiring between markers, beside code that stays: nothing" <<'EDIT'
printf '%s\n' '// test-only: begin' 'fun launcher() = add("testRuntimeOnly", "launcher")' '// test-only: end' >> build.gradle.kts
EDIT
test_wiring "" "a new build-logic file that is all test wiring: nothing" <<'EDIT'
printf '%s\n' '// test-only: begin' 'package conventions' 'class JUnitPlugin { fun x() = 1 }' '// test-only: end' > build-logic/src/main/kotlin/JUnitPlugin.kt
EDIT
test_wiring "" "markers put around wiring that was already there: nothing" <<'EDIT'
sed -i -e 's|^  tasks.withType<Test>().configureEach {$|  // test-only: begin\n&|' -e 's|^  }$|&\n  // test-only: end|' build.gradle.kts
EDIT
test_wiring "" "the one-line JUnit choice going, with its import: nothing" <<'EDIT'
sed -i -e '/useJUnit()/d' build.gradle.kts
EDIT
test_wiring "" "a catalog entry only a test-only region uses: nothing" <<'EDIT'
sed -i 's/junit-bom = "6.0.0"/junit-bom = "6.1.0"/' gradle/libs.versions.toml
EDIT
test_wiring "livery-a livery-b livery-c" "test wiring changed outside the markers: everything" <<'EDIT'
sed -i 's/"history", "true"/"history", "false"/' build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "a test-only edit beside a real one: everything" <<'EDIT'
sed -i 's/"testImplementation"/"testRuntimeOnly"/' build.gradle.kts && echo 'val x = 1' >> build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "a region with no end: everything" <<'EDIT'
printf '%s\n' '// test-only: begin' 'val x = 1' >> build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "a region that sets compiler options: everything" <<'EDIT'
printf '%s\n' '// test-only: begin' 'fun flags() = compilerOptions.add("-X")' '// test-only: end' >> build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "a region that adds a dependency modules ship: everything" <<'EDIT'
printf '%s\n' '// test-only: begin' 'fun dep() = add("implementation", "okio")' '// test-only: end' >> build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "a region that adds a dependency of test fixtures, which are published: everything" <<'EDIT'
printf '%s\n' '// test-only: begin' 'fun dep() = add("testFixturesImplementation", "okio")' '// test-only: end' >> build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "a marked region's line added again outside the markers: everything" <<'EDIT'
sed -n 's/^fun junit(/&/p' build.gradle.kts > line.tmp && cat line.tmp >> build.gradle.kts && rm line.tmp
EDIT
test_wiring "livery-a livery-b livery-c" "a region that splits a block: everything" <<'EDIT'
printf '%s\n' '// test-only: begin' 'fun open() {' '// test-only: end' '}' >> build.gradle.kts
EDIT
test_wiring "livery-a livery-b livery-c" "code moved out of a region: everything" <<'EDIT'
sed -i -e '/^\/\/ test-only: /d' -e 's/"testImplementation"/"api"/' build.gradle.kts
EDIT
test_wiring "" "a module's build script gaining a test framework and a test dependency: nothing publishes" <<'EDIT'
printf '%s\n' 'alias(libs.plugins.testballoon)' 'testImplementation(kotlin("test"))' 'commonTestImplementation(libs.okio)' >> livery-c/build.gradle.kts
EDIT
test_wiring "livery-c" "the same beside a dependency the module ships: it publishes" <<'EDIT'
printf '%s\n' 'testImplementation(kotlin("test"))' 'implementation(kotlin("reflect"))' >> livery-c/build.gradle.kts
EDIT
test_wiring "livery-c" "a dependency of test fixtures, which are published: it publishes" <<'EDIT'
echo 'testFixturesImplementation(kotlin("test"))' >> livery-c/build.gradle.kts
EDIT
exit $failed
