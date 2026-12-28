#!/usr/bin/env python3
"""Execute the production HID adapter against host API doubles; never contacts devices."""
from pathlib import Path
import importlib.util
import json
import subprocess
import time

root = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location('build_tools', root / 'scripts/build.py')
build = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build)
jdk = build.java_home()
out = root / 'build/tests/hid'
out.mkdir(parents=True, exist_ok=True)
production = root / 'src/main/java/com/sixcast/receiver'
sources = sorted((root / 'tests/hid').rglob('*.java')) + [
    production / 'HidProfileLinkApi28.java', production / 'BluetoothProfileLink.java',
    production / 'core/IdleHidReport.java',
    root / 'tooling/compile-stubs/android/bluetooth/BluetoothHidDeviceAppQosSettings.java',
]
subprocess.run([str(jdk / 'bin/javac'), '--release', '8', '-encoding', 'UTF-8', '-d', str(out), *map(str, sources)], check=True)
started = time.monotonic()
result = subprocess.run([str(jdk / 'bin/java'), '-cp', str(out), 'com.sixcast.receiver.HidProfileLinkTest'],
                        capture_output=True, text=True, timeout=15)
(out / 'result.txt').write_text(result.stdout + result.stderr)
(out / 'result.json').write_text(json.dumps({
    'exit_code': result.returncode, 'elapsed_seconds': round(time.monotonic() - started, 3),
    'summary': result.stdout.strip(), 'scope': 'Production Android HID adapter with host API doubles; no device or vendor Bluetooth stack',
}, indent=2) + '\n')
print(result.stdout + result.stderr)
raise SystemExit(result.returncode)
