"""Static preflight for the optimized APK. Run with aapt on PATH."""
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile


def classes(data):
    # DEX header offsets for string_ids, type_ids and class_defs.
    def word(offset):
        return struct.unpack_from("<I", data, offset)[0]

    strings, types, count, definitions = map(word, (60, 68, 96, 100))
    for i in range(count):
        type_id = word(definitions + 32 * i)
        string_id = word(types + 4 * type_id)
        pos = word(strings + 4 * string_id)
        while data[pos] & 128:
            pos += 1
        yield data[pos + 1:data.index(b"\0", pos + 1)]


apk = Path(sys.argv[1])
info = subprocess.check_output(["aapt", "dump", "badging", apk], text=True)
for prefix in ("package: name='app.c2link.monitor'", "launchable-activity: name='app.c2link.monitor.Home'"):
    if prefix not in info:
        sys.exit("Missing " + prefix)
if "application-debuggable" in info:
    sys.exit("Debuggable release")
required = {b"Lapp/c2link/monitor/Home;", b"Landroidx/work/impl/WorkDatabase_Impl;",
            b"Landroidx/work/impl/WorkDatabase;", b"Lapp/c2link/monitor/MonitorModel;"}
with zipfile.ZipFile(apk) as archive:
    if archive.testzip() is not None:
        sys.exit("Invalid APK CRC")
    for name in archive.namelist():
        if re.fullmatch(r"classes[0-9]*\.dex", name):
            required.difference_update(classes(archive.read(name)))
if required:
    sys.exit(f"Missing startup classes after R8: {required}")
print("Release package, launcher, CRC and startup class checks passed")
