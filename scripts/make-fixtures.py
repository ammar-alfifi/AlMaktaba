#!/usr/bin/env python3
"""Generate the performance fixture corpus.

The corpus is deliberately *generated* rather than committed: 1205 binary books would bloat the
repository and go stale the moment a decoder changed. This script is the source of truth, and
`scripts/seed-library.sh` pushes its output to a device.

Layout (under ``test-books/``):

    bench/            1205 books in one folder — the freeze report's shape
                        300 EPUB, 300 TXT (Windows-1256), 300 PDF, 300 CBZ, 5 CBR (if `rar` exists)
    reader/           the reader journey's fixtures
                        0000_benchmark_100_pages.cbz  100 high-resolution colour pages
                        large_pages.pdf               a single very large page
                        long_chapters.epub            chapters long enough to paginate
    missing-covers/   a few books whose covers the seed script deletes from cacheDir

Usage:
    python3 scripts/make-fixtures.py [--out test-books] [--force]

Requires Pillow for the CBZ pages (``pip install pillow``). Everything else is standard library.
"""

from __future__ import annotations

import argparse
import io
import os
import random
import shutil
import struct
import subprocess
import sys
import zipfile
from pathlib import Path

try:
    from PIL import Image, ImageDraw
except ImportError:  # pragma: no cover - the message is the point
    sys.exit("Pillow is required: pip install pillow")

# Arabic text in Windows-1256. The app's text decoder has to detect and decode this encoding; a
# corpus of UTF-8 only would never exercise that path.
ARABIC_SAMPLE = (
    "المكتبة تطبيق لقراءة الكتب دون اتصال بالشبكة. "
    "يحفظ موضع القراءة والملاحظات، ويفتح ملفات PDF وEPUB والنصوص والقصص المصورة. "
    "هذا النص مكرر لقياس زمن فك الترميز على ملفات بحجم واقعي. "
)


def write_txt(path: Path, index: int) -> None:
    paragraphs = []
    for p in range(40 + index % 20):
        paragraphs.append(ARABIC_SAMPLE * (2 + (index + p) % 5))
    path.write_bytes("\n\n".join(paragraphs).encode("cp1256", errors="replace"))


def write_epub(path: Path, index: int, chapters: int = 3, chapter_paragraphs: int = 30) -> None:
    title = f"كتاب تجريبي {index:04d}"
    chapter_files = []
    for c in range(chapters):
        body = "\n".join(
            f"<p>{ARABIC_SAMPLE * (1 + (index + c + p) % 4)}</p>"
            for p in range(chapter_paragraphs)
        )
        chapter_files.append(
            (
                f"chapter{c + 1}.xhtml",
                f"""<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="ar" lang="ar">
<head><title>{title} — الفصل {c + 1}</title></head>
<body><h1>الفصل {c + 1}</h1>{body}</body>
</html>""",
            )
        )

    manifest = "\n".join(
        f'    <item id="ch{c + 1}" href="chapter{c + 1}.xhtml" media-type="application/xhtml+xml"/>'
        for c in range(chapters)
    )
    spine = "\n".join(f'    <itemref idref="ch{c + 1}"/>' for c in range(chapters))
    opf = f"""<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="id">urn:uuid:fixture-{index:04d}</dc:identifier>
    <dc:title>{title}</dc:title>
    <dc:language>ar</dc:language>
    <dc:creator>مؤلف تجريبي</dc:creator>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
{manifest}
  </manifest>
  <spine>
{spine}
  </spine>
</package>"""
    nav = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>الفهرس</title></head>
<body><nav epub:type="toc"><ol><li><a href="chapter1.xhtml">الفصل الأول</a></li></ol></nav></body>
</html>"""
    container = """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

    with zipfile.ZipFile(path, "w") as z:
        # `mimetype` must be first and stored uncompressed, per the OCF spec.
        z.writestr(zipfile.ZipInfo("mimetype"), "application/epub+zip", zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml", container, zipfile.ZIP_DEFLATED)
        z.writestr("OEBPS/content.opf", opf, zipfile.ZIP_DEFLATED)
        z.writestr("OEBPS/nav.xhtml", nav, zipfile.ZIP_DEFLATED)
        for name, body in chapter_files:
            z.writestr(f"OEBPS/{name}", body, zipfile.ZIP_DEFLATED)


def _pdf_object(number: int, body: bytes) -> bytes:
    return f"{number} 0 obj\n".encode() + body + b"\nendobj\n"


def write_pdf(path: Path, index: int, width: int = 595, height: int = 842) -> None:
    text = f"Fixture PDF {index:04d} - AlMaktaba performance corpus"
    stream = (
        f"BT /F1 18 Tf 48 {height - 72} Td ({text}) Tj ET\n"
        f"0.1 0.4 0.7 rg 48 48 {width - 96} {height - 160} re f\n"
    ).encode("latin-1")
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        (
            f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {width} {height}] "
            f"/Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>"
        ).encode(),
        b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"endstream",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = [0]
    for i, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += _pdf_object(i, body)
    xref = len(out)
    out += f"xref\n0 {len(objects) + 1}\n".encode()
    out += b"0000000000 65535 f \n"
    for off in offsets[1:]:
        out += f"{off:010d} 00000 n \n".encode()
    out += (
        f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n"
    ).encode()
    path.write_bytes(bytes(out))


