from __future__ import annotations

import argparse
import json
from pathlib import Path

from ..localization.map_data import MapData


def add_parser(sub: argparse._SubParsersAction) -> None:
    p = sub.add_parser("inspect-map", help="Print map header information")
    p.add_argument("--map", type=Path, required=True)
    p.add_argument("--reference-out", type=Path, help="Write the embedded reference JPEG")
    p.set_defaults(func=run)


def run(args: argparse.Namespace) -> int:
    m = MapData.load(args.map)
    info = {"summary": m.summary(), "metadata": m.metadata}
    print(json.dumps(info, indent=2, ensure_ascii=False))
    if args.reference_out is not None and m.ref_image:
        args.reference_out.parent.mkdir(parents=True, exist_ok=True)
        args.reference_out.write_bytes(m.ref_image)
    return 0
