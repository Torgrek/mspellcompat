#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
echo "NOTICE: running the current alpha13.27 section-batch regression suite."
exec bash "$ROOT/tests/run-alpha13.27-safe-tests.sh"
