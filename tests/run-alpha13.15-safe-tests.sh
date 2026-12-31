#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
bash "$ROOT/tests/run-biolith-search-cache-tests.sh"
bash "$ROOT/tests/run-biolith-fast-search-tests.sh"
bash "$ROOT/tests/run-fastnoise-direct-dispatch-test.sh"
bash "$ROOT/tests/run-log-spam-tests.sh"
python3 "$ROOT/tests/verify-biolith-cache-single-lookup.py"
python3 "$ROOT/tests/verify-c2me-mixin-config-registration.py"
