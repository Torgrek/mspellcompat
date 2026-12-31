#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
bash "$ROOT/tests/run-alpha13.15-safe-tests.sh"
python3 "$ROOT/tests/verify-biolith-gpu-coremod.py"
