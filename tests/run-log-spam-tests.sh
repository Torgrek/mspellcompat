#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac --release 21 -Xlint:all -d "$OUT" \
  "$ROOT/src/main/java/com/misp/mspellcompat/logging/MSpellKnownLogSpamRules.java" \
  "$ROOT/tests/logging/MSpellKnownLogSpamFilterTest.java"
java -cp "$OUT" com.misp.mspellcompat.logging.MSpellKnownLogSpamFilterTest
