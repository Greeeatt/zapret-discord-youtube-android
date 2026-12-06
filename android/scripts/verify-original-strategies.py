#!/usr/bin/env python3
"""Read-only integrity check for the original Windows strategy definitions."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
files = sorted(ROOT.glob("general*.bat"))
required = {
    "winws2.exe": r"winws2\.exe",
    "TCP WinDivert filter": r"--wf-tcp-out=",
    "UDP WinDivert filter": r"--wf-udp-out=",
    "Lua init": r"--lua-init=",
    "Lua desync strategy": r"--lua-desync=",
}

errors = []
if len(files) != 24:
    errors.append(f"Expected 24 original BAT strategy files; found {len(files)}")

for path in files:
    source = path.read_text(encoding="utf-8-sig")
    for label, pattern in required.items():
        if not re.search(pattern, source, re.IGNORECASE):
            errors.append(f"{path.name}: missing {label}")

if errors:
    print("Original strategy check FAILED:")
    print("\n".join(f"- {item}" for item in errors))
    sys.exit(1)

print(f"Verified {len(files)} original BAT strategy files in read-only mode.")
for path in files:
    print(f"  {path.name}")
