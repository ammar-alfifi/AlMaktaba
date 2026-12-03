#!/usr/bin/env bash
#
# Run the three performance journeys on the connected device and refresh the baseline.
#
# This is the Stage 0 measurement loop. It does not optimise anything: it produces the numbers the
# later stages are compared against.
#
# The device must already be seeded (`scripts/seed-library.sh`). The app is installed by AGP as part
# of `connectedBenchmarkAndroidTest`, so the variant under test is always the `benchmark` build —
# release R8 and resource shrinking, signed with the local debug key, `profileable`.
#
# Usage:
#   scripts/run-benchmarks.sh [--authoritative]
#
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

ADB="${ADB:-adb}"
AUTHORITATIVE=0
for arg in "$@"; do
    case "$arg" in
        --authoritative) AUTHORITATIVE=1 ;;
        *) echo "unknown argument: $arg" >&2; exit 2 ;;
    esac
done

if [ "$( "$ADB" devices | grep -cE '[[:space:]]device[[:space:]]*$' )" -lt 1 ]; then
    echo "No device connected." >&2
    exit 1
fi

scripts/prepare-device.sh

echo "==> running the macrobenchmark journeys (10 iterations each)"
./gradlew :macrobenchmark:connectedBenchmarkAndroidTest --console=plain

echo "==> collecting the baseline"
if [ "$AUTHORITATIVE" -eq 1 ]; then
    python3 scripts/collect-baseline.py --authoritative
else
    python3 scripts/collect-baseline.py
fi
