#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
bash tests/run-biolith-search-cache-tests.sh
bash tests/run-biolith-fast-search-tests.sh
bash tests/run-fastnoise-direct-dispatch-test.sh
bash tests/run-log-spam-tests.sh
python3 tests/verify-c2me-mixin-config-registration.py
