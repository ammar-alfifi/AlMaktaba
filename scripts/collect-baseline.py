#!/usr/bin/env python3
"""Turn the macrobenchmark JSON output into `docs/perf/baseline.json`.

The benchmark library writes one JSON report per test run under
`macrobenchmark/build/outputs/`. This script finds them, keeps the latest run of each journey, and
records the percentiles the performance plan asks for: P50, P90 and P99 — never the mean alone,
because jank lives in the tail.

It also records the device and build identity, so a number is never detached from the machine and
APK that produced it. A baseline without that context is an anecdote.

Usage:
    python3 scripts/collect-baseline.py [--output docs/perf/baseline.json] [--authoritative]
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ADB = os.environ.get("ADB", "adb")


def adb(*args: str) -> str:
    try:
        return subprocess.run(
            [ADB, *args], capture_output=True, text=True, timeout=20
        ).stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        return ""


def device_info() -> dict:
    return {
        "serial": adb("get-serialno"),
        "model": adb("shell", "getprop", "ro.product.model"),
        "device": adb("shell", "getprop", "ro.product.device"),
        "manufacturer": adb("shell", "getprop", "ro.product.manufacturer"),
        "sdk": adb("shell", "getprop", "ro.build.version.sdk"),
        "release": adb("shell", "getprop", "ro.build.version.release"),
        "abi": adb("shell", "getprop", "ro.product.cpu.abi"),
        "fingerprint": adb("shell", "getprop", "ro.build.fingerprint"),
        # Two emulator images are in use here: Google APIs (`sdk_gphone64_x86_64`) and the
        # leaner AOSP image (`Android SDK built for x86_64`, device `emu64x`). Checking only
        # `generic`/`sdk_gphone` mislabels the latter as a physical device, which would make an
        # emulator number look authoritative. Check the model and fingerprint as well.
        "is_emulator": any(
            token in " ".join(
                (
                    adb("shell", "getprop", "ro.product.device"),
                    adb("shell", "getprop", "ro.product.model"),
                    adb("shell", "getprop", "ro.build.fingerprint"),
                )
            ).lower()
            for token in ("generic", "sdk_gphone", "sdk_phone", "emu64", "goldfish", "ranchu")
        ),
    }


def percentile(values, p: float):
    if not values:
        return None
    ordered = sorted(values)
    if len(ordered) == 1:
        return ordered[0]
    rank = (len(ordered) - 1) * (p / 100.0)
    low = int(rank)
    high = min(low + 1, len(ordered) - 1)
    weight = rank - low
    return ordered[low] * (1 - weight) + ordered[high] * weight


def flatten_runs(runs):
    """`runs` is either a flat list of numbers or a list of per-iteration lists."""
    flat = []
    if not isinstance(runs, list):
        return flat
    for run in runs:
        if isinstance(run, list):
            flat.extend(v for v in run if isinstance(v, (int, float)))
        elif isinstance(run, (int, float)):
            flat.append(run)
    return flat


def metric_summary(metric: dict) -> dict:
    runs = flatten_runs(metric.get("runs"))
    summary = {
        "p50": metric.get("P50", metric.get("median")),
        "p90": metric.get("P90"),
        "p99": metric.get("P99"),
        "min": metric.get("minimum"),
        "max": metric.get("maximum"),
        "count": metric.get("frameCount", len(runs) or None),
    }
    if runs:
        summary["p50"] = summary["p50"] if summary["p50"] is not None else percentile(runs, 50)
        summary["p90"] = summary["p90"] if summary["p90"] is not None else percentile(runs, 90)
        summary["p99"] = summary["p99"] if summary["p99"] is not None else percentile(runs, 99)
        summary["min"] = summary["min"] if summary["min"] is not None else min(runs)
        summary["max"] = summary["max"] if summary["max"] is not None else max(runs)
        summary["count"] = summary["count"] or len(runs)
    return {k: (round(v, 3) if isinstance(v, float) else v) for k, v in summary.items()}


def find_reports() -> list[Path]:
    roots = [
        ROOT / "macrobenchmark" / "build" / "outputs",
        ROOT / "macrobenchmark" / "build" / "outputs" / "managed_device_android_test_additional_output",
    ]
    reports = []
    for root in roots:
        if not root.exists():
            continue
        for path in root.rglob("*.json"):
            try:
                data = json.loads(path.read_text())
            except (OSError, json.JSONDecodeError):
                continue
            if isinstance(data, dict) and "benchmarks" in data:
                reports.append(path)
    # Newest first, so the first report seen for a journey is the latest run.
    return sorted(set(reports), key=lambda p: p.stat().st_mtime, reverse=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", default="docs/perf/baseline.json", type=Path)
    parser.add_argument(
        "--authoritative",
        action="store_true",
        help="mark the numbers as measured on a physical device (the only kind that counts)",
    )
    args = parser.parse_args()

    reports = find_reports()
    if not reports:
        print("No macrobenchmark JSON reports found. Run scripts/run-benchmarks.sh first.", file=sys.stderr)
        return 1

    journeys: dict[str, dict] = {}
    for report in reports:
        data = json.loads(report.read_text())
        for bench in data.get("benchmarks", []):
            name = bench.get("name")
            if not name or name in journeys:
                continue
            metrics = bench.get("metrics", {})
            sampled = bench.get("sampledMetrics", {})
            entry: dict = {"source": str(report.relative_to(ROOT))}
            if "timeToFullDisplayMs" in metrics or "timeToFullDisplayMs" in sampled:
                entry["startup"] = {
                    "timeToInitialDisplayMs": metric_summary(
                        sampled.get("timeToInitialDisplayMs", metrics.get("timeToInitialDisplayMs", {}))
                    ),
                    "timeToFullDisplayMs": metric_summary(
                        sampled.get("timeToFullDisplayMs", metrics.get("timeToFullDisplayMs", {}))
                    ),
                }
            if "frameDurationCpuMs" in metrics or "frameDurationCpuMs" in sampled:
                entry["frame"] = {
                    "frameDurationCpuMs": metric_summary(
                        sampled.get("frameDurationCpuMs", metrics.get("frameDurationCpuMs", {}))
                    ),
                    "frameOverrunMs": metric_summary(
                        sampled.get("frameOverrunMs", metrics.get("frameOverrunMs", {}))
                    ),
                }
                # `FrameTimingMetric` reports `frameCount` separately from the sampled frame
                # durations. It is the only way to tell a journey that actually animated from one
                # that rendered nothing, so it belongs in the baseline next to the percentiles.
                if "frameCount" in metrics:
                    entry["frame"]["frameCount"] = metric_summary(metrics["frameCount"])

            # Benchmark 1.5's `MemoryUsageMetric` emits one metric per counter rather than a
            # single `memoryUsage` object. Keep every one of them — there is no single number that
            # describes memory, and the plan needs the peak RSS in particular.
            memory = {
                name: metric_summary(value)
                for name, value in metrics.items()
                if name.startswith("memory")
            }
            memory.update(
                {
                    name: metric_summary(value)
                    for name, value in sampled.items()
                    if name.startswith("memory")
                }
            )
            if memory:
                entry["memory"] = memory
            journeys[name] = entry

    device = device_info()
    payload = {
        "schemaVersion": 1,
        "generatedAt": dt.datetime.now(dt.timezone.utc).isoformat(),
        "authoritative": bool(args.authoritative) and not device.get("is_emulator"),
        "note": (
            "authoritative=false means these numbers came from an emulator or were not marked "
            "with --authoritative. The performance plan requires a physical device; treat "
            "non-authoritative numbers as a smoke test, not a baseline."
        ),
        "device": device,
        "build": {
            "variant": "benchmark (initWith release: R8 + resource shrinking, profileable)",
            "compilationMode": "None (no baseline profile yet; Stage 1 switches to Partial/Require)",
            "iterations": 10,
        },
        "journeys": journeys,
    }

    output = ROOT / args.output
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n")
    print(f"wrote {output}")
    for name, entry in journeys.items():
        print(f"  {name}: {json.dumps(entry, ensure_ascii=False)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
