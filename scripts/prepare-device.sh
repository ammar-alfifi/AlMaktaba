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

echo "==> disabling radios not needed by the journeys (emulator only)"
"$ADB" shell svc wifi disable >/dev/null 2>&1 || true
"$ADB" shell svc bluetooth disable >/dev/null 2>&1 || true
"$ADB" shell setprop persist.sys.modemsim.no_sim 1 >/dev/null 2>&1 || true

echo "==> making virtio-blk look like a fast SSD to the guest"
# The guest reports rotational=1 and mq-deadline for /dev/vda; correct it so the
# benchmark's I/O path matches a real device instead of a spinning disk.
"$ADB" shell "for q in /sys/block/vd{a,b,c,d,e}/queue; do
  [ -w \"\$q/rotational\" ] && echo 0 > \"\$q/rotational\" 2>/dev/null || true
  [ -w \"\$q/scheduler\" ] && echo none > \"\$q/scheduler\" 2>/dev/null || true
  [ -w \"\$q/read_ahead_kb\" ] && echo 256 > \"\$q/read_ahead_kb\" 2>/dev/null || true
done" >/dev/null 2>&1 || true

echo "==> stopping background apps"
"$ADB" shell am kill-all >/dev/null 2>&1 || true
"$ADB" shell am force-stop "$PACKAGE" >/dev/null 2>&1 || true
"$ADB" shell input keyevent KEYCODE_HOME

echo "==> device ready"
