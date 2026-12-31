#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
bash "$SCRIPT_DIR/run-alpha13.32-safe-tests.sh"
bash "$SCRIPT_DIR/run-biolith-c2me-opt-in-tests.sh"
python3 "$SCRIPT_DIR/verify-alpha13.33-legacy-routing.py"
echo "Alpha13.33 source-level safe test suite passed"
