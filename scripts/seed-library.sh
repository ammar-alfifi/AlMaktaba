#!/usr/bin/env bash
#
# Seed a device with the performance fixture corpus.
#
# What this does, in order:
#   1. generates the fixture files (once; `--force` regenerates them),
#   2. builds and installs the `benchmark` variant of the app,
#   3. pushes the corpus to /sdcard/Download/AlMaktabaBench/,
#   4. drives the app's own Storage Access Framework picker to import each folder, because a
#      persistable tree grant can only be obtained by the app itself,
#   5. deletes the cached covers of the `missing_cover_*` books, reproducing the known regression.
#
# The app is the *benchmark* build: same R8 and resource shrinking as release, signed with the
# local debug key, and `profileable`. Debug builds are never used for measurement.
#
# Usage:
#   scripts/seed-library.sh [--force] [--skip-build]
#
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

ADB="${ADB:-adb}"
PACKAGE="com.mylibrary"
DEVICE_ROOT="/sdcard/Download/AlMaktabaBench"
APK="$ROOT/app/build/outputs/apk/benchmark/app-benchmark.apk"

FORCE=0
SKIP_BUILD=0
for arg in "$@"; do
    case "$arg" in
        --force) FORCE=1 ;;
        --skip-build) SKIP_BUILD=1 ;;
        *) echo "unknown argument: $arg" >&2; exit 2 ;;
    esac
done

if ! command -v "$ADB" >/dev/null 2>&1; then
    echo "adb not found. Set ADB=/path/to/adb or put platform-tools on PATH." >&2
    exit 1
fi

if [ "$( "$ADB" devices | grep -cE '[[:space:]]device[[:space:]]*$' )" -lt 1 ]; then
    echo "No device connected. Stage 0 measurements require a real device; an emulator is only a smoke test." >&2
    exit 1
fi

echo "==> fixtures"
if [ "$FORCE" -eq 1 ]; then
    python3 scripts/make-fixtures.py --force
elif [ ! -f test-books/reader/0000_benchmark_100_pages.cbz ]; then
    python3 scripts/make-fixtures.py
else
    echo "    test-books/ already present (use --force to regenerate)"
fi

if [ "$SKIP_BUILD" -eq 0 ]; then
    echo "==> building the benchmark APK"
    ./gradlew :app:assembleBenchmark --console=plain
fi

if [ ! -f "$APK" ]; then
    echo "benchmark APK not found at $APK" >&2
    exit 1
fi

echo "==> installing $APK"
"$ADB" install -r "$APK" >/dev/null

echo "==> pushing fixtures"
"$ADB" shell mkdir -p "$DEVICE_ROOT/bench" "$DEVICE_ROOT/reader" "$DEVICE_ROOT/missing-covers"
"$ADB" push test-books/bench/. "$DEVICE_ROOT/bench/" >/dev/null
"$ADB" push test-books/reader/. "$DEVICE_ROOT/reader/" >/dev/null
"$ADB" push test-books/missing-covers/. "$DEVICE_ROOT/missing-covers/" >/dev/null

echo "==> importing through the app's SAF picker"
python3 scripts/seed_library.py --package "$PACKAGE"

echo "==> done"
