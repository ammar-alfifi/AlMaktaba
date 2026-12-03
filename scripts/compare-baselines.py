#!/usr/bin/env python3
"""Compare two collected baselines and record the Stage 0 repeatability gate.

Ten iterations inside one run are not enough to know whether a number is stable: the device can be
warm, a background job can land in the middle of a run, or the host can load the emulator unevenly.
The plan therefore asks for two consecutive runs and a delta below 10%.

Headline metrics are the three numbers the journeys exist to produce — cold
`timeToFullDisplayMs` P50 and the two frame-duration P50s. They decide the gate. Every other
percentile and counter is still compared and printed, so a tail that moved 30% cannot hide behind a
stable median.

Usage:
    scripts/compare-baselines.py previous.json current.json [--write]
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

HEADLINE = (
    ("coldStartup", "startup.timeToFullDisplayMs.p50"),
    ("libraryScroll", "frame.frameDurationCpuMs.p50"),
    ("readerPageTurn", "frame.frameDurationCpuMs.p50"),
)


def numeric_leaves(value, prefix=()):
    """Yield (dotted path, number) for every numeric leaf of a collected journey."""
    if isinstance(value, dict):
        for key, child in value.items():
            yield from numeric_leaves(child, prefix + (key,))
    elif isinstance(value, (int, float)) and not isinstance(value, bool):
        yield ".".join(prefix), value


def collect_numbers(baseline: dict) -> dict:
    return {
        f"{journey}.{path}": number
        for journey, entry in baseline.get("journeys", {}).items()
        for path, number in numeric_leaves(entry)
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("previous", type=Path)
    parser.add_argument("current", type=Path)
    parser.add_argument(
        "--write", action="store_true", help="store the result in the current baseline"
    )
    args = parser.parse_args()

    previous = json.loads(args.previous.read_text())
    current = json.loads(args.current.read_text())
    old = collect_numbers(previous)
    new = collect_numbers(current)

    checks = []
    for path in sorted(old.keys() & new.keys()):
        before, after = old[path], new[path]
        delta = (after - before) / before * 100 if before else 0.0
        headline = any(path == f"{name}.{metric}" for name, metric in HEADLINE)
        checks.append(
            {
                "metric": path,
                "headline": headline,
                "previous": round(before, 3),
                "current": round(after, 3),
                "deltaPercent": round(delta, 2),
                "within10Percent": abs(delta) < 10,
            }
        )

    headline_checks = [check for check in checks if check["headline"]]
    gate = {
        "previous": str(args.previous),
        "current": str(args.current),
        "headlineMetrics": [f"{name}.{metric}" for name, metric in HEADLINE],
        "headlineWithin10Percent": all(
            check["within10Percent"] for check in headline_checks
        ),
        "allMetricsWithin10Percent": all(check["within10Percent"] for check in checks),
        # An emulator can be stable and still be unrepresentative. The plan's authoritative
        # gate is on a physical device, independent of this arithmetic.
        "authoritativeGate": "not_met_on_emulator"
        if current.get("device", {}).get("is_emulator")
        else "met" if all(check["within10Percent"] for check in headline_checks) else "not_met",
        "checks": checks,
    }

    print(f"{'metric':62} {'prev':>12} {'curr':>12} {'delta':>9}")
    for check in checks:
        star = "*" if check["headline"] else " "
        print(
            f"{star}{check['metric']:61} {check['previous']:12.3f} "
            f"{check['current']:12.3f} {check['deltaPercent']:+8.2f}%"
        )
    print(f"\nheadline <10%: {gate['headlineWithin10Percent']}")
    print(f"all metrics <10%: {gate['allMetricsWithin10Percent']}")
    print(f"authoritative gate: {gate['authoritativeGate']}")

    if args.write:
        current["repeatability"] = gate
        args.current.write_text(json.dumps(current, indent=2, ensure_ascii=False) + "\n")
        print(f"wrote {args.current}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
