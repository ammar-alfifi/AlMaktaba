#!/usr/bin/env bash
# Manifest purity gate (PLAN §1.1 / §8): the core :app must never declare INTERNET (or any
# permission); everything network-shaped lives in :app-personal, which must KEEP its INTERNET
# so the separation stays honest. ManifestPurityTest asserts the same in the unit suite; this
# script is the CI-side duplicate so a manifest edit fails even if tests are skipped.
set -euo pipefail

cd "$(dirname "$0")/.."
fail=0

if grep -q 'android.permission.INTERNET' app/src/main/AndroidManifest.xml; then
    echo "::error::app/src/main/AndroidManifest.xml declares INTERNET — network features belong in :app-personal"
    fail=1
fi

if grep -q '<uses-permission' app/src/main/AndroidManifest.xml; then
    echo "::error::app/src/main/AndroidManifest.xml declares a permission — the core app works through SAF grants only"
    fail=1
fi

if ! grep -q 'android.permission.INTERNET' app-personal/src/main/AndroidManifest.xml; then
    echo "::error::app-personal/src/main/AndroidManifest.xml lost INTERNET — the personal build would silently break"
    fail=1
fi

if [ "$fail" -ne 0 ]; then
    exit 1
fi
echo "Manifest purity OK: :app has no permissions; :app-personal keeps INTERNET."
