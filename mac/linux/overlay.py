"""Reconstruct the local ld64.lld 17 SwiftUI re-export view for this SDK only."""
import sys, pathlib
sdk, out = map(pathlib.Path, sys.argv[1:])
def read(name):
    return (sdk/'System/Library/Frameworks'/f'{name}.framework'/f'{name}.tbd').read_text()
ui, core = read('SwiftUI'), read('SwiftUICore')
edge = ", \n                       '/System/Library/Frameworks/SwiftUICore.framework/Versions/A/SwiftUICore'"
if ui.count(edge)!=1 or not ui.endswith('...\n') or core.count('\nexports:\n')!=1:
    raise SystemExit('Unexpected SDK stub format. Re-evaluate this workaround.')
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(ui.replace(edge,'')[:-4]+core.split('\nexports:\n')[1])
