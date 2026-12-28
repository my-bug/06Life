#!/usr/bin/env python3
"""Build/run the macOS Bluetooth bench peer; never installs or operates Android."""
from pathlib import Path
import argparse
import hashlib
import platform
import plistlib
import subprocess
import sys

ROOT = Path(__file__).resolve().parent.parent

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--build-only', action='store_true')
    parser.add_argument('--list', action='store_true')
    parser.add_argument('--listen', action='store_true', help='Wait for the selected Android peer to connect')
    parser.add_argument('--peer', help='Exact system-paired Bluetooth name or address')
    parser.add_argument('--seconds', type=int, default=60)
    args = parser.parse_args()
    if platform.system() != 'Darwin': parser.error('The computer peer currently requires macOS.')
    if not 6 <= args.seconds <= 600: parser.error('--seconds must be between 6 and 600')
    if not (args.build_only or args.list or args.peer): parser.error('Choose --list or --peer, or use --build-only.')
    work = ROOT / 'build/bluetooth'; work.mkdir(parents=True, exist_ok=True)
    info = work / 'Info.plist'
    metadata = {'CFBundleIdentifier':'com.sixcast.bluetooth-test', 'CFBundleName':'06Life Bluetooth Test',
                'CFBundleVersion':'1', 'NSBluetoothAlwaysUsageDescription':'Connect to the selected, paired 06Life phone for a Bluetooth test.',
                'NSBluetoothPeripheralUsageDescription':'Connect to the selected, paired 06Life phone for a Bluetooth test.'}
    info_bytes = plistlib.dumps(metadata)
    source = ROOT / 'src/desktop/bluetooth_anchor.m'
    fingerprint = hashlib.sha256(source.read_bytes()+info_bytes+Path(__file__).read_bytes()).hexdigest()
    binary, stamp = work / 'bluetooth-anchor', work / 'source.sha256'
    if not binary.exists() or not stamp.exists() or stamp.read_text().strip() != fingerprint:
        info.write_bytes(info_bytes)
        subprocess.run(['/usr/bin/xcrun','clang','-fobjc-arc','-O2','-framework','Foundation',
                        '-framework','IOBluetooth','-framework','AppKit',str(source),'-o',str(binary),
                        '-Wl,-sectcreate,__TEXT,__info_plist,'+str(info)],check=True)
        subprocess.run(['/usr/bin/codesign','--force','--sign','-','--identifier',metadata['CFBundleIdentifier'],str(binary)],check=True)
        stamp.write_text(fingerprint+'\n')
    if args.build_only:
        print(binary); return 0
    command = [str(binary),'--list'] if args.list else [str(binary),'--peer',args.peer,'--seconds',str(args.seconds)]
    if args.listen and not args.list: command.append('--listen')
    return subprocess.run(command).returncode

if __name__ == '__main__':
    sys.exit(main())
