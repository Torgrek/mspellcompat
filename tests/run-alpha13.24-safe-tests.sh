#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
echo "NOTICE: the alpha13.24 per-query GPU path is retired; running current alpha13.27 regression checks."
exec bash "$ROOT/tests/run-alpha13.27-safe-tests.sh"
