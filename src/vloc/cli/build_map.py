from __future__ import annotations

import argparse
import json
from pathlib import Path

from ..config import PROJECT_ROOT, Config
from ..mapping.pipeline import MappingPipeline


def add_parser(sub: argparse._SubParsersAction) -> None:
    p = sub.add_parser("build-map", help="Build a VLOCMAP1 map from images or a video")
    p.add_argument("--images", type=Path, help="Directory of frames")
    p.add_argument("--video", type=Path, help="Video file (frames sampled at 5 fps)")
    p.add_argument("--reference", type=Path, required=True, help="Reference photo")
    p.add_argument("--output", type=Path, required=True, help="Run directory")
    p.add_argument("--config", type=Path, default=PROJECT_ROOT / "configs" / "default.yaml")
    p.add_argument("--no-select", action="store_true", help="Skip sharpness frame selection")
    p.add_argument("--max-long-side", type=int, help="Resize staged frames to this long side")
    p.add_argument("--name", type=str, help="Case name stored in map header (default: output dir name)")
    p.add_argument("--rotation", type=int, choices=[0, 90, 180, 270],
                   help="Capture rotation stored in map header; omit if unknown")
    p.add_argument("--overwrite", action="store_true", help="Delete an existing run directory")
    p.set_defaults(func=run)


def run(args: argparse.Namespace) -> int:
    cfg = Config.load(args.config)
    if args.video is None and args.images is None:
        raise SystemExit("Provide --images or --video")
    pipeline = MappingPipeline(cfg)
    result = pipeline.run(
        image_dir=args.images,
        video=args.video,
        reference=args.reference,
        output_dir=args.output,
        select=not args.no_select,
        overwrite=args.overwrite,
        max_long_side=args.max_long_side,
        name=args.name,
        rotation=args.rotation,
    )
    print(json.dumps(result.report, indent=2, ensure_ascii=False))
    return 0
