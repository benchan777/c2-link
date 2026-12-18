if not __debug__: raise RuntimeError("Assertions required")
import xml.etree.ElementTree as xml
from pathlib import Path
report = Path("android/build/test-results/testDebugUnitTest/TEST-app.c2link.monitor.HomeTest.xml")
suite = xml.parse(report).getroot()
assert int(suite.attrib["tests"]) >= 6 and int(suite.attrib["skipped"]) == 0
print(suite.attrib["tests"], "Home tests passed")
for name, minimum in {"SyncTest": 3, "FileStationTest": 7, "NasHttpsTest": 1}.items():
    suite = xml.parse(report.with_name("TEST-app.c2link.monitor." + name + ".xml")).getroot()
    assert int(suite.attrib["tests"]) >= minimum and int(suite.attrib["skipped"]) == 0
for name in "monitor drawer compact selected expanded viewer landscape usb larger tablet".split():
    image = Path("android/build/compose-screens") / (name + ".png")
    assert image.stat().st_size > 1024 and image.read_bytes().startswith(b"\x89PNG"), name
