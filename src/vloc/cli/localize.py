from __future__ import annotations

import argparse
import json
import tempfile
from pathlib import Path

from ..config import PROJECT_ROOT, Config
from ..localization.pipeline import LocalizationPipeline
from ..mapping.frames import extract_video_frames, list_images


def add_parser(sub: argparse._SubParsersAction) -> None:
    p = sub.add_parser("localize", help="Relocalize an image / image folder / video")
    p.add_argument("--map", type=Path, required=True, help="Path to map.bin")
    p.add_argument("--image", type=Path, help="Single query image")
    p.add_argument("--images", type=Path, help="Directory of query frames")
    p.add_argument("--video", type=Path, help="Query video")
    p.add_argument("--output", type=Path, help="Write JSON result here")
    p.add_argument("--config", type=Path, default=PROJECT_ROOT / "configs" / "default.yaml")
    p.add_argument("--backend", choices=["torch", "onnx"], help="Override feature backend")
    p.set_defaults(func=run)


def run(args: argparse.Namespace) -> int:
    cfg = Config.load(args.config)
    pipeline = LocalizationPipeline(args.map, cfg, backend=args.backend)

    if args.image is not None:
        payload = pipeline.localize_image(args.image).as_dict()
    elif args.images is not None:
        paths = list_images(args.images)
        payload = [r.as_dict() for r in pipeline.localize_sequence(paths)]
    elif args.video is not None:
        with tempfile.TemporaryDirectory(prefix="vloc_query_") as tmp:
            paths = extract_video_frames(
                args.video,
                tmp,
                interval_ms=cfg.capture.frame_interval_ms,
                max_duration_s=cfg.capture.max_duration_s,
                jpeg_quality=cfg.capture.jpeg_quality_build,
            )
            payload = [r.as_dict() for r in pipeline.localize_sequence(paths)]
    else:
        raise SystemExit("Provide --image, --images or --video")

    text = json.dumps(payload, indent=2, ensure_ascii=False)
    if args.output is not None:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(text, encoding="utf-8")
    else:
        print(text)
    return 0
