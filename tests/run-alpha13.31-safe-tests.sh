#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
echo "Alpha13.31 runner is now an alias for the corrected alpha13.32 CoreMod startup fix."
exec bash "$SCRIPT_DIR/run-alpha13.32-safe-tests.sh"
