#!/usr/bin/env python
"""Prepare a small multi-view demo set from the COLMAP South Building dataset.

This is only a convenience for smoke-testing the PC pipeline; it is not part of
the runtime library.

Example::

    python scripts/download_demo_dataset.py --zip /tmp/south-building.zip \
        --output data/raw/south-building --start 5 --count 30 --long-side 1536
"""

from __future__ import annotations

import argparse
import json
import sys
import urllib.request
import zipfile
from pathlib import Path

import cv2

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

from vloc.image_io import read_image, resize_long_side

URL = "https://github.com/colmap/colmap/releases/download/3.11.1/south-building.zip"


def download(url: str, dst: Path) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp = dst.with_suffix(".part")
    req = urllib.request.Request(url, headers={"User-Agent": "vloc-demo/1.0"})
    with urllib.request.urlopen(req, timeout=120) as resp, open(tmp, "wb") as f:
        total = int(resp.headers.get("Content-Length", 0))
        done = 0
        while True:
            chunk = resp.read(1 << 20)
            if not chunk:
                break
            f.write(chunk)
            done += len(chunk)
            if total:
                sys.stderr.write(f"\r{done / 1e6:.0f}/{total / 1e6:.0f} MB")
        sys.stderr.write("\n")
    tmp.replace(dst)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--zip", type=Path, help="Existing south-building.zip")
    parser.add_argument("--download", type=Path, default=ROOT / "data/raw/south-building.zip")
    parser.add_argument("--output", type=Path, default=ROOT / "data/raw/south-building")
    parser.add_argument("--start", type=int, default=5)
    parser.add_argument("--count", type=int, default=30)
    parser.add_argument("--long-side", type=int, default=1536)
    args = parser.parse_args()

    zip_path = args.zip or args.download
    if not zip_path.exists():
        print(f"Downloading {URL}")
        download(URL, zip_path)

    args.output.mkdir(parents=True, exist_ok=True)
    frames_dir = args.output / "frames"
    frames_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(zip_path) as zf:
        names = sorted(
            n for n in zf.namelist() if n.lower().endswith((".jpg", ".jpeg"))
        )
        selected = names[args.start : args.start + args.count]
        if not selected:
            raise SystemExit("No images selected")
        mapping = {}
        for i, member in enumerate(selected):
            data = zf.read(member)
            tmp = args.output / "_tmp.jpg"
            tmp.write_bytes(data)
            img = read_image(tmp, grayscale=False)
            img, _, _ = resize_long_side(img, args.long_side)
            name = f"frame_{i:06d}.jpg"
            cv2.imwrite(str(frames_dir / name), img, [cv2.IMWRITE_JPEG_QUALITY, 95])
            mapping[name] = member
            tmp.unlink()
        ref_idx = len(selected) // 2
        ref_member = selected[ref_idx]
        data = zf.read(ref_member)
        tmp = args.output / "_tmp.jpg"
        tmp.write_bytes(data)
        ref = read_image(tmp, grayscale=False)
        ref, _, _ = resize_long_side(ref, args.long_side)
        cv2.imwrite(str(args.output / "reference.jpg"), ref, [cv2.IMWRITE_JPEG_QUALITY, 95])
        tmp.unlink()

    (args.output / "metadata.json").write_text(
        json.dumps(
            {"source": "COLMAP South Building", "reference_source": ref_member,
             "frames": mapping},
            indent=2,
        ),
        encoding="utf-8",
    )
    print(f"Prepared {len(selected)} frames + reference in {args.output}")


if __name__ == "__main__":
    main()
