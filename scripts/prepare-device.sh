#!/usr/bin/env bash
#
# Put the device into the measurement state the performance plan requires.
#
# This is not cosmetic. A benchmark run is only comparable to the next one if the device is in the
# same state: screen on and bright, charging disconnected (thermal and power state both change the
# scheduler), animations off (they add frames that are not the app's), airplane mode on (no
# background radio work), and no background apps competing for the CPU.
#
# It does **not** force-compile the app. A baseline profile is what should make the app fast; an
# `adb shell cmd package compile` would hide the very difference Stage 1 measures.
#
set -euo pipefail

ADB="${ADB:-adb}"
PACKAGE="${PACKAGE:-com.mylibrary}"

echo "==> waking the device and keeping the screen on"
"$ADB" shell input keyevent KEYCODE_WAKEUP
"$ADB" shell wm dismiss-keyguard >/dev/null 2>&1 || true
"$ADB" shell svc power stayon true
"$ADB" shell settings put system screen_brightness 255
"$ADB" shell settings put system screen_brightness_mode 0

echo "==> disabling animations"
"$ADB" shell settings put global window_animation_scale 0
"$ADB" shell settings put global transition_animation_scale 0
"$ADB" shell settings put global animator_duration_scale 0

echo "==> airplane mode on (no network, no background radio)"
"$ADB" shell settings put global airplane_mode_on 1
"$ADB" shell am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true >/dev/null 2>&1 || true

echo "==> unplugging (simulated on an emulator; unplug the cable on a real device)"
"$ADB" shell dumpsys battery unplug >/dev/null 2>&1 || true

echo "==> stopping background apps"
"$ADB" shell am kill-all >/dev/null 2>&1 || true
"$ADB" shell am force-stop "$PACKAGE" >/dev/null 2>&1 || true
"$ADB" shell input keyevent KEYCODE_HOME

echo "==> device ready"
