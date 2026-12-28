#!/usr/bin/env python3
"""Start the optional desktop fixture; never installs or controls a device."""
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / 'src/desktop'))
from sender import main

if __name__ == '__main__':
    main(root)
