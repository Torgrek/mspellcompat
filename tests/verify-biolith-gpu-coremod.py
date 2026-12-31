#!/usr/bin/env python3
"""Compatibility alias for the current alpha13.27 Biolith section-batch contract."""
from pathlib import Path
import runpy
root = Path(__file__).resolve().parents[1]
runpy.run_path(str(root / "tests/verify-biolith-gpu-stall-hotfix.py"), run_name="__main__")
