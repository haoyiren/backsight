from __future__ import annotations

import argparse
import json
from pathlib import Path

from ..config import PROJECT_ROOT, Config
from ..viz import run_visualization


def add_parser(sub: argparse._SubParsersAction) -> None:
    p = sub.add_parser("visualize", help="Render 2D/3D visualisations of a map / query")
    p.add_argument("--map", type=Path, required=True, help="Path to map.bin")
    p.add_argument("--image", type=Path, help="Single query image")
    p.add_argument("--images", type=Path, help="Sequence directory (also writes a GIF)")
    p.add_argument("--output-dir", type=Path, help="Defaults to <map dir>/viz")
    p.add_argument("--config", type=Path, default=PROJECT_ROOT / "configs" / "default.yaml")
    p.add_argument("--backend", choices=["torch", "onnx"])
    p.set_defaults(func=run)


def run(args: argparse.Namespace) -> int:
    cfg = Config.load(args.config)
    artifacts = run_visualization(
        args.map,
        image=args.image,
        images=args.images,
        output_dir=args.output_dir,
        cfg=cfg,
        backend=args.backend,
    )
    print(json.dumps(artifacts, indent=2, ensure_ascii=False))
    return 0
