#!/bin/sh
# Compiles and prints only what went wrong: scripts/check.sh [task …]
cd "$(dirname "$0")/.." || exit 1
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
[ $# -eq 0 ] && set -- :app:compileDebugKotlin
./gradlew "$@" --continue 2>&1 | grep -E "^e:|^BUILD|FAILED|went wrong|AssertionError|Exception:|error:|> (Could|Execution|A failure)" | sed "s#file://$PWD/##" | cut -c1-280 | head -80
