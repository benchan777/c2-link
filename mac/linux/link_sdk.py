"""Generate a private link-only sysroot for Darwin LLD 17 and SDK 27."""
from pathlib import Path
import os
import re
import shutil
import sys


def compatible(text):
    # LLD 17 rejects the new arm64e.x1 architecture even for arm64 links.
    # Only narrow target lists. Never transfer an export to another slice.
    def narrow(match):
        names = [item.strip() for item in match[1].split(',')]
        keep = [name for name in names if not name.startswith('arm64e.x1-')]
        if not keep:
            raise ValueError('Exclusive x1 exports require a newer linker')
        if len(keep) == len(names):
            return match[0]
        return 'targets: [ ' + ', '.join(keep) + ' ]'
    return re.sub(r'targets:\s*\[([^\]]+)\]', narrow, text)


def generate(sdk, dest):
    dest.mkdir(parents=True)
    shutil.copyfile(sdk / 'SDKSettings.json', dest / 'SDKSettings.json')
    frameworks = sdk / 'System/Library/Frameworks'
    files = list((sdk / 'usr/lib').rglob('*.tbd'))
    files.extend(frameworks.rglob('*.tbd'))
    resolved = {}
    for src in files:
        if not src.is_file():
            continue
        out = dest / src.relative_to(sdk)
        out.parent.mkdir(parents=True, exist_ok=True)
        # Re-exports resolve by versioned install name, direct links by alias.
        original = src.resolve(strict=True)
        if original in resolved:
            os.link(resolved[original], out)
        else:
            out.write_text(compatible(src.read_text()))
            resolved[original] = out


if __name__ == '__main__':
    generate(Path(sys.argv[1]), Path(sys.argv[2]))
