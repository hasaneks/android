#!/bin/sh
# Builds and prints only what went wrong: scripts/check.sh [task …]   (default: compile the app)
# One build at a time on this computer, whichever checkout it is for: two would not fit its memory.
cd "$(dirname "$0")/.." || exit 1
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
[ $# -eq 0 ] && set -- :app:compileDebugKotlin
run() { ./gradlew "$@" --continue 2>&1; }
if command -v lockf >/dev/null; then out=$(lockf -k "${TMPDIR:-/tmp}/servera-android.build.lock" ./gradlew "$@" --continue 2>&1); else out=$(run "$@"); fi
printf '%s\n' "$out" | grep -E "^e:|^BUILD|FAILED|went wrong|AssertionError|Exception:|error:|> (Could|Execution|A failure)" | sed "s#file://$PWD/##" | cut -c1-280 | head -80
printf '%s\n' "$out" | grep -q "^BUILD SUCCESSFUL"
