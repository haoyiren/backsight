#!/usr/bin/env python
"""Download the official XFeat weights into ``models/``."""

from __future__ import annotations

import argparse
import os
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
URLS = {
    "xfeat.pt": "https://github.com/verlab/accelerated_features/raw/main/weights/xfeat.pt",
    "xfeat-lighterglue.pt": "https://github.com/verlab/accelerated_features/raw/main/weights/xfeat-lighterglue.pt",
}


def download(url: str, dst: Path) -> None:
    tmp = dst.with_suffix(dst.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "vloc-fetch/1.0"})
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
                sys.stderr.write(f"\r{dst.name}: {done / 1e6:.1f}/{total / 1e6:.1f} MB")
        sys.stderr.write("\n")
    if tmp.stat().st_size < 1_000_000:
        raise RuntimeError(f"Download too small: {url}")
    os.replace(tmp, dst)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output-dir", type=Path, default=ROOT / "models")
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()
    args.output_dir.mkdir(parents=True, exist_ok=True)
    for name, url in URLS.items():
        dst = args.output_dir / name
        if dst.exists() and dst.stat().st_size > 1_000_000 and not args.force:
            print(f"{dst} already present")
            continue
        print(f"Downloading {url}")
        download(url, dst)
        print(f"Saved {dst} ({dst.stat().st_size / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()
