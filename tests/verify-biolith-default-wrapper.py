"""Compatibility alias for the current alpha13.27 Biolith section-batch checks."""
from pathlib import Path
import runpy

root = Path(__file__).resolve().parents[1]
runpy.run_path(str(root / "tests/verify-biolith-gpu-stall-hotfix.py"), run_name="__main__")
