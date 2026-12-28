#!/bin/sh
# Syntax-only check of every Kotlin file without the Android SDK. Unresolved references are expected and ignored.
# usage: KOTLINC=/path/to/kotlinc/bin/kotlinc tools/kotlin-syntax-check.sh   (compiler zip: GitHub JetBrains/kotlin releases, v2.1.0)
cd "$(dirname "$0")/.." || exit 2
out=$(mktemp -d)
"${KOTLINC:-kotlinc}" $(find app/src -name '*.kt') -d "$out" > "$out/log" 2>&1
if ! grep -q "error:" "$out/log" && ! ls "$out"/META-INF >/dev/null 2>&1; then cat "$out/log"; echo "compiler did not run"; exit 2; fi
if grep -iE "syntax error|unclosed comment" "$out/log"; then exit 1; fi
echo "no syntax errors"
