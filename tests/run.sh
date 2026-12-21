#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
temp=$(mktemp -d)
cd "$temp"
mkdir -p tests/out
cp "$root/android/src/test/resources/parity.csv.txt" parity.csv
for name in ble_log summary boundaries activity live_plot discovery pause reset usb_test usb_transition snapshot graph_parity append_cost; do
  cc -pthread -I"$root/mac" "$root/tests/$name.c" -o "$name" -lm
  "./$name"
done
cp paused.csv tests/
java -m jdk.compiler/com.sun.tools.javac.Main -d tests/out "$root/android/src/main/java/"{ActivityGate,AutomaticCsv,MeterDiscovery,Engine,UsbProtocol,BleTrial,Offline,Review,Series,Focus}.java "$root"/tests/*.java
for test in BoundaryTest ActivityTest DiscoveryTest Test ReviewTest HistoryTest OfflineTest TrialTest UsbTest UsbMacTest; do
  java -ea -Xmx64m -cp tests/out "app.c2link.monitor.$test"
done
java -ea -cp tests/out app.c2link.monitor.EnergyTest tests/paused.csv
cmp usb0.csv tests/out/usb0.csv
cmp usb1.csv tests/out/usb1.csv
