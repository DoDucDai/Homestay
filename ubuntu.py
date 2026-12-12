#!/usr/bin/env python3
"""Run the Homestay Ubuntu launcher from the project root."""
import os
from pathlib import Path
import sys


if __name__ == "__main__":
    launcher = Path(__file__).resolve().parent / "scripts" / "ubuntu.py"
    os.execv(sys.executable, [sys.executable, str(launcher), *sys.argv[1:]])