def _page_png(width: int, height: int, seed: int, label: str) -> bytes:
    rnd = random.Random(seed)
    image = Image.new("RGB", (width, height), (rnd.randrange(256), rnd.randrange(256), rnd.randrange(256)))
    draw = ImageDraw.Draw(image)
    for _ in range(12):
        x0 = rnd.randrange(width)
        y0 = rnd.randrange(height)
        x1 = min(width, x0 + rnd.randrange(width // 4, width))
        y1 = min(height, y0 + rnd.randrange(height // 4, height))
        draw.rectangle(
            [x0, y0, x1, y1],
            fill=(rnd.randrange(256), rnd.randrange(256), rnd.randrange(256)),
        )
    draw.text((24, 24), label, fill=(255, 255, 255))
    buffer = io.BytesIO()
    image.save(buffer, format="PNG", optimize=False)
    return buffer.getvalue()


def write_cbz(path: Path, index: int, pages: int = 4, width: int = 480, height: int = 720) -> None:
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
        for p in range(pages):
            z.writestr(
                f"page_{p + 1:03d}.png",
                _page_png(width, height, index * 1000 + p, f"CBZ {index:04d} page {p + 1}"),
            )


def write_cbr(path: Path, index: int, pages: int = 4) -> bool:
    """Create a CBR with `rar` if it is installed; return whether it worked.

    RAR is a proprietary format with no free writer on this machine. Rather than fake a CBR by
    renaming a ZIP — which junrar would reject and which would make the fixture lie — the corpus
    simply omits CBRs when `rar` is absent and says so.
    """
    if shutil.which("rar") is None:
        return False
    tmp = path.with_suffix(".tmpdir")
    tmp.mkdir(parents=True, exist_ok=True)
    try:
        for p in range(pages):
            (tmp / f"page_{p + 1:03d}.png").write_bytes(
                _page_png(480, 720, index * 1000 + p, f"CBR {index:04d} page {p + 1}")
            )
        subprocess.run(
            ["rar", "a", "-idq", "-m0", str(path), *[str(p) for p in sorted(tmp.iterdir())]],
            check=True,
            capture_output=True,
        )
        return True
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", default="test-books", type=Path)
    parser.add_argument("--force", action="store_true", help="regenerate even if files exist")
    args = parser.parse_args()

    root: Path = args.out
    bench = root / "bench"
    reader = root / "reader"
    missing = root / "missing-covers"
    for d in (bench, reader, missing):
        d.mkdir(parents=True, exist_ok=True)

    if args.force:
        for d in (bench, reader, missing):
            for f in d.iterdir():
                if f.is_file():
                    f.unlink()

    def exists(p: Path) -> bool:
        return p.exists() and p.stat().st_size > 0

    counts = {"epub": 0, "txt": 0, "pdf": 0, "cbz": 0, "cbr": 0}
    for i in range(300):
        p = bench / f"book_{i:04d}.epub"
        if not exists(p):
            write_epub(p, i)
        counts["epub"] += 1

        p = bench / f"book_{i:04d}.txt"
        if not exists(p):
            write_txt(p, i)
        counts["txt"] += 1

        p = bench / f"book_{i:04d}.pdf"
        if not exists(p):
            write_pdf(p, i)
        counts["pdf"] += 1

        p = bench / f"book_{i:04d}.cbz"
        if not exists(p):
            write_cbz(p, i)
        counts["cbz"] += 1

    for i in range(5):
        p = bench / f"book_{i:04d}.cbr"
        if not exists(p) and not write_cbr(p, i):
            break
        counts["cbr"] += 1

    # The reader journey's fixture: 100 high-resolution colour pages. High resolution on purpose —
    # the page cache and bitmap pool are what Stage 4 changes, and a corpus of tiny pages would
    # never make them sweat.
    bench_reader = reader / "0000_benchmark_100_pages.cbz"
    if not exists(bench_reader):
        write_cbz(bench_reader, 9000, pages=100, width=1600, height=2400)

    large_pdf = reader / "large_pages.pdf"
    if not exists(large_pdf):
        write_pdf(large_pdf, 9001, width=2400, height=3200)

    long_epub = reader / "long_chapters.epub"
    if not exists(long_epub):
        write_epub(long_epub, 9002, chapters=6, chapter_paragraphs=120)

    # A handful of books for the "cover deleted from cacheDir" regression. The seed script imports
    # them and then removes their cover files, which is the state that used to crash the shelf.
    for i in range(5):
        p = missing / f"missing_cover_{i:02d}.epub"
        if not exists(p):
            write_epub(p, 9500 + i, chapters=2, chapter_paragraphs=10)

    total = sum(counts.values())
    print(f"bench/: {counts} (total {total})")
    print(f"reader/: 3 fixtures")
    print(f"missing-covers/: 5 fixtures")
    if counts["cbr"] == 0:
        print("note: `rar` is not installed, so the 5 CBR fixtures were skipped.", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
