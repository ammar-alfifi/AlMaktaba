#!/usr/bin/env python3
"""Drive the installed app through the Storage Access Framework to seed the benchmark library.

This is the part of seeding that cannot be done with `adb push` alone: the app reads books only
through `content://` URIs it holds a grant for, and the only way to obtain a *persistable* tree
grant is for the app itself to call `OpenDocumentTree`. So the script drives the real UI with
UiAutomator dumps and taps — the same road a user takes — and then verifies the result against the
app's database.

It is intentionally tolerant of the app's language: the app defaults to Arabic, so the labels are
looked up in both Arabic and English.

Usage (normally called by `scripts/seed-library.sh`):
    python3 scripts/seed_library.py [--package com.mylibrary] [--timeout 900]
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import time

ADB = os.environ.get("ADB", "adb")
DEVICE_ROOT = "/sdcard/Download/AlMaktabaBench"
DB_PATH = "/data/data/{package}/databases/mylibrary.db"

# Labels, in the app's default language (Arabic) and in English.
FAB = ("إضافة", "Add")
IMPORT_FOLDER = ("إضافة مجلد من الجهاز", "Add folder from device")
DONE = ("تم", "Done")
ALLOW = ("السماح", "Allow", "ALLOW")


def sh(*args: str, check: bool = False) -> str:
    result = subprocess.run([ADB, "shell", *args], capture_output=True, text=True)
    if check and result.returncode != 0:
        raise RuntimeError(f"adb shell {' '.join(args)} failed: {result.stderr.strip()}")
    return result.stdout


def dump_xml(retries: int = 5) -> str:
    for attempt in range(retries):
        sh("uiautomator", "dump", "/sdcard/seed_ui.xml")
        xml = sh("cat", "/sdcard/seed_ui.xml")
        if "<hierarchy" in xml:
            return xml
        time.sleep(1)
    raise RuntimeError("uiautomator dump never produced a hierarchy")


def nodes(xml: str):
    for match in re.finditer(r"<node[^>]*>", xml):
        raw = match.group(0)

        def attr(name: str) -> str:
            found = re.search(name + r'="([^"]*)"', raw)
            return found.group(1) if found else ""

        bounds = attr("bounds")
        parsed = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        center = None
        if parsed:
            x0, y0, x1, y1 = (int(parsed.group(i)) for i in range(1, 5))
            center = ((x0 + x1) // 2, (y0 + y1) // 2)
        yield {
            "text": attr("text"),
            "desc": attr("content-desc"),
            "rid": attr("resource-id"),
            "cls": attr("class"),
            "bounds": bounds,
            "center": center,
        }


def find(xml: str, text=None, rid=None, rid_suffix=None, desc=None):
    for node in nodes(xml):
        if text is not None and node["text"] == text:
            return node
        if rid is not None and node["rid"] == rid:
            return node
        if rid_suffix is not None and node["rid"].endswith(rid_suffix):
            return node
        if desc is not None and node["desc"] == desc:
            return node
    return None


def find_any(xml: str, labels):
    for label in labels:
        node = find(xml, text=label)
        if node:
            return node
    return None


def tap(node, settle: float = 1.2) -> None:
    if not node or not node["center"]:
        raise RuntimeError(f"cannot tap node: {node}")
    x, y = node["center"]
    sh("input", "tap", str(x), str(y))
    time.sleep(settle)


def wait_for(predicate, timeout: float, what: str):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        last = predicate()
        if last:
            return last
        time.sleep(1.5)
    raise TimeoutError(f"timed out after {timeout:.0f}s waiting for {what}")


def launch(package: str) -> None:
    sh("am", "force-stop", package)
    sh("am", "start", "-W", "-n", f"{package}/.MainActivity")
    time.sleep(3)


def complete_setup_if_needed() -> None:
    xml = dump_xml()
    done = find_any(xml, DONE)
    if done:
        print("  first run: completing the colour setup")
        tap(done, settle=2.5)


def open_folder_picker() -> None:
    xml = dump_xml()
    fab = find(xml, rid="library_add") or find_any(xml, FAB)
    if not fab:
        raise RuntimeError("the Add button was not found; is the library screen showing?")
    tap(fab)
    xml = dump_xml()
    item = find_any(xml, IMPORT_FOLDER)
    if not item:
        raise RuntimeError("the 'Add folder from device' menu item was not found")
    tap(item, settle=3.0)


def navigate_picker(folder: str) -> None:
    # Always start from the picker's root, so the flow does not depend on where the picker was
    # left last time. The first breadcrumb is the device root.
    xml = dump_xml()
    root = find(xml, rid_suffix="breadcrumb_text")
    if root:
        tap(root, settle=1.5)
    for name in ("Download", "AlMaktabaBench", folder):
        xml = dump_xml()
        node = find(xml, text=name)
        if not node:
            raise RuntimeError(f"picker: '{name}' not found while navigating to {folder}")
        tap(node, settle=1.5)
    xml = dump_xml()
    use = find(xml, rid="android:id/button1") or find(xml, text="USE THIS FOLDER")
    if not use:
        raise RuntimeError("picker: 'USE THIS FOLDER' not found")
    tap(use, settle=2.0)
    # Some platform versions add a confirmation dialog after the picker returns.
    xml = dump_xml()
    allow = find_any(xml, ALLOW)
    if allow:
        tap(allow, settle=2.0)


def query(package: str, sql: str) -> str:
    # One quoted command, not several arguments: `adb shell` joins its arguments with spaces
    # without quoting, so `select count(*)` would reach the device shell as an unquoted glob.
    # Double quotes around the SQL, single quotes inside it for string literals: the device shell
    # strips one level of quoting, so `like '%x%'` must not be wrapped in single quotes here.
    return sh(f'sqlite3 {DB_PATH.format(package=package)} "{sql}"')


_root_retried = False


def book_count(package: str) -> int:
    global _root_retried
    out = query(package, "select count(*) from books;").strip()
    try:
        return int(out.splitlines()[-1])
    except (ValueError, IndexError):
        # The benchmark build is not debuggable, so the shell user cannot read its database
        # and sqlite3 fails quietly (this bit the emulator seeding in Oct 2026: the import had
        # succeeded, the count stayed -1, and the script timed out). `adb root` works on
        # emulators and userdebug builds; on a production device it is simply refused and the
        # -1 stands, which the caller already treats as "unknown yet".
        if not _root_retried:
            _root_retried = True
            sh("root")
            time.sleep(3)
            return book_count(package)
        return -1


def folder_exists(package: str, name: str) -> bool:
    out = query(package, f"select count(*) from folders where name = '{name}';").strip()
    try:
        return int(out.splitlines()[-1]) > 0
    except (ValueError, IndexError):
        return False


def wait_import(package: str, timeout: float, expected_at_least: int) -> int:
    """Wait until the book count stops changing and has reached the expected floor."""
    deadline = time.time() + timeout
    last = -1
    stable_since = None
    while time.time() < deadline:
        count = book_count(package)
        if count != last:
            print(f"    books: {count}")
            last = count
            stable_since = time.time()
        elif stable_since and time.time() - stable_since > 6 and count >= expected_at_least:
            return count
        time.sleep(2)
    raise TimeoutError(
        f"import did not finish within {timeout:.0f}s (last count {last}, expected >= {expected_at_least})"
    )


def java_string_hash(value: str) -> int:
    h = 0
    for ch in value:
        h = (31 * h + ord(ch)) & 0xFFFFFFFF
    return h


def delete_missing_covers(package: str) -> None:
    """Delete the cached covers of the `missing_cover_*` books, reproducing the known regression."""
    out = query(package, "select uri from books where uri like '%missing_cover%';")
    uris = [line.strip() for line in out.splitlines() if line.strip()]
    if not uris:
        print("  warning: no missing_cover books found; cover-deletion fixture skipped")
        return
    for uri in uris:
        name = f"{java_string_hash(uri)}.jpg"
        sh("rm", "-f", f"/data/data/{package}/cache/covers/{name}")
    print(f"  deleted {len(uris)} cached covers")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", default="com.mylibrary")
    parser.add_argument("--timeout", type=float, default=900.0)
    args = parser.parse_args()

    print("launching the app")
    launch(args.package)
    complete_setup_if_needed()

    folders = [
        ("bench", 1200),
        ("reader", 3),
        ("missing-covers", 5),
    ]
    for folder, expected in folders:
        if folder_exists(args.package, folder) and book_count(args.package) >= expected:
            print(f"{folder}: already imported, skipping")
            continue
        print(f"importing {folder} (expecting at least {expected} books)")
        open_folder_picker()
        navigate_picker(folder)
        count = wait_import(args.package, args.timeout, expected)
        print(f"  {folder}: {count} books in the library")

    delete_missing_covers(args.package)
    print(f"done: {book_count(args.package)} books")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (RuntimeError, TimeoutError) as error:
        print(f"seed failed: {error}", file=sys.stderr)
        raise SystemExit(1)
