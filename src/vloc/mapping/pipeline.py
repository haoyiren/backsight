"""End-to-end PC mapping pipeline."""

from __future__ import annotations

import json
import shutil
import time
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from ..config import Config
from ..features.hloc_io import write_pairs
from ..features.matcher import CosineMatcher, LighterGlueMatcher
from ..features.xfeat import XFeatExtractor
from ..logging_utils import get_logger
from .export import export_map, majority_camera
from .extract import extract_features
from .frames import (
    extract_video_frames,
    list_images,
    select_frames,
    stage_frames,
)
from .match import match_features
from .pairs import build_pairs
from .reference import reference_pose
from .retrieval import GeMRetriever
from .sfm import run_sfm

logger = get_logger(__name__)


@dataclass
class MappingResult:
    run_dir: Path
    map_path: Path
    report: dict
    map_summary: dict
    reconstruction: object | None = None
    config: Config | None = None


class MappingPipeline:
    def __init__(self, cfg: Config):
        self.cfg = cfg

    def run(
        self,
        image_dir: str | Path | None = None,
        video: str | Path | None = None,
        reference: str | Path | None = None,
        output_dir: str | Path | None = None,
        select: bool = True,
        overwrite: bool = False,
        max_long_side: int | None = None,
        name: str | None = None,
        rotation: int | None = None,
    ) -> MappingResult:
        cfg = self.cfg
        if reference is None:
            raise ValueError("A reference image is required")
        if image_dir is None and video is None:
            raise ValueError("Provide either image_dir or video")
        if output_dir is None:
            raise ValueError("output_dir is required")

        run_dir = Path(output_dir).resolve()
        if run_dir in {Path("/"), Path.home().resolve(), cfg.root.resolve()}:
            raise ValueError(f"Refusing to use protected directory as run dir: {run_dir}")
        if run_dir.exists() and any(run_dir.iterdir()):
            if not overwrite:
                raise FileExistsError(
                    f"Run directory already exists: {run_dir}. Use overwrite=True."
                )
            shutil.rmtree(run_dir)
        run_dir.mkdir(parents=True, exist_ok=True)

        t_start = time.time()
        raw_dir = run_dir / "raw_frames"
        frames_dir = run_dir / "frames"

        if video is not None:
            raw_paths = extract_video_frames(
                video,
                raw_dir,
                interval_ms=cfg.capture.frame_interval_ms,
                max_duration_s=cfg.capture.max_duration_s,
                jpeg_quality=cfg.capture.jpeg_quality_build,
            )
        else:
            raw_paths = list_images(image_dir)
            if not raw_paths:
                raise ValueError(f"No images in {image_dir}")
        logger.info("Input frames: %d", len(raw_paths))

        if select:
            selected, frame_infos = select_frames(raw_paths, cfg)
        else:
            selected = raw_paths
            if len(selected) > cfg.frame_selection.max_frames:
                idx = np.linspace(0, len(selected) - 1, cfg.frame_selection.max_frames).round().astype(int)
                selected = [selected[i] for i in idx]
            frame_infos = []

        names, ref_name = stage_frames(
            selected,
            frames_dir,
            reference,
            frame_jpeg_quality=cfg.capture.jpeg_quality_build,
            reference_jpeg_quality=cfg.capture.jpeg_quality_reference,
            max_long_side=max_long_side,
        )
        logger.info("Staged %d frames + reference in %s", len(selected), frames_dir)

        features_path = run_dir / "features.h5"
        matches_path = run_dir / "matches.h5"
        pairs_path = run_dir / "pairs.txt"

        extractor = XFeatExtractor(
            cfg.xfeat, cfg.paths.third_party, cfg.paths.xfeat_weights
        )
        features = extract_features(
            frames_dir, names, extractor, features_path, cfg.xfeat.max_keypoints_map
        )

        global_desc = None
        if cfg.retrieval.enabled:
            try:
                retriever = GeMRetriever(cfg.retrieval)
                global_desc = retriever.embed([frames_dir / n for n in names])
                logger.info("Global descriptors: %s", global_desc.shape)
            except Exception as exc:  # noqa: BLE001 - retrieval is optional
                logger.warning("Global retrieval disabled: %s", exc)

        pairs = build_pairs(names, global_desc, ref_name, cfg)
        write_pairs(pairs_path, pairs)
        logger.info("Generated %d image pairs", len(pairs))

        matcher = self._make_matcher()
        match_stats = match_features(
            features, pairs, matcher, matches_path,
            min_matches=cfg.matching.min_matches,
        )

        rec = run_sfm(run_dir, frames_dir, pairs_path, features_path, matches_path, cfg)

        camera = majority_camera(rec)
        pose, ref_registered = reference_pose(
            rec, ref_name, features[ref_name], features, camera, cfg
        )

        map_path = run_dir / "map.bin"
        map_data = export_map(
            rec,
            features,
            ref_name,
            frames_dir / ref_name,
            pose,
            out_path=map_path,
            cfg=cfg,
            metadata={
                "source": str(video or image_dir),
                "num_input_frames": len(raw_paths),
                "num_selected_frames": len(selected),
            },
            ref_registered=ref_registered,
            image_dir=frames_dir,
            name=name or run_dir.name,
            rotation=rotation,
        )

        elapsed = time.time() - t_start
        report = {
            "run_dir": str(run_dir),
            "map": str(map_path),
            "elapsed_s": round(elapsed, 2),
            "input": {
                "video": None if video is None else str(video),
                "images": None if image_dir is None else str(image_dir),
                "reference": str(reference),
                "num_input_frames": len(raw_paths),
                "num_selected_frames": len(selected),
            },
            "frames": [str(p) for p in selected],
            "frame_selection": [
                {"name": i.name, "sharpness": i.sharpness, "kept": i.kept}
                for i in frame_infos
            ],
            "features": {
                "backend": cfg.xfeat.backend,
                "mean_keypoints": float(np.mean([len(f) for f in features.values()])),
                "min_keypoints": int(min(len(f) for f in features.values())),
                "max_keypoints": int(max(len(f) for f in features.values())),
            },
            "pairs": len(pairs),
            "matching": match_stats,
            "sfm": {
                "num_registered_images": int(rec.num_reg_images()),
                "num_points3d": int(rec.num_points3D()),
                "mean_track_length": float(rec.compute_mean_track_length()),
                "mean_reprojection_error": float(rec.compute_mean_reprojection_error()),
            },
            "reference": {
                "name": ref_name,
                "registered": bool(ref_registered),
                "pose": pose.as_dict(),
            },
            "map_summary": map_data.summary(),
            "name": name or run_dir.name,
            "rotation": rotation,
        }
        (run_dir / "report.json").write_text(
            json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8"
        )
        logger.info("Mapping finished in %.1fs -> %s", elapsed, map_path)
        return MappingResult(
            run_dir=run_dir,
            map_path=map_path,
            report=report,
            map_summary=map_data.summary(),
            reconstruction=rec,
            config=cfg,
        )

    def _make_matcher(self):
        cfg = self.cfg
        if cfg.matching.backend == "lighterglue":
            try:
                return LighterGlueMatcher(
                    cfg.paths.third_party,
                    cfg.paths.lighterglue_weights,
                    device=cfg.matching.device,
                )
            except Exception as exc:  # noqa: BLE001 - fall back to cosine
                logger.warning("LighterGlue unavailable (%s); falling back to cosine", exc)
        return CosineMatcher(
            min_cosine=cfg.matching.min_cosine,
            ratio=cfg.matching.ratio,
            device=cfg.matching.device,
        )
