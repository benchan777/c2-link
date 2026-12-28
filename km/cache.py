"""Private, platform-specific Cargo targets and verified unsigned KM003C products."""
import hashlib
import os
from pathlib import Path
import platform
import subprocess
import sys
import tempfile
import shutil

ROOT = Path(__file__).resolve().parents[1]


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def key(app, sdk, root=ROOT):
    """Include the pinned source revision (in prepare.py) and effective link tools."""
    h = hashlib.sha256()
    def add(value):
        h.update(str(value).encode() + b'\0')

    def tool(*args):
        add(subprocess.check_output(args).decode().strip())

    add(app)
    add(platform.system())
    add(platform.machine())
    tool('rustc', '-Vv')
    tool('cargo', '-V')
    for name, value in sorted(os.environ.items()):
        if name.startswith(('CARGO_PROFILE_', 'CARGO_TARGET_', 'RUSTFLAGS', 'RUSTC',
                            'CARGO_ENCODED_RUSTFLAGS', 'CFLAGS', 'CXXFLAGS', 'MACOSX_DEPLOYMENT_TARGET',
                            'C2_MAC_SDK_VERSION', 'DEVELOPER_DIR', 'CC_', 'CXX_', 'AR_')) and name != 'CARGO_TARGET_DIR':
            # The local Mac release directory changes every build.
            add(name)
            add(value.replace(str(root), '$REPO') if name.endswith('_LINKER') else value)
    add(sdk.resolve())
    if app == 'mac':
        if sys.platform == 'darwin':
            tool('xcodebuild', '-version')
            tool('xcrun', '--sdk', 'macosx', '--show-sdk-build-version')
        else:
            tool(os.environ['LD64_LLD'], '--version')
            add(digest(root/'mac/linux/darwin-cc.sh'))
            add(digest(root/'mac/linux/link_sdk.py'))
        tool('clang', '--version')
        add(digest(sdk/'SDKSettings.plist'))
    else:
        add(digest(sdk/'source.properties'))
        tool('clang', '--version')
        tool('ld.lld', '--version')
    # Keep the target directory stable over app-only edits. Changes to the Rust
    # adaptation, lockfile pin or build recipe get an isolated target.
    for p in sorted((root/'km').iterdir()):
        if p.is_file():
            add(p.name)
            add(digest(p))
    for tree in ('km003c-rust', 'android/native'):
        source = root/app/'build/km'/tree
        for p in sorted(source.rglob('*')):
            if p.is_file():
                add(p.relative_to(source))
                add(digest(p))
    return h.hexdigest()


def install(product, dest, command):
    # Never sign a cache entry in place. Publish its checksum only after Cargo succeeds.
    checksum = product.with_name(product.name+'.sha256')
    if checksum.is_file() and product.is_file():
        if digest(product) != checksum.read_text().strip():
            raise SystemExit('Damaged native cache. Rebuild with a fresh C2_NATIVE_CACHE.')
        print('Reusing verified', product, flush=True)
    else:
        subprocess.run(command, check=True)
        with tempfile.NamedTemporaryFile(dir=product.parent, delete=False) as f:
            f.write((digest(product)+'\n').encode())
        os.replace(f.name, checksum)
    shutil.copy2(product, dest)
    if digest(dest) != checksum.read_text().strip():
        raise SystemExit('Native copy verification failed')


if __name__ == '__main__':
    if sys.argv[1] == 'key':
        print(key(sys.argv[2], Path(sys.argv[3])))
    else:
        install(Path(sys.argv[2]), Path(sys.argv[3]), sys.argv[4:])
