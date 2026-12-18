"""Check target and load commands without executing Darwin code on Linux."""
import hashlib
import json
import os
import struct
from pathlib import Path
import plistlib
import subprocess
import sys


SDK_VERSION = os.environ.get('C2_MAC_SDK_VERSION', '27.0')
if SDK_VERSION not in ('27.0', '26.1'):
    raise SystemExit('Unsupported SDK version')


def sdk_check(root):
    settings = json.loads((root / 'SDKSettings.json').read_text())
    if settings.get('Version') != SDK_VERSION:
        raise SystemExit(f'C2 Link requires the full MacOSX{SDK_VERSION}.sdk')
    includes = root / 'usr/include'
    xml = includes / 'libxml/module.modulemap'
    nested = includes / 'libxml2/libxml/module.modulemap'
    if xml.exists() and nested.exists() and not xml.samefile(nested):
        raise SystemExit('Duplicate libxml2 module maps. See signing/README.md for SDK symlink checks.')
    paths = ['usr/include/os.apinotes', 'usr/lib/swift/libswiftCore.tbd']
    for name in ('SwiftUI', 'SwiftUICore', 'AppKit', 'CoreBluetooth', 'IOKit', 'CryptoKit'):
        framework = f'System/Library/Frameworks/{name}.framework'
        paths.extend([f'{framework}/Modules', f'{framework}/{name}.tbd'])
    for part in paths:
        if not (root / part).exists():
            raise SystemExit(f'Incomplete SDK or broken symlinks at {part}')


def verify_pages(binary):
    # rcodesign verify expects CMS even for ad hoc signatures on Linux.
    data = binary.read_bytes()
    pos = 32
    for _ in range(struct.unpack_from('<I', data, 16)[0]):
        cmd, size = struct.unpack_from('<II', data, pos)
        if cmd == 29:  # LC_CODE_SIGNATURE
            base = struct.unpack_from('<I', data, pos+8)[0]
            break
        pos += size
    else:
        raise ValueError('Unsigned binary')
    for index in range(struct.unpack_from('>I', data, base+8)[0]):
        slot, offset = struct.unpack_from('>II', data, base+12+8*index)
        if slot == 0:
            cd = data[base+offset:]
            break
    else:
        raise ValueError('Missing CodeDirectory')
    hashes, _, _, count, limit = struct.unpack_from('>5I', cd, 16)
    page = 1 << cd[39]
    if cd[36:38] != bytes([32, 2]) or limit != base or count != (limit+page-1)//page:
        raise ValueError('Unexpected code signature layout')
    for i in range(count):
        digest = hashlib.sha256(data[i*page:min(limit, (i+1)*page)]).digest()
        if digest != cd[hashes+32*i:hashes+32*(i+1)]:
            raise ValueError(f'Changed code page {i} in {binary}')


def inspect(binary):
    verify_pages(binary)
    def dump(flag):
        return subprocess.check_output(['llvm-objdump', '--macho', flag, str(binary)], text=True)
    header = dump('--private-headers')
    if 'ARM64' not in header or 'EXECUTE' not in header or 'LC_CODE_SIGNATURE' not in header:
        raise SystemExit(f'Expected a signed arm64 executable at {binary}')
    if header.count('LC_BUILD_VERSION') != 1:
        raise SystemExit('Missing or ambiguous build version')
    fields = header.split('LC_BUILD_VERSION')[1].split('Load command')[0].split()
    for key, value in [('platform', 'macos'), ('minos', '27.0'), ('sdk', SDK_VERSION)]:
        if fields[fields.index(key)+1] != value:
            raise SystemExit(f'Unexpected {key} for {binary}')
    for block in header.split('Load command'):
        if 'cmd LC_RPATH' in block and 'path /usr/lib/swift (offset ' not in block:
            raise SystemExit('Unexpected runtime search path')
    libs = dump('--dylibs-used').splitlines()[1:]
    if not libs:
        raise SystemExit('No linked libraries')
    for line in libs:
        path = line.strip().split(' (compatibility')[0]
        if not path.startswith(('/usr/lib/', '/System/Library/Frameworks/')) or 'SwiftUICore.framework' in path:
            raise SystemExit(f'Unexpected dependency {path}')
    print(f'Checked {binary.name}, arm64 macOS 27.0 SDK {SDK_VERSION}, {len(libs)} dependencies')


if __name__ == '__main__':
    if sys.argv[1] == 'binary':
        inspect(Path(sys.argv[2]))
    elif sys.argv[1] == 'sdk':
        sdk_check(Path(sys.argv[2]))
    else:
        bundle = Path(sys.argv[1]) / 'Contents'
        info = plistlib.loads((bundle / 'Info.plist').read_bytes())
        if info['LSMinimumSystemVersion'] != '27.0' or info['CFBundleIdentifier'] != 'local.c2link.monitor':
            raise SystemExit('Unexpected bundle metadata')
        for name in ('C2 Link', 'offline-log'):
            inspect(bundle / 'MacOS' / name)
