#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/test-classes
rm -rf build/test-classes
mkdir -p build/test-classes
src=app/src/main/java/jp/waiasu/vehicleprobe
sources=()
for f in "$src"/*.java; do
    if ! grep -q '^import android\.' "$f"; then sources+=("$f"); fi
done
if [[ -n "${ECJ_JAR:-}" ]]; then
    java -jar "$ECJ_JAR" -1.8 -proc:none -encoding UTF-8 -d build/test-classes "${sources[@]}" tests/*.java
else
    javac --release 8 -encoding UTF-8 -d build/test-classes "${sources[@]}" tests/*.java
fi
for t in AuthFlowTest DiscoveryTest LiveFlowTest MonitorFlowTest SegmentRingTest TelemetryLogTest LogViewportTest MeterValuesTest AutoStartPolicyTest AccelerationRunsTest; do
    java -cp build/test-classes "jp.waiasu.vehicleprobe.$t"
done
